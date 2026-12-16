package com.infinevo.payroll.salary;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Determines which monthly regular pay run will pick up a salary version/revision for a given
 * {@code effectiveFrom} date, and whether an earlier unapproved month is still open (W-114.32).
 */
@Service
public class SalaryPayRunImpact {

    private static final Set<PayRunStatus> CLOSED_STATUSES = EnumSet.of(PayRunStatus.APPROVED, PayRunStatus.PAID);
    private static final DateTimeFormatter MONTH_YEAR_WORDS = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private final PayRunRepository payRunRepository;
    private final Clock clock;

    @Autowired
    public SalaryPayRunImpact(PayRunRepository payRunRepository) {
        this(payRunRepository, Clock.systemDefaultZone());
    }

    SalaryPayRunImpact(PayRunRepository payRunRepository, Clock clock) {
        this.payRunRepository = payRunRepository;
        this.clock = clock;
    }

    public PayRunImpact assess(UUID tenantId, LocalDate effectiveFrom) {
        if (tenantId == null || effectiveFrom == null) {
            return null;
        }
        YearMonth firstMonth = YearMonth.from(effectiveFrom);
        String firstPeriod = firstMonth.toString();
        PeriodState state = resolvePeriodState(tenantId, firstPeriod);
        YearMonth earlierOpen = resolveEarlierOpenPeriod(tenantId, firstMonth, YearMonth.now(clock));
        String message = buildMessage(firstMonth, state, earlierOpen);
        return new PayRunImpact(firstPeriod, state, earlierOpen != null ? earlierOpen.toString() : null, message);
    }

    private PeriodState resolvePeriodState(UUID tenantId, String period) {
        Optional<PayRun> run = payRunRepository.findFirstByTenantIdAndPeriodAndRunTypeAndStatusNot(
                tenantId, period, PayRunType.REGULAR, PayRunStatus.CANCELLED);
        if (run.isEmpty()) {
            return PeriodState.NO_RUN;
        }
        PayRunStatus status = run.get().getStatus();
        if (CLOSED_STATUSES.contains(status)) {
            return PeriodState.CLOSED;
        }
        if (status == PayRunStatus.COMPUTED || status == PayRunStatus.COMPUTING) {
            return PeriodState.COMPUTED_RUN;
        }
        return PeriodState.OPEN_RUN;
    }

    private YearMonth resolveEarlierOpenPeriod(UUID tenantId, YearMonth firstMonth, YearMonth currentMonth) {
        Optional<PayRun> lastClosed = payRunRepository.findFirstByTenantIdAndRunTypeAndStatusInOrderByPeriodDesc(
                tenantId, PayRunType.REGULAR, CLOSED_STATUSES);
        YearMonth candidate;
        if (lastClosed.isPresent()) {
            candidate = lastClosed.get().getPeriod().plusMonths(1);
        } else {
            Optional<PayRun> earliest = payRunRepository.findFirstByTenantIdAndRunTypeAndStatusNotOrderByPeriodAsc(
                    tenantId, PayRunType.REGULAR, PayRunStatus.CANCELLED);
            if (earliest.isEmpty()) {
                return null;
            }
            candidate = earliest.get().getPeriod();
        }
        if (candidate.isBefore(firstMonth) && !candidate.isAfter(currentMonth)) {
            return candidate;
        }
        return null;
    }

    private static String buildMessage(YearMonth firstMonth, PeriodState state, YearMonth earlierOpen) {
        String monthWords = firstMonth.format(MONTH_YEAR_WORDS);
        String primary =
                switch (state) {
                    case NO_RUN, OPEN_RUN -> "The " + monthWords + " pay run will use this salary.";
                    case COMPUTED_RUN ->
                        "The " + monthWords + " pay run is already computed. Recompute it to use this salary.";
                    case CLOSED ->
                        monthWords
                                + " is already approved. That run will not change; the next run will use this salary.";
                };
        if (earlierOpen == null) {
            return primary;
        }
        return primary + " " + earlierOpen.format(MONTH_YEAR_WORDS)
                + " is not approved yet and will keep the old salary.";
    }

    public enum PeriodState {
        NO_RUN,
        OPEN_RUN,
        COMPUTED_RUN,
        CLOSED
    }

    public record PayRunImpact(
            @JsonProperty("first_period") String firstPeriod,
            @JsonProperty("first_period_state") PeriodState firstPeriodState,
            @JsonProperty("earlier_open_period") String earlierOpenPeriod,
            @JsonProperty("message") String message) {}
}
