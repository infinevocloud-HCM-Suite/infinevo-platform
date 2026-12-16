package com.infinevo.payroll.reimbursement;

import com.infinevo.core.approval.ApprovalFlowType;
import com.infinevo.core.approval.ApprovalService;
import com.infinevo.core.approval.SubjectRef;
import com.infinevo.core.document.DocumentKind;
import com.infinevo.core.document.DocumentResponse;
import com.infinevo.core.document.DocumentService;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.payinput.PayInputPosting;
import com.infinevo.core.payinput.PayInputPostingState;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.payroll.component.Reimbursement;
import com.infinevo.payroll.component.ReimbursementRepository;
import com.infinevo.shared.tenant.TenantContext;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link ReimbursementClaimService} (W-35.1).
 */
@Service
public class ReimbursementClaimServiceImpl implements ReimbursementClaimService {

    private final ReimbursementClaimRepository claimRepository;
    private final ReimbursementRepository reimbursementRepository;
    private final ApprovalService approvalService;
    private final EmployeeService employeeService;
    private final DocumentService documentService;
    private final ClaimPostingPeriod claimPostingPeriod;
    private final PayInputService payInputService;

    public ReimbursementClaimServiceImpl(
            ReimbursementClaimRepository claimRepository,
            ReimbursementRepository reimbursementRepository,
            ApprovalService approvalService,
            EmployeeService employeeService,
            DocumentService documentService) {
        this(claimRepository, reimbursementRepository, approvalService, employeeService, documentService, null, null);
    }

    @Autowired
    public ReimbursementClaimServiceImpl(
            ReimbursementClaimRepository claimRepository,
            ReimbursementRepository reimbursementRepository,
            ApprovalService approvalService,
            EmployeeService employeeService,
            DocumentService documentService,
            ClaimPostingPeriod claimPostingPeriod,
            PayInputService payInputService) {
        this.claimRepository = Objects.requireNonNull(claimRepository, "claimRepository must not be null");
        this.reimbursementRepository =
                Objects.requireNonNull(reimbursementRepository, "reimbursementRepository must not be null");
        this.approvalService = Objects.requireNonNull(approvalService, "approvalService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.documentService = Objects.requireNonNull(documentService, "documentService must not be null");
        this.claimPostingPeriod = claimPostingPeriod;
        this.payInputService = payInputService;
    }

    @Override
    @Transactional
    public ReimbursementClaimResponse submit(ReimbursementClaimRequest request) {
        UUID tenantId = TenantContext.require();
        EmployeeResponse employee = employeeService
                .currentEmployee()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));

        if (request == null) {
            throw new ReimbursementClaimValidationException("Request payload must not be null");
        }

        // 1. requested_amount > 0 and scale at most 2
        BigDecimal requestedAmount = request.requestedAmount();
        if (requestedAmount == null || requestedAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ReimbursementClaimValidationException("requested_amount must be greater than 0");
        }
        if (requestedAmount.scale() > 2) {
            throw new ReimbursementClaimValidationException("requested_amount scale must be at most 2");
        }

        // 2. bill_date not after today
        LocalDate billDate = request.billDate();
        if (billDate == null) {
            throw new ReimbursementClaimValidationException("bill_date must not be null");
        }
        if (billDate.isAfter(LocalDate.now())) {
            throw new ReimbursementClaimValidationException("bill_date must not be after today");
        }

        // 3. description at most 500 characters
        if (request.description() != null && request.description().length() > 500) {
            throw new ReimbursementClaimValidationException("description must be at most 500 characters");
        }

        // 4. reimbursement_id is an active, undeleted row of payroll.reimbursement in the bound tenant
        if (request.reimbursementId() == null) {
            throw new ReimbursementClaimValidationException("reimbursement_id must not be null");
        }
        Reimbursement component = reimbursementRepository
                .findByIdAndTenantIdAndDeletedFalse(request.reimbursementId(), tenantId)
                .orElseThrow(() -> new ReimbursementClaimValidationException(
                        "Reimbursement component not found: " + request.reimbursementId()));
        if (!component.isActive()) {
            throw new ReimbursementClaimValidationException(
                    "Reimbursement component is not active: " + request.reimbursementId());
        }

