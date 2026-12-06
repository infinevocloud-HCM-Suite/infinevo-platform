package com.infinevo.payroll.tdsrate;

import com.infinevo.core.user.ActorNameService;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link TdsPayeeRateService} (W-125.5). The shape of
 * {@code ProfessionalTaxServiceImpl}: a company row overrides a reference suggestion, and every save or reset writes a
 * history row with who and when ({@code statutory/pt/ProfessionalTaxServiceImpl.java:181-287}).
 */
@Service
public class TdsPayeeRateServiceImpl implements TdsPayeeRateService {

    /** Field names, as the request and response carry them. */
    static final String RATE = "rate_percent";

    static final String SINGLE_BILL = "single_bill_threshold";
    static final String ANNUAL = "annual_threshold";
    static final String NO_PAN = "no_pan_rate_percent";
    static final String REASON = "reason";

    static final int MAX_REASON = 500;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    /** NUMERIC(19,4): fifteen digits before the point. */
    private static final BigDecimal MAX_THRESHOLD = new BigDecimal("999999999999999.9999");

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final TdsPaymentKindRepository kinds;
    private final TdsPaymentKindRuleRepository rules;
    private final TdsPayeeRateSettingRepository settings;
    private final TdsPayeeRateHistoryRepository histories;
    private final Clock clock;

    /**
     * Names the person on each history row (D-79). Setter-injected and optional, as in {@code SettlementServiceImpl};
     * {@code null} sends the names as null.
     */
    private ActorNameService actorNameService;

    @Autowired
    public TdsPayeeRateServiceImpl(
            TdsPaymentKindRepository kinds,
            TdsPaymentKindRuleRepository rules,
            TdsPayeeRateSettingRepository settings,
            TdsPayeeRateHistoryRepository histories) {
        this(kinds, rules, settings, histories, Clock.system(INDIA));
    }

