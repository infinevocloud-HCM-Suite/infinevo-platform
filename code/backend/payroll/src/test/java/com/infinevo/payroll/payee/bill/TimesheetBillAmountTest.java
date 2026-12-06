package com.infinevo.payroll.payee.bill;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.9 §8 — the bill's sums: hours or days times the rate, one rounding, lines adding up to the total. */
class TimesheetBillAmountTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static Map<String, BigDecimal> weights(Object... nameAndHours) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < nameAndHours.length; i += 2) {
            m.put((String) nameAndHours[i], d((String) nameAndHours[i + 1]));
        }
        return m;
    }

    @Test
    @DisplayName("hourly: 16 approved hours at ₹2,000 an hour is ₹32,000.00")
    void hourly() {
        assertThat(TimesheetBillAmount.amount(d("16.00"), d("2000.0000"))).isEqualByComparingTo("32000.00");
        assertThat(TimesheetBillAmount.amount(d("7.50"), d("1234.5678"))).isEqualTo(d("9259.26")); // 9259.2585 half up
    }

    @Test
    @DisplayName("daily: 3 days worked at ₹5,000 a day is ₹15,000.00")
    void daily() {
        assertThat(TimesheetBillAmount.amount(d("3.00"), d("5000"))).isEqualTo(d("15000.00"));
    }

    @Test
    @DisplayName("one rounding on the total: 0.50 x 0.2499 = 0.12495 is 0.12, not 0.1250 then 0.13")
    void roundsOnce() {
        assertThat(TimesheetBillAmount.amount(d("0.50"), d("0.2499"))).isEqualTo(d("0.12"));
    }

    @Test
    @DisplayName("hourly lines: each project's hours and amount; they add up to the bill")
    void hourlyLines() {
        List<TimesheetBillAmount.Share> s = TimesheetBillAmount.allocate(
                weights("Atlas", "10.00", "Beacon", "6.00"), d("16.00"), d("32000.00"), "x");
        assertThat(s).extracting(TimesheetBillAmount.Share::description).containsExactly("Atlas", "Beacon");
        assertThat(s.get(0).quantity()).isEqualByComparingTo("10");
        assertThat(s.get(0).amount()).isEqualByComparingTo("20000");
        assertThat(s.get(1).quantity()).isEqualByComparingTo("6");
        assertThat(s.get(1).amount()).isEqualByComparingTo("12000");
    }

    @Test
    @DisplayName("a paisa that does not divide goes to the heaviest line; the lines still add up exactly")
    void remainderToHeaviest() {
        List<TimesheetBillAmount.Share> s = TimesheetBillAmount.allocate(
                weights("A", "1.00", "B", "1.00", "C", "1.00"), d("3.00"), d("100.00"), "x");
        assertThat(s).extracting(TimesheetBillAmount.Share::amount).containsExactly(d("33.34"), d("33.33"), d("33.33"));
        BigDecimal sum = s.stream().map(TimesheetBillAmount.Share::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sum).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("daily lines: days shared by hours per project (16 h and 8 h over 3 days)")
    void dailyLines() {
        List<TimesheetBillAmount.Share> s = TimesheetBillAmount.allocate(
                weights("Atlas", "16.00", "Beacon", "8.00"), d("3.00"), d("15000.00"), "x");
        assertThat(s.get(0).quantity()).isEqualByComparingTo("2");
        assertThat(s.get(0).amount()).isEqualByComparingTo("10000");
        assertThat(s.get(1).quantity()).isEqualByComparingTo("1");
        assertThat(s.get(1).amount()).isEqualByComparingTo("5000");
    }

    @Test
    @DisplayName("no project with hours: one line under the fallback name carries everything")
    void fallback() {
        List<TimesheetBillAmount.Share> s = TimesheetBillAmount.allocate(
                weights("Atlas", "0"), d("8.00"), d("1000.00"), "Approved timesheet hours");
        assertThat(s).singleElement().satisfies(x -> {
            assertThat(x.description()).isEqualTo("Approved timesheet hours");
            assertThat(x.quantity()).isEqualByComparingTo("8");
            assertThat(x.amount()).isEqualByComparingTo("1000");
        });
    }
}