        // 5. document_id, when given, is of kind REIMBURSEMENT_RECEIPT whose employee is the caller
        if (request.documentId() != null) {
            try {
                DocumentResponse doc = documentService.get(request.documentId());
                if (doc.kind() != DocumentKind.REIMBURSEMENT_RECEIPT) {
                    throw new ReimbursementClaimValidationException(
                            "Document must be of kind REIMBURSEMENT_RECEIPT, found: " + doc.kind());
                }
                if (!Objects.equals(doc.employeeId(), employee.id())) {
                    throw new ReimbursementClaimValidationException(
                            "Document does not belong to caller: " + request.documentId());
                }
            } catch (DocumentService.NotFoundException e) {
                throw new ReimbursementClaimValidationException("Document not found: " + request.documentId());
            }
        }

        String actor = employee.workEmail() != null ? employee.workEmail() : "system";
        ReimbursementClaim claim = new ReimbursementClaim(
                tenantId,
                employee.id(),
                component.getId(),
                requestedAmount,
                billDate,
                request.description(),
                request.documentId(),
                actor);
        claim = claimRepository.save(claim);

        // Start approval instance with subject payroll.employee_reimbursement_request
        SubjectRef subject = new SubjectRef("payroll.employee_reimbursement_request", claim.getId());
        UUID instanceId = approvalService.start(ApprovalFlowType.REIMBURSEMENT, subject, employee.id());
        claim.setApprovalInstanceId(instanceId);
        claim = claimRepository.save(claim);

