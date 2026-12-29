package com.infinevo.payroll.taxcalc.engine;

import com.infinevo.payroll.salary.PayoutPlans;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.payroll.taxcalc.model.MonthProjection;
import com.infinevo.payroll.taxcalc.model.MonthSource;
import com.infinevo.payroll.taxcalc.model.SalaryProjectionResult;
import com.infinevo.payroll.taxdeclaration.FinancialYear;
import com.infinevo.shared.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Pure engine for projecting taxable salary across an Indian financial year (W-33.1 spec § 3, § 4).
 *
 * <p>For each month from {@code max(fy.start(), dateOfJoining)} to March, evaluates the active
 * salary structure version in force on the first day of that month and sums the monthly amounts
 * of enabled taxable earnings.
 *
 * <p>W-128.1: a month whose pay run has already been computed counts what the run paid instead. A
 * variable line with payout months counts the amount it pays in the month, not its planned annual ÷ 12,
 * and one-time pay due in the month is added.
 */
public final class SalaryProjection {

    private SalaryProjection() {}

    /** Taxable pay a month carries on top of the salary structure, named for the working. */
    public record Extra(String label, Money amount) {

        public Extra {
            Objects.requireNonNull(label, "label must not be null");
            Objects.requireNonNull(amount, "amount must not be null");
        }
    }

    /**
     * Projects annual taxable salary from dated CTC structure versions alone: no month already paid and
     * no one-time pay.
     *
     * @param fy the financial year
     * @param dateOfJoining employee's date of joining, nullable
     * @param versionInForceResolver function resolving the salary structure in force as of a given date
     * @param isComponentTaxable predicate checking whether an earning component is statutory taxable
     * @return {@link SalaryProjectionResult} with annual taxable sum, monthly breakdowns, and assumptions
     */
    public static SalaryProjectionResult annual(
            FinancialYear fy,
            LocalDate dateOfJoining,
            Function<LocalDate, SalaryVersionResponse> versionInForceResolver,
            Predicate<UUID> isComponentTaxable) {
        return annual(
                fy,
                dateOfJoining,
                versionInForceResolver,
                isComponentTaxable,
                month -> Optional.empty(),
                month -> List.of());
    }

