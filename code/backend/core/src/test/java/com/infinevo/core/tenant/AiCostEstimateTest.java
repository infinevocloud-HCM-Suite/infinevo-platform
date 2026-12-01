package com.infinevo.core.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.ai.AiPriceProperties;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-114.24 spec, "Estimated cost": the formula in {@link BigDecimal}, cached tokens priced apart. */
class AiCostEstimateTest {

    private static final AiPriceProperties PRICES =
            new AiPriceProperties(new BigDecimal("0.44"), new BigDecimal("1.76"), new BigDecimal("0.11"), "USD");

    @Test
    @DisplayName("1,24,500 in and 18,200 out at the default prices: 0.05478 + 0.032032 = 0.09")
    void defaults() {
        assertThat(AiCostEstimate.of(124_500, 18_200, 0, AiPriceProperties.DEFAULTS))
                .isEqualByComparingTo("0.09");
    }

    @Test
    @DisplayName("cached tokens are taken out of the input and priced at the cached price")
    void cachedApart() {
        // (2,000,000 - 1,000,000) x 0.44 + 1,000,000 x 0.11 + 1,000,000 x 1.76 = 0.44 + 0.11 + 1.76
        assertThat(AiCostEstimate.of(2_000_000, 1_000_000, 1_000_000, PRICES)).isEqualByComparingTo("2.31");
    }

    @Test
    @DisplayName("zero tokens give 0.00, with two places")
    void zero() {
        assertThat(AiCostEstimate.of(0, 0, 0, PRICES).toPlainString()).isEqualTo("0.00");
    }

    @Test
    @DisplayName("rounded half-up at the end only: 5,000 out x 1.76 / 1M = 0.0088 -> 0.01")
    void halfUpAtTheEnd() {
        assertThat(AiCostEstimate.of(0, 5_000, 0, PRICES).toPlainString()).isEqualTo("0.01");
        // 2,840 out = 0.0049984 -> 0.00; summed with 2,840 in (0.0012496) = 0.006248 -> 0.01
        assertThat(AiCostEstimate.of(2_840, 2_840, 0, PRICES).toPlainString()).isEqualTo("0.01");
    }

    @Test
    @DisplayName("a cached count above the input is held at the input, so no part goes negative")
    void cachedNeverAboveInput() {
        assertThat(AiCostEstimate.of(1_000_000, 0, 5_000_000, PRICES)).isEqualByComparingTo("0.11");
    }
}