    TdsPayeeRateServiceImpl(
            TdsPaymentKindRepository kinds,
            TdsPaymentKindRuleRepository rules,
            TdsPayeeRateSettingRepository settings,
            TdsPayeeRateHistoryRepository histories,
            Clock clock) {
        this.kinds = Objects.requireNonNull(kinds, "kinds must not be null");
        this.rules = Objects.requireNonNull(rules, "rules must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.histories = Objects.requireNonNull(histories, "histories must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Autowired(required = false)
    void setActorNameService(ActorNameService actorNameService) {
        this.actorNameService = actorNameService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TdsPayeeRateResponse> list() {
        UUID tenantId = TenantContext.require();
        Map<String, TdsPaymentKindRule> inForce = rulesInForce(today());
        Map<String, TdsPayeeRateSetting> saved = settings.findByTenantId(tenantId).stream()
                .collect(Collectors.toMap(TdsPayeeRateSetting::getKindCode, Function.identity(), (a, b) -> a));
        List<TdsPayeeRateResponse> rows = new ArrayList<>();
        for (TdsPaymentKind kind : kinds.findAllByOrderBySortOrderAsc()) {
            TdsPaymentKindRule rule = inForce.get(kind.getCode());
            if (rule != null) {
                rows.add(row(kind, rule, saved.get(kind.getCode())));
            }
        }
        return rows;
    }

    @Override
    @Transactional
    public TdsPayeeRateResponse save(String kind, TdsPayeeRateRequest request) {
        UUID tenantId = TenantContext.require();
        TdsPaymentKind paymentKind = kind(kind);
        TdsPaymentKindRule rule = rule(paymentKind.getCode(), today());
        Checked checked = checked(rule, request);

        String actor = actorLabel();
        Optional<TdsPayeeRateSetting> existing = settings.findByTenantIdAndKindCode(tenantId, paymentKind.getCode());
        TdsPayeeRateValues before = existing.map(TdsPayeeRateSetting::values).orElse(null);
        TdsPayeeRateSetting setting;
        if (existing.isPresent()) {
            setting = existing.get();
            setting.update(checked.values(), actor);
        } else {
            setting = new TdsPayeeRateSetting(tenantId, paymentKind.getCode(), checked.values(), actor);
        }
        setting = settings.save(setting);
        histories.save(new TdsPayeeRateHistory(
                tenantId,
                paymentKind.getCode(),
                TdsRateOperation.SET,
                before,
                checked.values(),
                !checked.deviations().isEmpty(),
                checked.reason(),
                actorUserId()));
        return row(paymentKind, rule, setting);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> check(String kind, TdsPayeeRateRequest request) {
        TenantContext.require();
        TdsPaymentKind paymentKind = kind(kind);
        TdsPaymentKindRule rule = rule(paymentKind.getCode(), today());
        return List.copyOf(checked(rule, request).deviations().values());
    }

    /** Its own transaction: the interface's default would call {@link #reset(String, String)} past the proxy. */
    @Override
    @Transactional
    public void reset(String kind) {
        reset(kind, null);
    }

    @Override
    @Transactional
    public void reset(String kind, String reason) {
        UUID tenantId = TenantContext.require();
        TdsPaymentKind paymentKind = kind(kind);
        String why = reason(reason);
        TdsPayeeRateSetting setting = settings.findByTenantIdAndKindCode(tenantId, paymentKind.getCode())
                .orElseThrow(() -> new TdsRateNotFoundException(
                        paymentKind.getName() + " already uses the suggested values: there is nothing to reset"));
        TdsPayeeRateValues before = setting.values();
        settings.delete(setting);
        histories.save(new TdsPayeeRateHistory(
                tenantId, paymentKind.getCode(), TdsRateOperation.RESET, before, null, false, why, actorUserId()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TdsPayeeRateHistoryResponse> history(String kind) {
        UUID tenantId = TenantContext.require();
        TdsPaymentKind paymentKind = kind(kind);
        List<TdsPayeeRateHistory> rows =
                histories.findByTenantIdAndKindCodeOrderByChangedAtDesc(tenantId, paymentKind.getCode());
        Map<String, String> names = names(rows);
        return rows.stream()
                .map(h -> new TdsPayeeRateHistoryResponse(
                        h.getId(),
                        h.getKindCode(),
                        h.getOperation(),
                        h.getBefore(),
                        h.getAfter(),
                        h.isBelowSuggestion(),
                        h.getReason(),
                        h.getChangedAt(),
                        h.getChangedBy(),
                        names.get(h.getChangedBy().toString())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public TdsPayeeRateEffective effective(String kindCode, LocalDate onDate) {
        Objects.requireNonNull(onDate, "onDate must not be null");
        UUID tenantId = TenantContext.require();
        TdsPaymentKind kind = kind(kindCode);
        TdsPaymentKindRule rule = rule(kind.getCode(), onDate);
        TdsPayeeRateValues suggested = rule.suggestion();
        Optional<TdsPayeeRateSetting> saved = settings.findByTenantIdAndKindCode(tenantId, kind.getCode());
        TdsPayeeRateValues values = saved.map(TdsPayeeRateSetting::values).orElse(suggested);
        return new TdsPayeeRateEffective(
                kind.getCode(),
                kind.getName(),
                rule.getThresholdRule(),
                values.ratePercent(),
                values.singleBillThreshold(),
                values.annualThreshold(),
                values.noPanRatePercent(),
                suggested.ratePercent(),
                suggested.singleBillThreshold(),
                suggested.annualThreshold(),
                suggested.noPanRatePercent(),
                saved.isPresent() ? TdsRateSource.COMPANY : TdsRateSource.SUGGESTED,
                rule.getEffectiveFrom());
    }

    // ── checks

    /** The request's values, normalised; the fields that need a reason, with a sentence each; the reason. */
    record Checked(TdsPayeeRateValues values, Map<String, String> deviations, String reason) {}

    /** Every check of a save (W-125.5 §2 item 3, §4): ranges, the rule's thresholds, then the reason. */
    static Checked checked(TdsPaymentKindRule rule, TdsPayeeRateRequest request) {
        if (request == null) {
            throw new TdsRateValidationException("Request body must not be null");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        BigDecimal rate = percent(request.ratePercent(), RATE, "The rate", errors);
        BigDecimal noPan = percent(request.noPanRatePercent(), NO_PAN, "The no-PAN rate", errors);
        boolean usesSingle = rule.getThresholdRule() == TdsThresholdRule.SINGLE_OR_ANNUAL;
        boolean usesAnnual = rule.getThresholdRule() != TdsThresholdRule.NONE;
        BigDecimal single =
                threshold(request.singleBillThreshold(), usesSingle, SINGLE_BILL, "The single-bill threshold", errors);
        BigDecimal annual = threshold(request.annualThreshold(), usesAnnual, ANNUAL, "The yearly threshold", errors);
        String reason = request.reason() == null ? null : request.reason().trim();
        if (reason != null && reason.length() > MAX_REASON) {
            errors.put(REASON, "The reason must be at most " + MAX_REASON + " characters");
        }
        if (!errors.isEmpty()) {
            throw new TdsRateValidationException(String.join("; ", errors.values()), errors);
        }
        TdsPayeeRateValues values = new TdsPayeeRateValues(rate, single, annual, noPan);
        Map<String, String> deviations = deviations(rule.suggestion(), values);
        String why = reason == null || reason.isEmpty() ? null : reason;
        if (!deviations.isEmpty() && why == null) {
            String message = "A reason is required: " + String.join("; ", deviations.values());
            throw new TdsRateValidationException(message, Map.of(REASON, message));
        }
        return new Checked(values, deviations, why);
    }

    /**
     * The fields that need a reason: a rate below the suggestion, a threshold above it (founder 2026-12-05). Compared
     * with {@code compareTo}, so 10 and 10.00 are equal.
     */
    static Map<String, String> deviations(TdsPayeeRateValues suggested, TdsPayeeRateValues values) {
        Map<String, String> out = new LinkedHashMap<>();
        if (below(values.ratePercent(), suggested.ratePercent())) {
            out.put(
                    RATE,
                    "the rate " + TdsRateText.percent(values.ratePercent()) + " is below the suggested "
                            + TdsRateText.percent(suggested.ratePercent()));
        }
        if (above(values.singleBillThreshold(), suggested.singleBillThreshold())) {
            out.put(
                    SINGLE_BILL,
                    "the single-bill threshold " + TdsRateText.rupees(values.singleBillThreshold())
                            + " is above the suggested " + TdsRateText.rupees(suggested.singleBillThreshold()));
        }
        if (above(values.annualThreshold(), suggested.annualThreshold())) {
            out.put(
                    ANNUAL,
                    "the yearly threshold " + TdsRateText.rupees(values.annualThreshold()) + " is above the suggested "
                            + TdsRateText.rupees(suggested.annualThreshold()));
        }
        if (below(values.noPanRatePercent(), suggested.noPanRatePercent())) {
            out.put(
                    NO_PAN,
                    "the no-PAN rate " + TdsRateText.percent(values.noPanRatePercent()) + " is below the suggested "
                            + TdsRateText.percent(suggested.noPanRatePercent()));
        }
        return out;
    }

    private static boolean below(BigDecimal value, BigDecimal suggested) {
        return value != null && suggested != null && value.compareTo(suggested) < 0;
    }

    private static boolean above(BigDecimal value, BigDecimal suggested) {
        return value != null && suggested != null && value.compareTo(suggested) > 0;
    }

    private static BigDecimal percent(BigDecimal value, String field, String label, Map<String, String> errors) {
        if (value == null) {
            errors.put(field, label + " is required");
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(HUNDRED) > 0) {
            errors.put(field, label + " must be between 0 and 100");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " may have at most 2 decimal places");
            return null;
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal threshold(
            BigDecimal value, boolean used, String field, String label, Map<String, String> errors) {
        if (!used) {
            if (value != null) {
                errors.put(field, label + " does not apply to this payment kind");
            }
            return null;
        }
        if (value == null) {
            errors.put(field, label + " is required for this payment kind");
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            errors.put(field, label + " must not be negative");
            return null;
        }
        if (value.compareTo(MAX_THRESHOLD) > 0) {
            errors.put(field, label + " is too large");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " may have at most 2 decimal places");
            return null;
        }
        return value.setScale(4, RoundingMode.UNNECESSARY);
    }

    private static String reason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.length() > MAX_REASON) {
            throw new TdsRateValidationException(
                    "The reason must be at most " + MAX_REASON + " characters",
                    Map.of(REASON, "The reason must be at most " + MAX_REASON + " characters"));
        }
        return trimmed;
    }

    // ── reads

    private TdsPayeeRateResponse row(TdsPaymentKind kind, TdsPaymentKindRule rule, TdsPayeeRateSetting saved) {
        TdsPayeeRateValues suggested = rule.suggestion();
        TdsPayeeRateValues company = saved == null ? null : saved.values();
        TdsPayeeRateValues effective = company == null ? suggested : company;
        return new TdsPayeeRateResponse(
                kind.getCode(),
                kind.getName(),
                kind.getActSection(),
                kind.getTableSlNo(),
                kind.getSubItem(),
                rule.getThresholdRule(),
                rule.getEffectiveFrom(),
                suggested,
                company,
                effective,
                company == null ? TdsRateSource.SUGGESTED : TdsRateSource.COMPANY,
                company == null
                        ? List.of()
                        : List.copyOf(deviations(suggested, company).keySet()));
    }

    private TdsPaymentKind kind(String code) {
        String norm = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (norm.isEmpty()) {
            throw new TdsRateNotFoundException("A payment kind is required");
        }
        return kinds.findById(norm).orElseThrow(() -> new TdsRateNotFoundException("Unknown payment kind: " + code));
    }

    /** The kind's rule in force on {@code day}; the latest {@code effective_from} when two overlap. */
    private TdsPaymentKindRule rule(String kindCode, LocalDate day) {
        TdsPaymentKindRule rule = rulesInForce(day).get(kindCode);
        if (rule == null) {
            throw new TdsRateNotFoundException("No suggested TDS values for " + kindCode + " are in force on " + day);
        }
        return rule;
    }

    private Map<String, TdsPaymentKindRule> rulesInForce(LocalDate day) {
        Map<String, TdsPaymentKindRule> out = new LinkedHashMap<>();
        rules.inForce(day).stream()
                .filter(r -> r.inForceOn(day))
                .sorted(Comparator.comparing(TdsPaymentKindRule::getEffectiveFrom)
                        .reversed())
                .forEach(r -> out.putIfAbsent(r.getKindCode(), r));
        return out;
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private Map<String, String> names(List<TdsPayeeRateHistory> rows) {
        if (actorNameService == null || rows.isEmpty()) {
            return Map.of();
        }
        try {
            return actorNameService.displayNames(rows.stream()
                    .map(h -> h.getChangedBy().toString())
                    .distinct()
                    .toList());
        } catch (RuntimeException e) {
            // A name is a convenience: the history reads without it.
            return Map.of();
        }
    }

    // ── who (as ProfessionalTaxServiceImpl.java:451-487)

    private static UUID actorUserId() {
        String subject = subject();
        if (subject != null) {
            try {
                return UUID.fromString(subject);
            } catch (IllegalArgumentException e) {
                // Not a UUID subject.
            }
        }
        return new UUID(0L, 0L);
    }

    private static String actorLabel() {
        String subject = subject();
        return subject == null || subject.isBlank() ? "system" : subject;
    }

    private static String subject() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        String subject = auth.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : null;
        return subject == null || subject.isBlank() ? auth.getName() : subject;
    }
}
