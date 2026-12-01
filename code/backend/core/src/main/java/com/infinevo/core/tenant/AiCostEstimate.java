package com.infinevo.core.tenant;

import com.infinevo.core.ai.AiPriceProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The estimated cost of a month's AI tokens (W-114.24, spec "Estimated cost"). Worked out when read, never stored, so
 * a price correction needs no data fix. All {@link BigDecimal}; rounded half-up to two places at the end only.
 *
 * <p>{@code cost = (input - cached) x input price + cached x cached price + output x output price}, each per million.
 * Cached tokens are part of the input count, so they are taken out before the input price applies.
 */
final class AiCostEstimate {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000L);

    private AiCostEstimate() {}

    static BigDecimal of(long input, long output, long cached, AiPriceProperties prices) {
        Objects.requireNonNull(prices, "prices must not be null");
        long in = Math.max(0, input);
        long cachedIn = Math.min(Math.max(0, cached), in);
        long out = Math.max(0, output);
        BigDecimal total = BigDecimal.valueOf(in - cachedIn)
                .multiply(prices.inputPerMillion())
                .add(BigDecimal.valueOf(cachedIn).multiply(prices.cachedInputPerMillion()))
                .add(BigDecimal.valueOf(out).multiply(prices.outputPerMillion()));
        return total.divide(MILLION, 2, RoundingMode.HALF_UP);
    }
}
