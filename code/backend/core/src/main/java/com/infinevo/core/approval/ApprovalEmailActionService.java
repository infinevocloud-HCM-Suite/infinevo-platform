package com.infinevo.core.approval;

import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Issues, previews, and executes single-use, HMAC-signed approval action tokens delivered via
 * escalation warning emails.
 */
@Service
public class ApprovalEmailActionService {

    static final int MIN_SECRET_LENGTH = 24;
    static final Duration DEFAULT_TTL = Duration.ofHours(48);
    static final int MAX_COMMENT_LENGTH = 1000;

    private static final String ALGORITHM = "HmacSHA256";
    private static final String DOMAIN = "infinevo:approval-email-action:v1:";
    private static final String DEFAULT_RELATIVE_PATH = "/approvals/email-action";

    private final ApprovalEmailActionTokenRepository tokenRepository;
    private final ApprovalStepRepository stepRepository;
    private final ApprovalInstanceRepository instanceRepository;
    private final ApprovalDefinitionRepository definitionRepository;
    private final ApprovalService approvalService;
    private final EmployeeService employeeService;
    private final PlatformTransactionManager transactionManager;
    private final Map<ApprovalFlowType, ApprovalSubjectDetailsProvider> subjectDetailsProviders;
    private final SecretKeySpec key;
    private final String baseUrl;
    private final Clock clock;

    @Autowired
    public ApprovalEmailActionService(
            ApprovalEmailActionTokenRepository tokenRepository,
            ApprovalStepRepository stepRepository,
            ApprovalInstanceRepository instanceRepository,
            ApprovalDefinitionRepository definitionRepository,
            ApprovalService approvalService,
            EmployeeService employeeService,
            @Autowired(required = false) PlatformTransactionManager transactionManager,
            @Autowired(required = false) List<ApprovalSubjectDetailsProvider> detailsProviders,
            @Value("${approval.email-action.secret:${document.link.secret:}}") String secret,
            @Value("${approval.email-action.base-url:}") String baseUrl) {
        this(
                tokenRepository,
                stepRepository,
                instanceRepository,
                definitionRepository,
                approvalService,
                employeeService,
                transactionManager,
                detailsProviders,
                secret,
                baseUrl,
                Clock.systemUTC());
    }