        return respond(claim, component);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReimbursementClaimResponse> listOwn() {
        UUID tenantId = TenantContext.require();
        EmployeeResponse employee = employeeService
                .currentEmployee()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));

        List<ReimbursementClaim> claims =
                claimRepository.findByTenantIdAndEmployeeIdOrderByCreatedAtDesc(tenantId, employee.id());
        if (claims.isEmpty()) {
            return Collections.emptyList();
        }

        Map<UUID, Reimbursement> componentMap = loadComponents(claims);
        Map<UUID, String> names = loadNames(claims);
        return claims.stream()
                .map(c -> ReimbursementClaimResponse.from(
                        c,
                        componentMap.get(c.getReimbursementId()),
                        names.get(c.getEmployeeId()),
                        c.getApprovedBy() == null ? null : names.get(c.getApprovedBy())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ReimbursementClaimResponse getOwn(UUID id) {
        UUID tenantId = TenantContext.require();
        EmployeeResponse employee = employeeService
                .currentEmployee()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));

        ReimbursementClaim claim = claimRepository
                .findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id));

        if (!Objects.equals(claim.getEmployeeId(), employee.id())) {
            throw new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id);
        }

        Reimbursement component =
                reimbursementRepository.findById(claim.getReimbursementId()).orElse(null);
        String willPostTo = null;
        PayInputPostingState willPostState = null;
        if (claim.getStatus() == ClaimStatus.SUBMITTED && claimPostingPeriod != null && payInputService != null) {
            YearMonth startMonth = claimPostingPeriod.startMonth(tenantId, claim);
            PayInputPosting posting = payInputService.posting(startMonth);
            willPostTo = posting.postedPeriod().toString();
            willPostState = posting.state();
        }
        Map<UUID, String> names = loadNames(List.of(claim));
        return ReimbursementClaimResponse.from(
                claim,
                component,
                names.get(claim.getEmployeeId()),
                claim.getApprovedBy() == null ? null : names.get(claim.getApprovedBy()),
                willPostTo,
                willPostState);
    }

    @Override
    @Transactional
    public ReimbursementClaimResponse updateOwn(UUID id, ReimbursementClaimRequest request) {
        UUID tenantId = TenantContext.require();
        EmployeeResponse employee = employeeService
                .currentEmployee()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));

        if (id == null) {
            throw new ReimbursementClaimValidationException("Claim ID must not be null");
        }
        if (request == null) {
            throw new ReimbursementClaimValidationException("Request payload must not be null");
        }

        ReimbursementClaim claim = claimRepository
                .findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id));

        if (!Objects.equals(claim.getEmployeeId(), employee.id())) {
            throw new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id);
        }

        if (claim.getStatus() != ClaimStatus.SUBMITTED) {
            throw new ReimbursementClaimValidationException("Only submitted claims can be edited");
        }

        BigDecimal requestedAmount = request.requestedAmount();
        if (requestedAmount == null || requestedAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ReimbursementClaimValidationException("requested_amount must be greater than 0");
        }
        if (requestedAmount.scale() > 2) {
            throw new ReimbursementClaimValidationException("requested_amount scale must be at most 2");
        }

        LocalDate billDate = request.billDate();
        if (billDate == null) {
            throw new ReimbursementClaimValidationException("bill_date must not be null");
        }
        if (billDate.isAfter(LocalDate.now())) {
            throw new ReimbursementClaimValidationException("bill_date must not be after today");
        }

        if (request.description() != null && request.description().length() > 500) {
            throw new ReimbursementClaimValidationException("description must be at most 500 characters");
        }

        if (request.reimbursementId() == null) {
            throw new ReimbursementClaimValidationException("reimbursement_id must not be null");
        }
        Reimbursement comp = reimbursementRepository
                .findByIdAndTenantIdAndDeletedFalse(request.reimbursementId(), tenantId)
                .orElseThrow(() -> new ReimbursementClaimValidationException(
                        "Reimbursement component not found: " + request.reimbursementId()));
        if (!comp.isActive()) {
            throw new ReimbursementClaimValidationException(
                    "Reimbursement component is not active: " + request.reimbursementId());
        }

        if (request.documentId() != null) {
            try {
                DocumentResponse doc = documentService.get(request.documentId());
                if (doc.kind() != DocumentKind.REIMBURSEMENT_RECEIPT) {
                    throw new ReimbursementClaimValidationException(
                            "Document must be of kind REIMBURSEMENT_RECEIPT, found: " + doc.kind());
                }
                if (!Objects.equals(doc.employeeId(), employee.id())) {
                    throw new ReimbursementClaimValidationException(
                            "Document does not belong to caller: " + request.documentId());
                }
            } catch (DocumentService.NotFoundException e) {
                throw new ReimbursementClaimValidationException("Document not found: " + request.documentId());
            }
        }

        String actor = employee.workEmail() != null ? employee.workEmail() : "system";
        claim.setReimbursementId(comp.getId());
        claim.setRequestedAmount(requestedAmount);
        claim.setBillDate(billDate);
        claim.setDescription(request.description());
        claim.setDocumentId(request.documentId());
        claim.setUpdatedBy(actor);

        claim = claimRepository.save(claim);
        return respond(claim, comp);
    }

    @Override
    @Transactional
    public void deleteOwn(UUID id) {
        UUID tenantId = TenantContext.require();
        EmployeeResponse employee = employeeService
                .currentEmployee()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));

        if (id == null) {
            throw new ReimbursementClaimValidationException("Claim ID must not be null");
        }

        ReimbursementClaim claim = claimRepository
                .findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id));

        if (!Objects.equals(claim.getEmployeeId(), employee.id())) {
            throw new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id);
        }

        if (claim.getStatus() != ClaimStatus.SUBMITTED) {
            throw new ReimbursementClaimValidationException("Only submitted claims can be deleted");
        }

        if (claim.getApprovalInstanceId() != null) {
            try {
                approvalService.cancelInstance(tenantId, claim.getApprovalInstanceId(), "Claim deleted by employee");
            } catch (Exception e) {
                // Log and continue deletion
            }
        }

        claimRepository.delete(claim);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ReimbursementClaimResponse> list(
            UUID employeeId, ClaimStatus status, LocalDate from, LocalDate to, Pageable pageable) {
        UUID tenantId = TenantContext.require();

        Specification<ReimbursementClaim> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            if (employeeId != null) {
                predicates.add(cb.equal(root.get("employeeId"), employeeId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("billDate"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("billDate"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<ReimbursementClaim> page = claimRepository.findAll(spec, pageable);
        Map<UUID, Reimbursement> componentMap = loadComponents(page.getContent());
        Map<UUID, String> names = loadNames(page.getContent());
        return page.map(c -> ReimbursementClaimResponse.from(
                c,
                componentMap.get(c.getReimbursementId()),
                names.get(c.getEmployeeId()),
                c.getApprovedBy() == null ? null : names.get(c.getApprovedBy())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClaimableComponentResponse> claimableComponents() {
        UUID tenantId = TenantContext.require();
        employeeService
                .currentEmployee()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));

        // The same filter submit applies (rule 4 above): the bound tenant, undeleted, active. The repository
        // narrows already; the in-memory check keeps the contract if that finder ever widens.
        return reimbursementRepository.findAllByTenantIdAndActiveAndDeletedFalse(tenantId, true).stream()
                .filter(r -> tenantId.equals(r.getTenantId()) && r.isActive() && !r.isDeleted())
                .sorted(Comparator.comparing(Reimbursement::getName, Comparator.nullsLast(String::compareTo))
                        .thenComparing(Reimbursement::getCode, Comparator.nullsLast(String::compareTo)))
                .map(ClaimableComponentResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ReimbursementClaimResponse get(UUID id) {
        UUID tenantId = TenantContext.require();
        ReimbursementClaim claim = claimRepository
                .findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id));

        Reimbursement component =
                reimbursementRepository.findById(claim.getReimbursementId()).orElse(null);
        ClaimPostingResponse posting = posting(tenantId, claim);
        Map<UUID, String> names = loadNames(List.of(claim));
        return ReimbursementClaimResponse.from(
                claim,
                component,
                names.get(claim.getEmployeeId()),
                claim.getApprovedBy() == null ? null : names.get(claim.getApprovedBy()),
                posting.willPostTo(),
                posting.willPostState());
    }

    @Override
    @Transactional(readOnly = true)
    public ClaimPostingResponse postingForApprover(UUID id) {
        UUID tenantId = TenantContext.require();
        ReimbursementClaim claim = claimRepository
                .findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id));
        // Only someone who may decide this claim's open step; anyone else is told it does not exist.
        if (claim.getApprovalInstanceId() == null
                || approvalService == null
                || !approvalService.callerMayDecide(claim.getApprovalInstanceId())) {
            throw new ReimbursementClaimNotFoundException("Reimbursement claim not found: " + id);
        }
        return posting(tenantId, claim);
    }

    private ClaimPostingResponse posting(UUID tenantId, ReimbursementClaim claim) {
        if (claim.getStatus() != ClaimStatus.SUBMITTED || claimPostingPeriod == null || payInputService == null) {
            return new ClaimPostingResponse(null, null);
        }
        YearMonth startMonth = claimPostingPeriod.startMonth(tenantId, claim);
        PayInputPosting posting = payInputService.posting(startMonth);
        return new ClaimPostingResponse(posting.postedPeriod().toString(), posting.state());
    }

    /**
     * One {@code displayNames} call for the whole page or list (W-47.4 §4): the claimants and, since D-79,
     * the approvers - {@code approved_by} is the deciding step's assignee, an employee id.
     */
    private Map<UUID, String> loadNames(List<ReimbursementClaim> claims) {
        Set<UUID> ids = claims.stream()
                .flatMap(c -> java.util.stream.Stream.of(c.getEmployeeId(), c.getApprovedBy()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<UUID, String> names = employeeService.displayNames(ids);
        return names != null ? names : Collections.emptyMap();
    }

    /** One claim with its claimant's and approver's names, in one {@code displayNames} read. */
    private ReimbursementClaimResponse respond(ReimbursementClaim claim, Reimbursement component) {
        Map<UUID, String> names = loadNames(List.of(claim));
        return ReimbursementClaimResponse.from(
                claim,
                component,
                names.get(claim.getEmployeeId()),
                claim.getApprovedBy() == null ? null : names.get(claim.getApprovedBy()));
    }

    private Map<UUID, Reimbursement> loadComponents(List<ReimbursementClaim> claims) {
        Set<UUID> ids =
                claims.stream().map(ReimbursementClaim::getReimbursementId).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return reimbursementRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Reimbursement::getId, Function.identity()));
    }
}
