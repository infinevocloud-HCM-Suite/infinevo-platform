package com.infinevo.payroll.salary;

import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.payrun.ComponentPaidRow;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.taxcalc.recalc.event.TaxablePayChangedEvent;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * W-124.2: an employee's variable pay for one financial year (April to March), month by month: what the
 * plan says, what will be paid, and what pay runs have paid. HR may change what one month pays without a
 * new version; CTC keeps the planned amount.
 *
 * <p>Each month reads the version in force on its last day, the version the pay run reads
 * ({@code PayRunComputationServiceImpl}). Paid amounts come from computed, approved and paid runs; a
 * line brought over from the old system matches by the component's code.
 */
@Service
@Transactional
public class BonusPayoutService {

    /** Where one payout month stands. */
    public enum Status {
        /** In a paid run. */
        PAID,
        /** In a computed or approved run that is not paid yet. */
        IN_RUN,
        /** A past month that no run paid. */
        NOT_PAID,
        /** This month or later, no run yet. */
        UPCOMING
    }

    /** One payout month of a financial year. */
    public record Month(
            String period,
            int month,
            UUID versionId,
            BigDecimal planned,
            BigDecimal toPay,
            boolean changed,
            BigDecimal paid,
            Status status,
            boolean editable) {}

    /** One variable component's months in a financial year. */
    public record Line(
            UUID componentId,
            String componentCode,
            String componentName,
            BigDecimal plannedAnnual,
            BigDecimal upToAmount,
            boolean includedInCtc,
            BigDecimal plannedTotal,
            BigDecimal toPayTotal,
            BigDecimal paidTotal,
            List<Month> months) {}

    /** An employee's variable pay for the financial year starting in April of {@code startYear}. */
    public record YearView(int startYear, String financialYear, List<Line> lines) {}

    private final CtcStructureRepository ctcStructureRepository;
    private final EmployeeEarningRepository employeeEarningRepository;
    private final EarningRepository earningRepository;
    private final EmployeePayRunLineRepository lineRepository;
    private final Clock clock;
    private final ApplicationEventPublisher publisher;

    /** The constructor Spring uses: the publisher asks for a tax recalculation when a month changes (W-128.2). */
    @Autowired
    public BonusPayoutService(
            CtcStructureRepository ctcStructureRepository,
            EmployeeEarningRepository employeeEarningRepository,
            EarningRepository earningRepository,
            EmployeePayRunLineRepository lineRepository,
            @Autowired(required = false) ApplicationEventPublisher publisher) {
        this(
                ctcStructureRepository,
                employeeEarningRepository,
                earningRepository,
                lineRepository,
                Clock.systemUTC(),
                publisher);
    }

    BonusPayoutService(
            CtcStructureRepository ctcStructureRepository,
            EmployeeEarningRepository employeeEarningRepository,
            EarningRepository earningRepository,
            EmployeePayRunLineRepository lineRepository,
            Clock clock) {
        this(ctcStructureRepository, employeeEarningRepository, earningRepository, lineRepository, clock, null);
    }

    /** With no publisher (a hand-built unit test) nothing is published. */
    BonusPayoutService(
            CtcStructureRepository ctcStructureRepository,
            EmployeeEarningRepository employeeEarningRepository,
            EarningRepository earningRepository,
            EmployeePayRunLineRepository lineRepository,
            Clock clock,
            ApplicationEventPublisher publisher) {
        this.ctcStructureRepository = Objects.requireNonNull(ctcStructureRepository);
        this.employeeEarningRepository = Objects.requireNonNull(employeeEarningRepository);
        this.earningRepository = Objects.requireNonNull(earningRepository);
        this.lineRepository = Objects.requireNonNull(lineRepository);
        this.clock = Objects.requireNonNull(clock);
        this.publisher = publisher;
    }

    /** The financial year a date falls in, by its starting year: 2027-01-15 is in 2026-27. */
    public static int financialYearOf(LocalDate date) {
        return date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
    }

