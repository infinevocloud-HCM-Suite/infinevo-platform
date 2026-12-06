package com.infinevo.payroll.tdsrate;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * The values in force for one kind on one day, for the payee bills of W-125.6 and W-125.7 (W-125.5 §2 item 5): the
 * company's values when it saved a row, otherwise the suggestion, with the suggestion always beside them.
 *
 * <p>A company row holds all four values, so {@code source} is the source of each of them. A threshold the
 * {@code thresholdRule} does not use is {@code null}. Rates are percent (scale 2); thresholds are rupees.
 *
 * @param ruleEffectiveFrom the {@code effective_from} of the reference rule the suggestion and threshold rule come from
 */
public record TdsPayeeRateEffective(
        String kindCode,
        String name,
        TdsThresholdRule thresholdRule,
        BigDecimal ratePercent,
        BigDecimal singleBillThreshold,
        BigDecimal annualThreshold,
        BigDecimal noPanRatePercent,
        BigDecimal suggestedRatePercent,
        BigDecimal suggestedSingleBillThreshold,
        BigDecimal suggestedAnnualThreshold,
        BigDecimal suggestedNoPanRatePercent,
        TdsRateSource source,
        LocalDate ruleEffectiveFrom) {

    /** The four values in force. */
    public TdsPayeeRateValues values() {
        return new TdsPayeeRateValues(ratePercent, singleBillThreshold, annualThreshold, noPanRatePercent);
    }

    /** The four suggested values. */
    public TdsPayeeRateValues suggestion() {
        return new TdsPayeeRateValues(
                suggestedRatePercent,
                suggestedSingleBillThreshold,
                suggestedAnnualThreshold,
                suggestedNoPanRatePercent);
    }
}
