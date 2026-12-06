package com.infinevo.payroll.tds;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.4 §7: the higher of the annual tax and 20% of taxable income, only with no valid PAN and tax above 0. */
class NoPanFloorTest {

    private static final BigDecimal INCOME = new BigDecimal("600000.00");

    @Test
    @DisplayName("annual tax 30,000 on 6,00,000 with no PAN ⇒ 1,20,000 at scale 4")
    void noPanRaisesToTwentyPercent() {
        BigDecimal target = NoPanFloor.target(new BigDecimal("30000.00"), INCOME, false);

        assertThat(target).isEqualTo(new BigDecimal("120000.0000"));
        assertThat(NoPanFloor.raises(new BigDecimal("30000.00"), INCOME, false)).isTrue();
    }

    @Test
    @DisplayName("no PAN but the average rate is already above 20% ⇒ the annual tax, unchanged")
    void aboveTwentyPercentUnchanged() {
        BigDecimal annualTax = new BigDecimal("150000.0000");

        assertThat(NoPanFloor.target(annualTax, INCOME, false)).isSameAs(annualTax);
        assertThat(NoPanFloor.raises(annualTax, INCOME, false)).isFalse();
    }

    @Test
    @DisplayName("exactly 20% ⇒ not raised")
    void exactlyTwentyPercent() {
        assertThat(NoPanFloor.raises(new BigDecimal("120000.0000"), INCOME, false))
                .isFalse();
    }

    @Test
    @DisplayName("annual tax 0 with no PAN ⇒ 0: nothing is deducted, as with a PAN")
    void zeroTaxStaysZero() {
        assertThat(NoPanFloor.target(BigDecimal.ZERO, INCOME, false)).isEqualByComparingTo("0");
        assertThat(NoPanFloor.raises(BigDecimal.ZERO, INCOME, false)).isFalse();
    }

    @Test
    @DisplayName("valid PAN ⇒ the annual tax, unchanged")
    void validPanUnchanged() {
        BigDecimal annualTax = new BigDecimal("30000.0000");

        assertThat(NoPanFloor.target(annualTax, INCOME, true)).isSameAs(annualTax);
        assertThat(NoPanFloor.raises(annualTax, INCOME, true)).isFalse();
    }

    @Test
    @DisplayName("the rate is the BigDecimal 0.20")
    void rate() {
        assertThat(NoPanFloor.RATE).isEqualTo(new BigDecimal("0.20"));
    }
}
