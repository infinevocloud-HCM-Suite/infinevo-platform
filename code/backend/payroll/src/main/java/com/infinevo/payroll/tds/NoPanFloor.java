package com.infinevo.payroll.tds;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The tax to deduct for the year on salary when the employee has no valid PAN (W-125.4 §2, founder
 * 2026-12-05): the higher of the annual tax and 20% of the annual taxable income (s.397(2) of the 2025 Act,
 * old s.206AA). With an annual tax of zero nothing is deducted, as with a PAN.
 *
 * <p>Only the amount spread is raised; the stored {@code employee_tds.annual_tax} stays the real tax on
 * the income. The rule sits here alone, so a confirmed change in the law is a one-line edit.
 */
public final class NoPanFloor {

    /** The no-PAN rate for salary. */
    public static final BigDecimal RATE = new BigDecimal("0.20");

    private static final int SCALE = 4;

    private NoPanFloor() {}

    /**
     * The tax to deduct for the year: {@code annualTax} itself when the floor does not raise it, else the
     * floor at scale 4 like the TDS record.
     *
     * @param annualTax the tax on the income at slab rates
     * @param taxableIncome the annual taxable income; {@code null} is taken as zero
     * @param panValid whether the employee has a valid PAN ({@link PanCheck#valid(String)})
     */
    public static BigDecimal target(BigDecimal annualTax, BigDecimal taxableIncome, boolean panValid) {
        Objects.requireNonNull(annualTax, "annualTax must not be null");
        if (panValid || annualTax.signum() <= 0 || taxableIncome == null) {
            return annualTax;
        }
        BigDecimal floor = taxableIncome.multiply(RATE).setScale(SCALE, RoundingMode.HALF_UP);
        return floor.compareTo(annualTax) > 0 ? floor : annualTax;
    }

    /** Whether the floor raises the tax to deduct above {@code annualTax}. */
    public static boolean raises(BigDecimal annualTax, BigDecimal taxableIncome, boolean panValid) {
        return target(annualTax, taxableIncome, panValid).compareTo(annualTax) > 0;
    }
}
