package com.infinevo.payroll.tds;

import com.infinevo.core.employee.detail.EmployeeIdentificationResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationService;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.FinalTaxSettled;
import com.infinevo.payroll.payrun.LineKind;
import com.infinevo.payroll.payrun.LineSource;
import com.infinevo.payroll.payrun.PayInputLineContributor;
import com.infinevo.payroll.payrun.PayLine;
import com.infinevo.payroll.payrun.PayLineContributor;
import com.infinevo.payroll.payrun.PayRunEmployeeContext;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.priorpayroll.PriorPayrollTaxQuery;
import com.infinevo.payroll.salary.EmployeeStatutoryProfileService;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Pay line contributor for income tax deducted at source (W-36.1 §3, §4).
 *
 * <p>Produces one {@link LineKind#DEDUCTION} line with {@link LineSource#TAX} and component code
 * {@code "TDS"} per included employee with an active TDS record whose effective period has arrived.
 * The amount spreads the remaining annual tax across the remaining months of the financial year.
 * Runs at {@code @Order(500)}, after statutory lines (400).
 *
 * <p>D-141: no line, and no "No TDS record" note, when the company switch "Deduct TDS in pay run" is off
 * or the employee is not TDS applicable. The tax record is untouched; switched back on, the next run
 * spreads what remains of the annual tax over the months left, because year-to-date counts only the
 * TDS lines actually written.
 *
 * <p>W-90: once a full and final settlement is approved or paid it has worked out the tax of the whole
 * year and deducts the balance itself ({@link FinalTaxSettled}). A regular run for the exit month or
 * later then spreads nothing: it keeps only the TDS it had already deducted when the settlement was
 * approved, which the final tax was worked out net of, and the row says why.
 *
 * <p>W-125.4: with no valid PAN on the employee record ({@link PanCheck}) the tax spread is at least 20% of
 * the annual taxable income ({@link NoPanFloor}). The PAN is read once, only for an employee who gets a TDS
 * line, and only when the annual tax is above zero. The record's annual tax is not changed.
 */
@Component
@Order(500)
public class TaxLineContributor implements PayLineContributor {

    static final String COMPONENT_CODE = PayInputLineContributor.TDS_CODE;
    static final String COMPONENT_NAME = PayInputLineContributor.TDS_NAME;

    private final EmployeeTdsService tdsService;
    private final EmployeePayRunLineRepository lineRepository;
    private final PriorPayrollTaxQuery priorTax;
    private final StatutorySettingsService statutorySettingsService;
    private final EmployeeStatutoryProfileService employeeStatutoryProfileService;
    private final EmployeeIdentificationService identificationService;

    public TaxLineContributor(
            EmployeeTdsService tdsService,
            EmployeePayRunLineRepository lineRepository,
            PriorPayrollTaxQuery priorTax,
            StatutorySettingsService statutorySettingsService,
            EmployeeStatutoryProfileService employeeStatutoryProfileService,
            EmployeeIdentificationService identificationService) {
        this.tdsService = Objects.requireNonNull(tdsService, "tdsService must not be null");
        this.lineRepository = Objects.requireNonNull(lineRepository, "lineRepository must not be null");
        this.priorTax = Objects.requireNonNull(priorTax, "priorTax must not be null");
        this.statutorySettingsService =
                Objects.requireNonNull(statutorySettingsService, "statutorySettingsService must not be null");
        this.employeeStatutoryProfileService = Objects.requireNonNull(
                employeeStatutoryProfileService, "employeeStatutoryProfileService must not be null");
        this.identificationService =
                Objects.requireNonNull(identificationService, "identificationService must not be null");
    }

    static final String NOTE_FINAL_TAX_SETTLED = "Final tax was settled in the full and final settlement";

    private static final String SUGGESTION_NOTE_START = "TDS suggestion pending: annual tax ";
    private static final Pattern SUGGESTED_AMOUNT = Pattern.compile(SUGGESTION_NOTE_START + "[-0-9.]+ ?");

    /** W-90: zero beans in a unit test; the settlement module provides one. */
    private List<FinalTaxSettled> finalTaxSettled = List.of();

    @Autowired(required = false)
    void setFinalTaxSettled(List<FinalTaxSettled> finalTaxSettled) {
        this.finalTaxSettled = finalTaxSettled == null ? List.of() : List.copyOf(finalTaxSettled);
    }

    /** The TDS this regular run carries when a settlement settled the tax of the year; empty when none did. */
    private Optional<BigDecimal> settledTds(PayRunEmployeeContext ctx) {
        for (FinalTaxSettled settled : finalTaxSettled) {
            Optional<BigDecimal> carried =
                    settled.regularRunTds(ctx.tenantId(), ctx.employee().id(), ctx.period());
            if (carried != null && carried.isPresent()) {
                return carried;
            }
        }
        return Optional.empty();
    }

    @Override
    public List<PayLine> contribute(PayRunEmployeeContext ctx) {
        Objects.requireNonNull(ctx, "ctx must not be null");
        // W-30.2 leaves tax on an off-cycle payment to W-36; W-36.1 does not decide it, so an
        // off-cycle run carries no monthly TDS — as structure and loss-of-pay lines.
        // W-90.3: nor does a final settlement - its tax is worked out for the whole year by the
        // settlement and arrives as a TAX_DEDUCTION pay input, written as this same TDS line.
        if (ctx.runType() != PayRunType.REGULAR) {
            return List.of();
        }

        FinancialYear fy = FinancialYear.of(ctx.period().atDay(1));
        Optional<EmployeeTds> recordOpt = tdsService.active(ctx.employee().id(), fy.label());
        if (recordOpt.isEmpty()) {
            return List.of();
        }

        EmployeeTds record = recordOpt.get();
        YearMonth effectiveFrom = YearMonth.parse(record.getEffectiveFromPeriod());
        if (ctx.period().isBefore(effectiveFrom)) {
            return List.of();
        }
        // D-141: read after the record so an employee with nothing to deduct costs no extra query (W-55).
        if (!deductsTds(ctx)) {
            return List.of();
        }

        // W-90: the settlement deducts the balance of the year; this run keeps what it had deducted before.
        Optional<BigDecimal> settled = settledTds(ctx);
        if (settled.isPresent()) {
            if (settled.get().signum() <= 0) {
                return List.of();
            }
            return List.of(new PayLine(
                    LineKind.DEDUCTION,
                    LineSource.TAX,
                    null,
                    COMPONENT_CODE,
                    COMPONENT_NAME,
                    Money.of(settled.get()),
                    false));
        }

        String periodFrom = String.format("%04d-04", fy.startYear());
        String periodTo = ctx.period().toString();
        // W-38.2: tax deducted in months imported through W-38.1 is tax already deducted this year.
        BigDecimal ytd = lineRepository
                .sumTaxLines(ctx.tenantId(), ctx.employee().id(), periodFrom, periodTo, ctx.payrunId())
                .add(priorTax.total(ctx.tenantId(), ctx.employee().id(), fy));

        // W-125.4: with no valid PAN, at least 20% of taxable income. Annual tax zero: nothing, no PAN read.
        BigDecimal annualTax = record.getAnnualTax();
        boolean panValid = annualTax.signum() <= 0 || panValid(ctx);
        BigDecimal target = NoPanFloor.target(annualTax, record.getAnnualTaxableIncome(), panValid);

        // D-145: the same spread the officer's TDS card shows (TdsSpread).
        TdsSpread spread = TdsSpread.of(target, target.compareTo(annualTax) > 0, ytd, effectiveFrom, ctx.period(), fy);
        if (!spread.deducts()) {
            return List.of();
        }

        Money amount = spread.monthlyShare();
        PayLine line =
                new PayLine(LineKind.DEDUCTION, LineSource.TAX, null, COMPONENT_CODE, COMPONENT_NAME, amount, false);

        return List.of(line);
    }

    /**
     * A regular run with no active record for the year says so on the employee's row (§2, §3), unless
     * TDS is switched off for the company or the employee (D-141), when no record is expected.
     */
    @Override
    public String note(PayRunEmployeeContext ctx) {
        if (ctx.runType() != PayRunType.REGULAR) {
            return null;
        }
        String fy = FinancialYear.of(ctx.period().atDay(1)).label();
        Optional<EmployeeTds> active = tdsService.active(ctx.employee().id(), fy);
        if (active.isPresent()) {
            boolean suggestion = active.get().hasSuggestion();
            if ((!suggestion && finalTaxSettled.isEmpty()) || !deductsTds(ctx)) {
                return null;
            }
            // W-90: the row says why this month has no tax, or less than the monthly share. Ahead of the
            // suggestion: once the final tax is settled the officer's figure is no longer used here.
            if (settledTds(ctx).isPresent()) {
                return NOTE_FINAL_TAX_SETTLED;
            }
            // W-128.3: the officer's figure is in use and a newer automatic one waits on the TDS card (D-151).
            return suggestion ? suggestionNote(active.get()) : null;
        }
        if (!deductsTds(ctx)) {
            return null;
        }
        return "No TDS record for " + fy;
    }

    /** W-128.3: what the row says while a suggestion waits; the figure used stays the officer's. */
    static String suggestionNote(EmployeeTds active) {
        String amount = active.getSuggestedAnnualTax() == null
                ? "-"
                : active.getSuggestedAnnualTax()
                        .setScale(2, java.math.RoundingMode.HALF_UP)
                        .toPlainString();
        String on = active.getSuggestedAt() == null
                ? ""
                : " on "
                        + active.getSuggestedAt()
                                .atZone(java.time.ZoneId.of("Asia/Kolkata"))
                                .toLocalDate();
        return SUGGESTION_NOTE_START + amount + " suggested" + on
                + "; the officer's figure is used until it is applied";
    }

    /**
     * W-128.3: a row's note without the suggested annual tax, for a caller who may not see amounts. The
     * row joins the notes of all contributors, so the suggestion can sit anywhere in it.
     */
    public static String maskSuggestionNote(String note) {
        return note == null ? null : SUGGESTED_AMOUNT.matcher(note).replaceAll(SUGGESTION_NOTE_START);
    }

    /** W-125.4: the PAN on the employee's identification section, checked as the Form 138 file checks it. */
    private boolean panValid(PayRunEmployeeContext ctx) {
        return PanCheck.valid(identificationService
                .find(ctx.employee().id())
                .map(EmployeeIdentificationResponse::panNumber)
                .orElse(null));
    }

    /**
     * D-141: the company switch first, then the employee flag. The profile on the context is used when the
     * run carries it; otherwise it is read, and an employee with no saved profile counts as applicable.
     */
    private boolean deductsTds(PayRunEmployeeContext ctx) {
        if (!statutorySettingsService.tds(ctx.tenantId()).enabled()) {
            return false;
        }
        if (ctx.statutoryProfile() != null) {
            return ctx.statutoryProfile().tdsApplicable();
        }
        return employeeStatutoryProfileService.isTdsApplicable(ctx.employee().id());
    }
}