    /**
     * Projects annual taxable salary from what has been paid, then the salary structure, payouts and
     * one-time pay of the months still to come (W-128.1).
     *
     * @param paidTaxable the taxable earnings a month's runs paid; empty when the month has no salary run.
     *     When present it is the month's whole figure: neither the structure nor any extra is added
     * @param extras taxable pay of a month on top of the structure; never null
     */
    public static SalaryProjectionResult annual(
            FinancialYear fy,
            LocalDate dateOfJoining,
            Function<LocalDate, SalaryVersionResponse> versionInForceResolver,
            Predicate<UUID> isComponentTaxable,
            Function<YearMonth, Optional<Money>> paidTaxable,
            Function<YearMonth, List<Extra>> extras) {

        Objects.requireNonNull(fy, "fy must not be null");
        Objects.requireNonNull(versionInForceResolver, "versionInForceResolver must not be null");
        Objects.requireNonNull(isComponentTaxable, "isComponentTaxable must not be null");
        Objects.requireNonNull(paidTaxable, "paidTaxable must not be null");
        Objects.requireNonNull(extras, "extras must not be null");

        List<MonthProjection> monthList = new ArrayList<>();
        List<String> assumptions = new ArrayList<>();
        Money annualSum = Money.ZERO;

        LocalDate startDate = fy.start();
        if (dateOfJoining != null && dateOfJoining.isAfter(fy.start())) {
            startDate = dateOfJoining;
        }

        if (dateOfJoining != null && dateOfJoining.isAfter(fy.end())) {
            assumptions.add(
                    "Employee date of joining (" + dateOfJoining + ") is after financial year end (" + fy.end() + ")");
            return new SalaryProjectionResult(Money.ZERO, List.of(), assumptions);
        }

        YearMonth currentYm = YearMonth.from(startDate);
        YearMonth endYm = YearMonth.from(fy.end());

        while (!currentYm.isAfter(endYm)) {
            LocalDate lookupDate = currentYm.atDay(1);
            if (dateOfJoining != null
                    && YearMonth.from(dateOfJoining).equals(currentYm)
                    && dateOfJoining.isAfter(lookupDate)) {
                // For a mid-month joiner, query version in force as of dateOfJoining so joining month is counted
                lookupDate = dateOfJoining;
            }
            SalaryVersionResponse version = versionInForceResolver.apply(lookupDate);
            if ((version == null || version.cancelled()) && !lookupDate.equals(currentYm.atEndOfMonth())) {
                // Fallback to month end if no version effective on lookup date
                SalaryVersionResponse endOfMonthVersion = versionInForceResolver.apply(currentYm.atEndOfMonth());
                if (endOfMonthVersion != null && !endOfMonthVersion.cancelled()) {
                    version = endOfMonthVersion;
                }
            }

            SalaryVersionResponse inForce = version == null || version.cancelled() ? null : version;
            UUID versionId = inForce == null ? null : inForce.id();

            Optional<Money> paid = paidTaxable.apply(currentYm);
            if (paid.isPresent()) {
                // The version still travels with the month: HRA, PF and professional tax read it.
                monthList.add(
                        new MonthProjection(currentYm, paid.get(), versionId, "Paid run", inForce, MonthSource.PAID));
                assumptions.add(currentYm + ": Paid run " + plain(paid.get()));
                annualSum = annualSum.add(paid.get());
                currentYm = currentYm.plusMonths(1);
                continue;
            }

            Money monthlyTaxableSalary = Money.ZERO;
            List<String> additions = new ArrayList<>();
            if (inForce == null) {
                assumptions.add("No salary structure in force for " + currentYm);
            } else if (inForce.earnings() != null) {
                for (SalaryComponentItemResponse item : inForce.earnings()) {
                    if (!item.enabled() || !isComponentTaxable.test(item.componentId())) {
                        continue;
                    }
                    BigDecimal amount = item.monthlyAmount();
                    if (!item.payouts().isEmpty()) {
                        // Paid in its own months only, HR's amount for this month first (as the pay run does).
                        amount = PayoutPlans.amountIn(item.payouts(), currentYm).orElse(null);
                        if (amount != null) {
                            additions.add(item.componentName() + " payout " + plain(Money.of(amount)));
                        }
                    }
                    if (amount != null) {
                        monthlyTaxableSalary = monthlyTaxableSalary.add(Money.of(amount));
                    }
                }
            }
            for (Extra extra : extras.apply(currentYm)) {
                monthlyTaxableSalary = monthlyTaxableSalary.add(extra.amount());
                additions.add(extra.label());
            }

            String notes =
                    inForce == null ? "No version in force" : "Version effective from " + inForce.effectiveFrom();
            if (!additions.isEmpty()) {
                notes = (inForce == null ? notes : "Structure") + " + " + String.join(" + ", additions);
                // The stored working keeps the assumptions, not the months, so the figure is explained there too.
                assumptions.add(currentYm + ": " + notes);
            }
            monthList.add(new MonthProjection(currentYm, monthlyTaxableSalary, versionId, notes, inForce));
            annualSum = annualSum.add(monthlyTaxableSalary);

            currentYm = currentYm.plusMonths(1);
        }

        assumptions.add("Salary projected to March with no exit date assumed");
        assumptions.add("Employer NPS (80CCD(2)) not applied (deferred to W-26.x)");

        return new SalaryProjectionResult(annualSum, List.copyOf(monthList), List.copyOf(assumptions));
    }

    private static String plain(Money amount) {
        return amount.toAmount().toPlainString();
    }
}