    /** The year's variable pay; {@code startYear} null means the current financial year. */
    @Transactional(readOnly = true)
    public YearView year(UUID employeeId, Integer startYear) {
        UUID tenantId = TenantContext.require();
        YearMonth today = YearMonth.now(clock);
        int fy = startYear != null ? startYear : financialYearOf(today.atDay(1));
        YearMonth first = YearMonth.of(fy, 4);
        YearMonth last = YearMonth.of(fy + 1, 3);
        Map<UUID, Earning> catalogue = earningRepository.findAllByTenantIdAndDeletedFalse(tenantId).stream()
                .collect(Collectors.toMap(Earning::getId, Function.identity()));

        Map<UUID, List<EmployeeEarning>> linesByVersion = new HashMap<>();
        Map<UUID, List<Slot>> slotsByComponent = new LinkedHashMap<>();
        for (YearMonth period = first; !period.isAfter(last); period = period.plusMonths(1)) {
            Optional<CtcStructure> version = versionAt(tenantId, employeeId, period);
            if (version.isEmpty()) {
                continue;
            }
            List<EmployeeEarning> lines = linesByVersion.computeIfAbsent(
                    version.get().getId(),
                    id -> employeeEarningRepository.findAllByTenantIdAndCtcStructureId(tenantId, id));
            for (EmployeeEarning line : lines) {
                Earning def = catalogue.get(line.getComponentId());
                if (def == null || !def.isVariable() || !line.isEnabled()) {
                    continue;
                }
                for (PayoutMonth p : line.getPayouts()) {
                    if (p.month() == period.getMonthValue()) {
                        slotsByComponent
                                .computeIfAbsent(line.getComponentId(), k -> new ArrayList<>())
                                .add(new Slot(period, version.get(), line, p));
                    }
                }
            }
        }

        List<Line> result = new ArrayList<>();
        for (Map.Entry<UUID, List<Slot>> entry : slotsByComponent.entrySet()) {
            Earning def = catalogue.get(entry.getKey());
            Map<String, Map<PayRunStatus, BigDecimal>> runs = runsByPeriod(tenantId, employeeId, def, first, last);
            List<Month> months = new ArrayList<>();
            for (Slot slot : entry.getValue()) {
                months.add(month(slot, runs.getOrDefault(slot.period().toString(), Map.of()), today));
            }
            EmployeeEarning latest =
                    entry.getValue().get(entry.getValue().size() - 1).line();
            result.add(new Line(
                    def.getId(),
                    def.getCode(),
                    def.getName(),
                    latest.getAnnualAmount(),
                    latest.getUpToAmount(),
                    latest.getIncludedInCtc() != null ? latest.getIncludedInCtc() : def.isIncludedInCtc(),
                    sum(months, Month::planned),
                    sum(months, Month::toPay),
                    sum(months, Month::paid),
                    months));
        }
        return new YearView(fy, fy + "-" + String.format("%02d", (fy + 1) % 100), result);
    }