    ApprovalEmailActionService(
            ApprovalEmailActionTokenRepository tokenRepository,
            ApprovalStepRepository stepRepository,
            ApprovalInstanceRepository instanceRepository,
            ApprovalDefinitionRepository definitionRepository,
            ApprovalService approvalService,
            EmployeeService employeeService,
            PlatformTransactionManager transactionManager,
            List<ApprovalSubjectDetailsProvider> detailsProviders,
            String secret,
            String baseUrl,
            Clock clock) {
        this.tokenRepository = Objects.requireNonNull(tokenRepository, "tokenRepository must not be null");
        this.stepRepository = Objects.requireNonNull(stepRepository, "stepRepository must not be null");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.definitionRepository =
                Objects.requireNonNull(definitionRepository, "definitionRepository must not be null");
        this.approvalService = Objects.requireNonNull(approvalService, "approvalService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.transactionManager = transactionManager;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");

        Map<ApprovalFlowType, ApprovalSubjectDetailsProvider> map = new EnumMap<>(ApprovalFlowType.class);
        if (detailsProviders != null) {
            for (ApprovalSubjectDetailsProvider provider : detailsProviders) {
                if (provider != null && provider.flowType() != null) {
                    map.put(provider.flowType(), provider);
                }
            }
        }
        this.subjectDetailsProviders = Map.copyOf(map);

        if (secret != null && !secret.isBlank()) {
            if (secret.length() < MIN_SECRET_LENGTH) {
                throw new IllegalStateException(
                        "approval.email-action.secret must be at least " + MIN_SECRET_LENGTH + " characters long");
            }
            this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM);
        } else {
            this.key = null;
        }
        this.baseUrl = (baseUrl != null && !baseUrl.isBlank()) ? baseUrl.trim() : DEFAULT_RELATIVE_PATH;
    }

    public boolean isSigningConfigured() {
        return key != null;
    }

    public EmailActionLinks issueLinksForStep(UUID tenantId, ApprovalStep step, Duration ttl) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(step, "step must not be null");
        if (step.getAssigneeEmployeeId() == null) {
            throw new IllegalStateException("Cannot issue email action links for an unassigned step");
        }
        if (key == null) {
            throw new IllegalStateException("approval.email-action.secret / document.link.secret is not configured");
        }
        Duration effectiveTtl = ttl != null && !ttl.isNegative() && !ttl.isZero() ? ttl : DEFAULT_TTL;
        Instant expiresAt = clock.instant().plus(effectiveTtl);

        String approveToken = createAndStoreToken(
                tenantId, step.getId(), step.getAssigneeEmployeeId(), ApprovalEmailActionType.APPROVE, expiresAt);
        String rejectToken = createAndStoreToken(
                tenantId, step.getId(), step.getAssigneeEmployeeId(), ApprovalEmailActionType.REJECT, expiresAt);

        return new EmailActionLinks(buildUrl(approveToken), buildUrl(rejectToken));
    }

    public EmailActionPreviewResponse preview(String rawToken) {
        TokenClaims claims = verifyTokenOrThrow(rawToken);
        String tokenHash = sha256Hex(rawToken);

        return executeInTenant(claims.tenantId(), true, () -> {
            ApprovalEmailActionToken tokenEntity = tokenRepository
                    .findByTenantIdAndTokenHash(claims.tenantId(), tokenHash)
                    .orElseThrow(InvalidEmailActionTokenException::new);

            ApprovalStep step = stepRepository
                    .findByTenantIdAndId(claims.tenantId(), tokenEntity.getStepId())
                    .orElseThrow(InvalidEmailActionTokenException::new);
            ApprovalInstance instance = instanceRepository
                    .findByTenantIdAndId(claims.tenantId(), step.getInstanceId())
                    .orElseThrow(InvalidEmailActionTokenException::new);

            ApprovalSubjectDetails details = resolveDetails(claims.tenantId(), instance);
            String state = evaluateAvailability(tokenEntity, step, instance);
            String message = availabilityMessage(state, claims.action(), instance);

            return new EmailActionPreviewResponse(
                    state,
                    claims.action().name(),
                    message,
                    details.requesterName(),
                    details.subjectTypeLabel(),
                    details.fromDate(),
                    details.toDate(),
                    details.daysCount(),
                    details.reason(),
                    instance.getFlowType() != null ? instance.getFlowType().name() : "");
        });
    }

    public EmailActionConfirmResponse confirm(String rawToken, String comment) {
        TokenClaims claims = verifyTokenOrThrow(rawToken);
        String trimmedComment = comment != null ? comment.trim() : "";
        if (trimmedComment.length() > MAX_COMMENT_LENGTH) {
            throw new IllegalArgumentException("Comment must not exceed " + MAX_COMMENT_LENGTH + " characters");
        }
        if (claims.action() == ApprovalEmailActionType.REJECT && trimmedComment.isBlank()) {
            throw new IllegalArgumentException("Please enter a reason when rejecting a request");
        }

        String tokenHash = sha256Hex(rawToken);

        return executeInTenant(claims.tenantId(), false, () -> {
            ApprovalEmailActionToken tokenEntity = tokenRepository
                    .findByTenantIdAndTokenHash(claims.tenantId(), tokenHash)
                    .orElseThrow(InvalidEmailActionTokenException::new);

            List<ApprovalStep> locked =
                    stepRepository.findAllForUpdate(claims.tenantId(), List.of(tokenEntity.getStepId()));
            ApprovalStep step = locked.isEmpty()
                    ? stepRepository
                            .findByTenantIdAndId(claims.tenantId(), tokenEntity.getStepId())
                            .orElseThrow(InvalidEmailActionTokenException::new)
                    : locked.get(0);

            ApprovalInstance instance = instanceRepository
                    .findByTenantIdAndId(claims.tenantId(), step.getInstanceId())
                    .orElseThrow(InvalidEmailActionTokenException::new);

            String state = evaluateAvailability(tokenEntity, step, instance);
            if (!"READY".equals(state)) {
                throw new IllegalStateException(availabilityMessage(state, claims.action(), instance));
            }

            ApprovalDecision decision = claims.action().toApprovalDecision();
            String auditComment =
                    trimmedComment.isBlank() ? "Approved via email action" : "[Via email] " + trimmedComment;

            InstanceStatus resultingStatus = approvalService.decideViaEmailToken(
                    claims.tenantId(), step.getId(), tokenEntity.getApproverEmployeeId(), decision, auditComment);

            tokenRepository.invalidateOpenTokensForStep(claims.tenantId(), step.getId(), clock.instant());

            String resultMsg = decision == ApprovalDecision.APPROVED
                    ? (resultingStatus == InstanceStatus.PENDING
                            ? "Request approved. Moved to the next approver."
                            : "Request approved.")
                    : "Request rejected.";

            return new EmailActionConfirmResponse("COMPLETED", decision.name(), resultingStatus.name(), resultMsg);
        });
    }

    private String createAndStoreToken(
            UUID tenantId, UUID stepId, UUID approverEmployeeId, ApprovalEmailActionType action, Instant expiresAt) {
        UUID tokenId = UUID.randomUUID();
        long expiresEpoch = expiresAt.getEpochSecond();
        String payload = tenantId + "." + tokenId + "." + action.name() + "." + expiresEpoch;
        String signature = sign(payload);
        String rawToken = payload + "." + signature;

        ApprovalEmailActionToken entity = new ApprovalEmailActionToken(
                tenantId, stepId, approverEmployeeId, action, sha256Hex(rawToken), expiresAt);
        tokenRepository.save(entity);
        return rawToken;
    }

    private TokenClaims verifyTokenOrThrow(String rawToken) {
        if (key == null || rawToken == null || rawToken.isBlank()) {
            throw new InvalidEmailActionTokenException();
        }
        String[] parts = rawToken.trim().split("\\.");
        if (parts.length != 5) {
            throw new InvalidEmailActionTokenException();
        }
        try {
            UUID tenantId = UUID.fromString(parts[0]);
            UUID tokenId = UUID.fromString(parts[1]);
            ApprovalEmailActionType action = ApprovalEmailActionType.valueOf(parts[2]);
            long expiresEpoch = Long.parseLong(parts[3]);
            String providedSig = parts[4];

            String payload = parts[0] + "." + parts[1] + "." + parts[2] + "." + parts[3];
            byte[] expectedBytes = signBytes(payload);
            byte[] actualBytes = Base64.getUrlDecoder().decode(providedSig);
            if (!MessageDigest.isEqual(expectedBytes, actualBytes)) {
                throw new InvalidEmailActionTokenException();
            }
            if (expiresEpoch <= clock.instant().getEpochSecond()) {
                throw new InvalidEmailActionTokenException();
            }
            return new TokenClaims(tenantId, tokenId, action, Instant.ofEpochSecond(expiresEpoch));
        } catch (IllegalArgumentException e) {
            throw new InvalidEmailActionTokenException();
        }
    }

    private String sign(String payload) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(signBytes(payload));
    }

    private byte[] signBytes(String payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return mac.doFinal((DOMAIN + payload).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to sign email action token", e);
        }
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private String buildUrl(String rawToken) {
        String separator = baseUrl.contains("?") ? "&" : "?";
        return baseUrl + separator + "token=" + rawToken;
    }

    private <T> T executeInTenant(UUID tenantId, boolean readOnly, Supplier<T> work) {
        UUID previous = TenantContext.current().orElse(null);
        TenantContext.set(tenantId);
        try {
            if (transactionManager == null) {
                return work.get();
            }
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setReadOnly(readOnly);
            return tx.execute(status -> work.get());
        } finally {
            if (previous != null) {
                TenantContext.set(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    private ApprovalSubjectDetails resolveDetails(UUID tenantId, ApprovalInstance instance) {
        ApprovalSubjectDetailsProvider provider =
                instance.getFlowType() != null ? subjectDetailsProviders.get(instance.getFlowType()) : null;
        if (provider != null && instance.getSubjectId() != null) {
            Optional<ApprovalSubjectDetails> provided = provider.details(tenantId, instance.getSubjectId());
            if (provided.isPresent()) {
                return provided.get();
            }
        }
        String requesterName = "Employee";
        if (instance.getSubjectEmployeeId() != null) {
            Map<UUID, String> names = employeeService.displayNames(List.of(instance.getSubjectEmployeeId()));
            if (names != null && names.get(instance.getSubjectEmployeeId()) != null) {
                requesterName = names.get(instance.getSubjectEmployeeId());
            }
        }
        String flowLabel =
                instance.getFlowType() != null ? instance.getFlowType().name() : "Approval";
        return new ApprovalSubjectDetails(requesterName, flowLabel, "-", "-", "-", "Not specified");
    }

    private String evaluateAvailability(
            ApprovalEmailActionToken tokenEntity, ApprovalStep step, ApprovalInstance instance) {
        if (tokenEntity.getExpiresAt().isBefore(clock.instant())) {
            return "EXPIRED";
        }
        if (instance.getStatus() != InstanceStatus.PENDING) {
            return "ALREADY_DECIDED";
        }
        if (step.getDecision() != null) {
            if (step.getEscalatedFromEmployeeId() != null
                    && step.getEscalatedFromEmployeeId().equals(tokenEntity.getApproverEmployeeId())
                    && "Escalated to next approver".equals(step.getComment())) {
                return "ESCALATED";
            }
            return "ALREADY_DECIDED";
        }
        if (step.getAssigneeEmployeeId() == null
                || !step.getAssigneeEmployeeId().equals(tokenEntity.getApproverEmployeeId())) {
            return "ESCALATED";
        }
        if (tokenEntity.getUsedAt() != null) {
            return "USED";
        }
        return "READY";
    }

    private static String availabilityMessage(String state, ApprovalEmailActionType action, ApprovalInstance instance) {
        return switch (state) {
            case "READY" ->
                action == ApprovalEmailActionType.APPROVE
                        ? "Confirm below to approve this request."
                        : "Please provide a reason and confirm to reject this request.";
            case "ESCALATED" ->
                "This approval step has already been escalated or reassigned and can no longer be acted on from this link.";
            case "ALREADY_DECIDED" ->
                "This request has already been " + instance.getStatus().name().toLowerCase() + ".";
            case "USED" -> "This email link has already been used.";
            case "EXPIRED" -> "This approval link has expired.";
            default -> "This approval link is no longer active.";
        };
    }

    private record TokenClaims(UUID tenantId, UUID tokenId, ApprovalEmailActionType action, Instant expiresAt) {}

    public record EmailActionLinks(String approveUrl, String rejectUrl) {}

    public record EmailActionPreviewResponse(
            String status,
            String action,
            String message,
            String requesterName,
            String subjectTypeLabel,
            String fromDate,
            String toDate,
            String daysCount,
            String reason,
            String flowType) {}

    public record EmailActionConfirmRequest(String token, String comment) {}

    public record EmailActionConfirmResponse(String status, String decision, String instanceStatus, String message) {}

    public static class InvalidEmailActionTokenException extends RuntimeException {
        public InvalidEmailActionTokenException() {
            super("This approval link is invalid or has expired.");
        }
    }
}
