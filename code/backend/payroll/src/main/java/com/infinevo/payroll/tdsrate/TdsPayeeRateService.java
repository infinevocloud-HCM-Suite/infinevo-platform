package com.infinevo.payroll.tdsrate;

import java.time.LocalDate;
import java.util.List;

/**
 * The company's TDS rates for consultant, contractor and director payments (W-125.5 §4). Every call reads the bound
 * tenant ({@code TenantContext}).
 */
public interface TdsPayeeRateService {

    /** Every kind with a rule in force today, in the reference order: suggestion, company values, warnings. */
    List<TdsPayeeRateResponse> list();

    /**
     * Saves the company's values for {@code kind} and writes a {@code SET} history row.
     *
     * @throws TdsRateValidationException for a value out of range, a threshold the kind's rule does not take, or no
     *     reason when a rate is below the suggestion or a threshold above it
     * @throws TdsRateNotFoundException for an unknown kind or one with no rule in force today
     */
    TdsPayeeRateResponse save(String kind, TdsPayeeRateRequest request);

    /**
     * The checks of {@link #save} without saving (the AI helper's proposal, W-125.5 "AI helper").
     *
     * @return one sentence per value below (rates) or above (thresholds) the suggestion; empty when none
     */
    List<String> check(String kind, TdsPayeeRateRequest request);

    /**
     * Removes the company's row for {@code kind}, so the suggestion applies again, and writes a {@code RESET} row.
     *
     * @param reason optional, kept in the history
     * @throws TdsRateNotFoundException for an unknown kind or a kind with no company row
     */
    void reset(String kind, String reason);

    default void reset(String kind) {
        reset(kind, null);
    }

    /** The kind's saves and resets, newest first. */
    List<TdsPayeeRateHistoryResponse> history(String kind);

    /**
     * The values in force for {@code kindCode} on {@code onDate}: the company's row if any, otherwise the suggestion
     * of the reference rule in force that day (W-125.6, W-125.7).
     *
     * @throws TdsRateNotFoundException for an unknown kind or one with no rule in force on {@code onDate}
     */
    TdsPayeeRateEffective effective(String kindCode, LocalDate onDate);
}
