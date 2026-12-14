package com.infinevo.payroll.dashboard;

/** The payroll dashboard for the bound tenant, read-only (W-37 §4). */
public interface PayrollDashboardService {

    /** Lowest and highest {@code fy} the dashboard accepts (W-37 §4); outside is {@code 400}. */
    int MIN_YEAR = 2000;

    int MAX_YEAR = 2100;

    /**
     * The whole dashboard.
     *
     * @param fy the year the financial year starts ({@code 2026} = April 2026 to March 2027); null for
     *     the year containing today
     * @throws IllegalArgumentException when {@code fy} is outside {@link #MIN_YEAR}..{@link #MAX_YEAR}
     */
    PayrollDashboardResponse summary(Integer fy);

    /**
     * Returns a copy of {@code response} with all monetary figures cleared ({@code null}) for
     * callers without {@code payroll.run.view_amounts} (W-126.3).
     */
    static PayrollDashboardResponse mask(PayrollDashboardResponse response) {
        if (response == null) {
            return null;
        }
        return new PayrollDashboardResponse(
                response.financialYear(),
                response.employees(),
                maskRunCard(response.currentRun()),
                response.recentRuns() == null
                        ? null
                        : response.recentRuns().stream()
                                .map(PayrollDashboardService::maskRunCard)
                                .toList(),
                response.months() == null
                        ? null
                        : response.months().stream()
                                .map(PayrollDashboardService::maskMonthRow)
                                .toList(),
                null,
                null);
    }

    private static PayrollDashboardResponse.RunCard maskRunCard(PayrollDashboardResponse.RunCard card) {
        if (card == null) {
            return null;
        }
        return new PayrollDashboardResponse.RunCard(
                card.payrunId(),
                card.period(),
                card.status(),
                card.payDate(),
                card.paidOn(),
                card.included(),
                card.skipped(),
                card.progressDone(),
                card.progressTotal(),
                null,
                null,
                null);
    }

    private static PayrollDashboardResponse.MonthRow maskMonthRow(PayrollDashboardResponse.MonthRow row) {
        if (row == null) {
            return null;
        }
        return new PayrollDashboardResponse.MonthRow(
                row.payrunId(), row.period(), row.status(), row.runType(), null, null, null, null);
    }
}
