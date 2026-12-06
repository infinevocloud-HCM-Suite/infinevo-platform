package com.infinevo.payroll.tdsrate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** W-125.5 §7 — {@code TdsPayeeRateServiceImpl} against stand-in repositories. */
class TdsPayeeRateServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final LocalDate APRIL_2026 = LocalDate.of(2026, 4, 1);

    private TdsPaymentKindRuleRepository ruleRepo;
    private TdsPayeeRateSettingRepository settingRepo;
    private TdsPayeeRateHistoryRepository historyRepo;
    private final List<TdsPaymentKindRule> rules = new ArrayList<>();
    private final Map<String, TdsPayeeRateSetting> saved = new HashMap<>();
    private TdsPayeeRateServiceImpl service;

    @BeforeEach
    void setUp() {
        TdsPaymentKindRepository kindRepo = mock(TdsPaymentKindRepository.class);
        ruleRepo = mock(TdsPaymentKindRuleRepository.class);
        settingRepo = mock(TdsPayeeRateSettingRepository.class);
        historyRepo = mock(TdsPayeeRateHistoryRepository.class);
        List<TdsPaymentKind> kinds = List.of(
                new TdsPaymentKind("PROFESSIONAL_FEES", "Professional fees", "393(1)", "6(iii)", "D(b)", 10),
                new TdsPaymentKind(
                        "CONTRACTOR_INDIVIDUAL",
                        "Contractor – individual or HUF (incl. manpower supply)",
                        "393(1)",
                        "6(i)",
                        "D(a)",
                        30),
                new TdsPaymentKind(
                        "DIRECTOR_FEES", "Director sitting fees (not salary)", "393(1)", "6(iii)", "D(b)", 50));
        when(kindRepo.findAllByOrderBySortOrderAsc()).thenReturn(kinds);
        when(kindRepo.findById(anyString())).thenAnswer(inv -> kinds.stream()
                .filter(k -> k.getCode().equals(inv.getArgument(0)))
                .findFirst());
        rules.add(rule("PROFESSIONAL_FEES", APRIL_2026, null, "10.00", TdsThresholdRule.ANNUAL, null, "50000"));
        rules.add(rule(
                "CONTRACTOR_INDIVIDUAL",
                APRIL_2026,
                null,
                "1.00",
                TdsThresholdRule.SINGLE_OR_ANNUAL,
                "30000",
                "100000"));
        rules.add(rule("DIRECTOR_FEES", APRIL_2026, null, "10.00", TdsThresholdRule.NONE, null, null));
        when(ruleRepo.inForce(any())).thenAnswer(inv -> {
            LocalDate day = inv.getArgument(0);
            return rules.stream().filter(r -> r.inForceOn(day)).toList();
        });
        when(settingRepo.findByTenantIdAndKindCode(eq(TENANT), anyString()))
                .thenAnswer(inv -> Optional.ofNullable(saved.get((String) inv.getArgument(1))));
        when(settingRepo.findByTenantId(TENANT)).thenAnswer(inv -> List.copyOf(saved.values()));
        when(settingRepo.save(any())).thenAnswer(inv -> {
            TdsPayeeRateSetting s = inv.getArgument(0);
            saved.put(s.getKindCode(), s);
            return s;
        });
        org.mockito.Mockito.doAnswer(inv -> saved.remove(((TdsPayeeRateSetting) inv.getArgument(0)).getKindCode()))
                .when(settingRepo)
                .delete(any());
        service = new TdsPayeeRateServiceImpl(
                kindRepo,
                ruleRepo,
                settingRepo,
                historyRepo,
                Clock.fixed(Instant.parse("2026-12-05T06:00:00Z"), ZoneId.of("Asia/Kolkata")));
        TenantContext.set(TENANT);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static TdsPaymentKindRule rule(
            String kind,
            LocalDate from,
            LocalDate to,
            String rate,
            TdsThresholdRule thresholdRule,
            String single,
            String annual) {
        return new TdsPaymentKindRule(
                kind,
                from,
                to,
                new BigDecimal(rate),
                thresholdRule,
                single == null ? null : new BigDecimal(single),
                annual == null ? null : new BigDecimal(annual),
                new BigDecimal("20.00"));
    }

    private static TdsPayeeRateRequest professional(String rate, String annual, String reason) {
        return new TdsPayeeRateRequest(
                new BigDecimal(rate), null, new BigDecimal(annual), new BigDecimal("20"), reason);
    }

    private TdsPayeeRateHistory lastHistory() {
        ArgumentCaptor<TdsPayeeRateHistory> captor = ArgumentCaptor.forClass(TdsPayeeRateHistory.class);
        verify(historyRepo, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("a kind with no company row uses the suggestion, source SUGGESTED, no warnings")
    void suggestionWithNoRow() {
        List<TdsPayeeRateResponse> rows = service.list();

        assertThat(rows)
                .extracting(TdsPayeeRateResponse::kindCode)
                .containsExactly("PROFESSIONAL_FEES", "CONTRACTOR_INDIVIDUAL", "DIRECTOR_FEES");
        TdsPayeeRateResponse pro = rows.get(0);
        assertThat(pro.source()).isEqualTo(TdsRateSource.SUGGESTED);
        assertThat(pro.company()).isNull();
        assertThat(pro.effective()).isEqualTo(pro.suggested());
        assertThat(pro.effective().annualThreshold()).isEqualByComparingTo("50000");
        assertThat(pro.warnings()).isEmpty();

        TdsPayeeRateEffective effective = service.effective("PROFESSIONAL_FEES", LocalDate.of(2026, 6, 1));
        assertThat(effective.source()).isEqualTo(TdsRateSource.SUGGESTED);
        assertThat(effective.ratePercent()).isEqualByComparingTo("10");
        assertThat(effective.suggestedRatePercent()).isEqualByComparingTo("10");
        assertThat(effective.noPanRatePercent()).isEqualByComparingTo("20");
        assertThat(effective.thresholdRule()).isEqualTo(TdsThresholdRule.ANNUAL);
    }

    @Test
    @DisplayName("a save at or above the suggestion needs no reason and writes a SET history row with before null")
    void saveWritesHistory() {
        TdsPayeeRateResponse row = service.save("professional_fees", professional("12", "50000", null));

        assertThat(row.source()).isEqualTo(TdsRateSource.COMPANY);
        assertThat(row.company().ratePercent()).isEqualByComparingTo("12");
        assertThat(row.warnings()).isEmpty();
        TdsPayeeRateHistory h = lastHistory();
        assertThat(h.getTenantId()).isEqualTo(TENANT);
        assertThat(h.getOperation()).isEqualTo(TdsRateOperation.SET);
        assertThat(h.getBefore()).isNull();
        assertThat(h.getAfter().ratePercent()).isEqualByComparingTo("12");
        assertThat(h.isBelowSuggestion()).isFalse();
        assertThat(h.getReason()).isNull();
        assertThat(h.getChangedBy()).isNotNull();
        assertThat(h.getChangedAt()).isNotNull();

        TdsPayeeRateEffective effective = service.effective("PROFESSIONAL_FEES", LocalDate.of(2026, 6, 1));
        assertThat(effective.source()).isEqualTo(TdsRateSource.COMPANY);
        assertThat(effective.ratePercent()).isEqualByComparingTo("12");
        assertThat(effective.suggestedRatePercent()).isEqualByComparingTo("10");
    }

    @Test
    @DisplayName("a rate below the suggestion without a reason is refused with a reason field error; nothing saved")
    void rateBelowWithoutReasonRefused() {
        assertThatThrownBy(() -> service.save("PROFESSIONAL_FEES", professional("5", "50000", "  ")))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("A reason is required")
                .hasMessageContaining("5.00% is below the suggested 10.00%")
                .satisfies(e -> assertThat(((TdsRateValidationException) e).getFieldErrors())
                        .containsKey("reason"));
        verify(settingRepo, never()).save(any());
        verify(historyRepo, never()).save(any());
    }

    @Test
    @DisplayName(
            "professional threshold 50,000 → 75,000: refused without a reason; with one saved, flagged, in history")
    void thresholdRaisedNeedsReason() {
        assertThatThrownBy(() -> service.save("PROFESSIONAL_FEES", professional("10", "75000", null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("yearly threshold ₹75,000 is above the suggested ₹50,000");

        assertThat(service.check("PROFESSIONAL_FEES", professional("10", "75000", "Agreed with the auditor")))
                .containsExactly("the yearly threshold ₹75,000 is above the suggested ₹50,000");

        TdsPayeeRateResponse row =
                service.save("PROFESSIONAL_FEES", professional("10", "75000", " Agreed with the auditor "));
        assertThat(row.warnings()).containsExactly("annual_threshold");
        TdsPayeeRateHistory h = lastHistory();
        assertThat(h.isBelowSuggestion()).isTrue();
        assertThat(h.getReason()).isEqualTo("Agreed with the auditor");
        assertThat(h.getAfter().annualThreshold()).isEqualByComparingTo("75000");
    }

    @Test
    @DisplayName("a threshold lowered below the suggestion needs no reason")
    void thresholdLoweredNeedsNoReason() {
        TdsPayeeRateResponse row = service.save("PROFESSIONAL_FEES", professional("10", "40000", null));

        assertThat(row.warnings()).isEmpty();
        assertThat(lastHistory().isBelowSuggestion()).isFalse();
    }

    @Test
    @DisplayName("ranges: rate over 100, negative threshold, three decimals, a threshold the rule does not take")
    void ranges() {
        assertThatThrownBy(() -> service.save("PROFESSIONAL_FEES", professional("101", "50000", null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("between 0 and 100");
        assertThatThrownBy(() -> service.save("PROFESSIONAL_FEES", professional("10", "-1", null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("must not be negative");
        assertThatThrownBy(() -> service.save("PROFESSIONAL_FEES", professional("10.125", "50000", null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("2 decimal places");
        assertThatThrownBy(() -> service.save(
                        "PROFESSIONAL_FEES",
                        new TdsPayeeRateRequest(
                                BigDecimal.TEN, new BigDecimal("30000"), new BigDecimal("50000"), BigDecimal.TEN, "x")))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("single-bill threshold does not apply");
        assertThatThrownBy(() -> service.save(
                        "CONTRACTOR_INDIVIDUAL",
                        new TdsPayeeRateRequest(
                                BigDecimal.ONE, null, new BigDecimal("100000"), new BigDecimal("20"), null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("single-bill threshold is required");
        assertThatThrownBy(() -> service.save(
                        "DIRECTOR_FEES",
                        new TdsPayeeRateRequest(BigDecimal.TEN, null, new BigDecimal("1"), new BigDecimal("20"), null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("yearly threshold does not apply");
        assertThatThrownBy(() -> service.save("NOPE", professional("10", "50000", null)))
                .isInstanceOf(TdsRateNotFoundException.class);
        verify(historyRepo, never()).save(any());
    }

    @Test
    @DisplayName("10 and 10.00 are the same rate (compareTo); the no-PAN rate below 20% needs a reason")
    void compareToAndNoPan() {
        assertThat(service.check("PROFESSIONAL_FEES", professional("10.0", "50000.00", null)))
                .isEmpty();
        assertThatThrownBy(() -> service.save(
                        "PROFESSIONAL_FEES",
                        new TdsPayeeRateRequest(BigDecimal.TEN, null, new BigDecimal("50000"), BigDecimal.TEN, null)))
                .isInstanceOf(TdsRateValidationException.class)
                .hasMessageContaining("no-PAN rate 10.00% is below the suggested 20.00%");
    }

    @Test
    @DisplayName("reset deletes the company row and writes a RESET row with before and no after; none to reset is 404")
    void resetDeletesAndWritesHistory() {
        service.save("PROFESSIONAL_FEES", professional("5", "50000", "Lower agreed"));

        service.reset("PROFESSIONAL_FEES", "Back to the law");

        verify(settingRepo).delete(any());
        TdsPayeeRateHistory h = lastHistory();
        assertThat(h.getOperation()).isEqualTo(TdsRateOperation.RESET);
        assertThat(h.getBefore().ratePercent()).isEqualByComparingTo("5");
        assertThat(h.getAfter()).isNull();
        assertThat(h.isBelowSuggestion()).isFalse();
        assertThat(h.getReason()).isEqualTo("Back to the law");
        assertThat(service.list().get(0).source()).isEqualTo(TdsRateSource.SUGGESTED);

        assertThatThrownBy(() -> service.reset("PROFESSIONAL_FEES")).isInstanceOf(TdsRateNotFoundException.class);
    }

    @Test
    @DisplayName(
            "effective picks the rule in force on the date: a later rule wins from its start, none before 2026-04-01")
    void effectivePicksRuleInForce() {
        rules.set(
                0,
                rule(
                        "PROFESSIONAL_FEES",
                        APRIL_2026,
                        LocalDate.of(2027, 3, 31),
                        "10.00",
                        TdsThresholdRule.ANNUAL,
                        null,
                        "50000"));
        rules.add(rule(
                "PROFESSIONAL_FEES", LocalDate.of(2027, 4, 1), null, "7.50", TdsThresholdRule.ANNUAL, null, "60000"));

        assertThat(service.effective("PROFESSIONAL_FEES", LocalDate.of(2027, 3, 31))
                        .suggestedRatePercent())
                .isEqualByComparingTo("10");
        TdsPayeeRateEffective later = service.effective("PROFESSIONAL_FEES", LocalDate.of(2027, 4, 1));
        assertThat(later.suggestedRatePercent()).isEqualByComparingTo("7.50");
        assertThat(later.annualThreshold()).isEqualByComparingTo("60000");
        assertThat(later.ruleEffectiveFrom()).isEqualTo(LocalDate.of(2027, 4, 1));
        assertThatThrownBy(() -> service.effective("PROFESSIONAL_FEES", LocalDate.of(2026, 3, 31)))
                .isInstanceOf(TdsRateNotFoundException.class);
    }

    @Test
    @DisplayName("history reads newest first, scoped to the bound tenant and kind")
    void historyScoped() {
        when(historyRepo.findByTenantIdAndKindCodeOrderByChangedAtDesc(TENANT, "PROFESSIONAL_FEES"))
                .thenReturn(List.of(new TdsPayeeRateHistory(
                        TENANT,
                        "PROFESSIONAL_FEES",
                        TdsRateOperation.SET,
                        null,
                        new TdsPayeeRateValues(BigDecimal.TEN, null, new BigDecimal("50000"), new BigDecimal("20")),
                        false,
                        null,
                        UUID.randomUUID())));

        List<TdsPayeeRateHistoryResponse> history = service.history("professional_fees");

        assertThat(history).hasSize(1);
        assertThat(history.get(0).operation()).isEqualTo(TdsRateOperation.SET);
        assertThat(history.get(0).changedByName()).isNull();
    }

    @Test
    @DisplayName("amounts and rates read as the screen writes them")
    void text() {
        assertThat(TdsRateText.rupees(new BigDecimal("50000.0000"))).isEqualTo("₹50,000");
        assertThat(TdsRateText.rupees(new BigDecimal("100000"))).isEqualTo("₹1,00,000");
        assertThat(TdsRateText.rupees(new BigDecimal("12345678.5"))).isEqualTo("₹1,23,45,678.50");
        assertThat(TdsRateText.rupees(new BigDecimal("999"))).isEqualTo("₹999");
        assertThat(TdsRateText.percent(new BigDecimal("2"))).isEqualTo("2.00%");
    }
}