    /**
     * Sets what one payout month pays, for that month only; null goes back to the planned amount. Refused
     * for a month an approved or paid run holds, a past month, or a month the line does not pay in.
     */
    public YearView setPayAmount(UUID employeeId, UUID componentId, String periodText, BigDecimal amount) {
        UUID tenantId = TenantContext.require();
        YearMonth period = PayoutPlans.period(periodText, "period");
        if (amount != null && amount.signum() < 0) {
            throw new SalaryValidationException("amount", "The amount to pay cannot be negative");
        }
        if (period.isBefore(YearMonth.now(clock))) {
            throw new SalaryValidationException("period", "A past month cannot be changed");
        }
        CtcStructure version = versionAt(tenantId, employeeId, period)
                .orElseThrow(() -> new SalaryNotFoundException("No salary version in force in " + period));
        EmployeeEarning line =
                employeeEarningRepository.findAllByTenantIdAndCtcStructureId(tenantId, version.getId()).stream()
                        .filter(l -> componentId.equals(l.getComponentId()))
                        .findFirst()
                        .orElseThrow(() -> new SalaryNotFoundException("This salary has no such earning in " + period));
        Earning def = earningRepository
                .findByIdAndTenantIdAndDeletedFalse(componentId, tenantId)
                .orElseThrow(() -> new SalaryNotFoundException("Earning not found: " + componentId));
        if (!def.isVariable()) {
            throw new SalaryValidationException("componentId", "Only a variable earning's payout can be changed");
        }
        if (line.getPayouts().stream().noneMatch(p -> p.month() == period.getMonthValue())) {
            throw new SalaryValidationException("period", def.getName() + " is not paid in " + period);
        }
        Map<PayRunStatus, BigDecimal> runs =
                runsByPeriod(tenantId, employeeId, def, period, period).getOrDefault(period.toString(), Map.of());
        if (runs.containsKey(PayRunStatus.PAID) || runs.containsKey(PayRunStatus.APPROVED)) {
            throw new SalaryConflictException(
                    "The " + period + " pay run is already approved or paid; this month cannot be changed");
        }

        List<PayoutMonth> updated = new ArrayList<>();
        for (PayoutMonth p : line.getPayouts()) {
            if (p.month() != period.getMonthValue()) {
                updated.add(p);
            } else if (amount == null) {
                updated.add(new PayoutMonth(p.month(), p.amount()));
            } else {
                updated.add(new PayoutMonth(
                        p.month(), p.amount(), amount.setScale(4, RoundingMode.HALF_UP), period.toString()));
            }
        }
        line.setPayouts(updated);
        line.setUpdatedBy(currentActor());
        employeeEarningRepository.save(line);
        if (publisher != null) {
            publisher.publishEvent(new TaxablePayChangedEvent(
                    tenantId,
                    employeeId,
                    period.atDay(1),
                    "Bonus payout " + def.getName() + " " + period + " changed"));
        }
        return year(employeeId, financialYearOf(period.atDay(1)));
    }

    private record Slot(YearMonth period, CtcStructure version, EmployeeEarning line, PayoutMonth payout) {}

    private Month month(Slot slot, Map<PayRunStatus, BigDecimal> runs, YearMonth today) {
        BigDecimal paid = runs.get(PayRunStatus.PAID);
        BigDecimal inRun = runs.containsKey(PayRunStatus.APPROVED)
                ? runs.get(PayRunStatus.APPROVED)
                : runs.get(PayRunStatus.COMPUTED);
        Status status;
        if (paid != null) {
            status = Status.PAID;
        } else if (inRun != null) {
            status = Status.IN_RUN;
        } else if (slot.period().isBefore(today)) {
            status = Status.NOT_PAID;
        } else {
            status = Status.UPCOMING;
        }
        boolean editable = !slot.period().isBefore(today) && paid == null && !runs.containsKey(PayRunStatus.APPROVED);
        return new Month(
                slot.period().toString(),
                slot.period().getMonthValue(),
                slot.version().getId(),
                slot.payout().amount(),
                slot.payout().amountFor(slot.period()),
                slot.payout().changedFor(slot.period()),
                paid != null ? paid : (inRun != null ? inRun : BigDecimal.ZERO),
                status,
                editable);
    }

    private Map<String, Map<PayRunStatus, BigDecimal>> runsByPeriod(
            UUID tenantId, UUID employeeId, Earning def, YearMonth from, YearMonth to) {
        Map<String, Map<PayRunStatus, BigDecimal>> result = new HashMap<>();
        for (ComponentPaidRow row : lineRepository.sumComponentByPeriod(
                tenantId, employeeId, def.getId(), def.getCode(), from.toString(), to.toString())) {
            result.computeIfAbsent(row.period(), k -> new HashMap<>())
                    .merge(row.status(), row.amount(), BigDecimal::add);
        }
        return result;
    }

    private Optional<CtcStructure> versionAt(UUID tenantId, UUID employeeId, YearMonth period) {
        return ctcStructureRepository
                .findFirstByTenantIdAndEmployeeIdAndCancelledFalseAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        tenantId, employeeId, period.atEndOfMonth());
    }

    private static BigDecimal sum(List<Month> months, Function<Month, BigDecimal> field) {
        return months.stream().map(field).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !auth.isAuthenticated()
                || auth.getName() == null
                || auth.getName().isBlank()) {
            return CtcStructure.ACTOR_SYSTEM;
        }
        String name = auth.getName();
        return name.length() > 100 ? name.substring(0, 100) : name;
    }
}
