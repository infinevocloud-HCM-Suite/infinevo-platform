package com.infinevo.payroll.payee.bill;

import com.infinevo.core.timesheet.ApprovedHours;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeFeeBasis;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeTdsProfile;
import com.infinevo.payroll.payee.PayeeType;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link TimesheetBillService} (W-125.9). The sums are {@link TimesheetBillAmount}'s; the
 * bill, its TDS and GST are W-125.7's ({@link PayeeBillService#create}).
 */
@Service
public class TimesheetBillServiceImpl implements TimesheetBillService {

    static final String NOT_AVAILABLE = "Timesheets are not available";
    static final String NO_PERSON = "This payee has no linked person";
    static final String NO_RATE = "Set an hourly or daily rate on the payee first";
    static final String NOTHING_NEW = "Nothing new to bill";
    static final String UNNAMED_PROJECT = "Unnamed project";

    static final String PAYEE = "payee_id";
    static final String FROM = "from";
    static final String TO = "to";

    /** A period of at most a year: a bill covers a month or a few. */
    static final long MAX_DAYS = 366;

    private static final int MAX_LINE_TEXT = PayeeBillServiceImpl.MAX_TEXT;
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final PayeeService payees;
    private final PayeeBillService bills;
    private final Clock clock;

    /**
     * W-125.8: the approved hours in HRMS, through core's port. Setter-injected and optional, as
     * {@code SettlementServiceImpl.setExitFacts}; {@code null} (no HRMS in the build) answers 409 "Timesheets are not
     * available".
     */
    private ApprovedTimesheetHours hours;

    @Autowired
    public TimesheetBillServiceImpl(PayeeService payees, PayeeBillService bills) {
        this(payees, bills, Clock.system(INDIA));
    }

    TimesheetBillServiceImpl(PayeeService payees, PayeeBillService bills, Clock clock) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.bills = Objects.requireNonNull(bills, "bills must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Autowired(required = false)
    void setApprovedTimesheetHours(ApprovedTimesheetHours hours) {
        this.hours = hours;
    }

    @Override
    @Transactional(readOnly = true)
    public TimesheetHoursPreview preview(UUID payeeId, LocalDate from, LocalDate to) {
        return plan(payeeId, from, to).preview();
    }

    @Override
    @Transactional(readOnly = true)
    public PayeeBillPreview previewBill(TimesheetBillRequest request) {
        Plan plan = plan(request == null ? null : request.payeeId(), from(request), to(request));
        plan.requireBillable();
        return bills.preview(billRequest(plan, request));
    }

    @Override
    @Transactional
    public PayeeBillResponse create(TimesheetBillRequest request) {
        UUID payeeId = request == null ? null : request.payeeId();
        available();
        payeeRequired(payeeId);
        period(from(request), to(request));
        // The payee row lock before the overlap check (spec §4): a second click waits here, then sees the first bill.
        bills.lockPayee(payeeId);
        Plan plan = plan(payeeId, from(request), to(request));
        plan.requireBillable();
        return bills.create(billRequest(plan, request));
    }

    // ── the plan: hours, what is already billed, what the bill takes

    private static LocalDate from(TimesheetBillRequest r) {
        return r == null ? null : r.from();
    }

    private static LocalDate to(TimesheetBillRequest r) {
        return r == null ? null : r.to();
    }

    private void available() {
        if (hours == null) {
            throw new PayeeConflictException(NOT_AVAILABLE);
        }
    }

    private static void payeeRequired(UUID payeeId) {
        if (payeeId == null) {
            throw new PayeeValidationException(Map.of(PAYEE, "The payee is required"));
        }
    }

    /** The period asked, or the last calendar month when neither end is given. */
    private LocalDate[] period(LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            LocalDate lastMonth = LocalDate.now(clock).minusMonths(1);
            return new LocalDate[] {lastMonth.withDayOfMonth(1), lastMonth.with(TemporalAdjusters.lastDayOfMonth())};
        }
        if (from == null || to == null) {
            throw new PayeeValidationException(
                    Map.of(from == null ? FROM : TO, "Give both the start and the end of the period"));
        }
        if (to.isBefore(from)) {
            throw new PayeeValidationException(Map.of(TO, "The period must end on or after it starts"));
        }
        if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            throw new PayeeValidationException(Map.of(TO, "A timesheet bill covers at most a year"));
        }
        return new LocalDate[] {from, to};
    }

    Plan plan(UUID payeeId, LocalDate askedFrom, LocalDate askedTo) {
        UUID tenantId = TenantContext.require();
        available();
        payeeRequired(payeeId);
        LocalDate[] period = period(askedFrom, askedTo);
        LocalDate from = period[0];
        LocalDate to = period[1];

        PayeeTdsProfile profile = payees.tdsProfile(payeeId);
        if (profile.payeeType() != PayeeType.LINKED || profile.employeeId() == null) {
            throw new PayeeValidationException(Map.of(PAYEE, NO_PERSON));
        }
        PayeeFeeBasis basis = profile.feeBasis();
        BigDecimal rate = profile.feeRate();
        if ((basis != PayeeFeeBasis.HOURLY && basis != PayeeFeeBasis.DAILY) || rate == null || rate.signum() <= 0) {
            throw new PayeeValidationException(Map.of(PAYEE, NO_RATE));
        }
        boolean hourly = basis == PayeeFeeBasis.HOURLY;
        PayeeBillUnit unit = hourly ? PayeeBillUnit.HOUR : PayeeBillUnit.DAY;

        ApprovedHours approved = hours.approvedHours(tenantId, profile.employeeId(), from, to);
        if (approved == null) {
            approved = ApprovedHours.empty();
        }
        BigDecimal days = BigDecimal.valueOf(approved.daysWorked()).setScale(2);

        // Projects by name: a bill line's description is the project name, so a top-up matches on it.
        Map<String, BigDecimal> byName = new LinkedHashMap<>();
        List<TimesheetHoursPreview.ProjectRow> projectRows = new ArrayList<>();
        for (ApprovedHours.ProjectHours p : approved.byProject()) {
            BigDecimal h = p.hours() == null ? ZERO : p.hours().setScale(2, RoundingMode.HALF_UP);
            projectRows.add(new TimesheetHoursPreview.ProjectRow(p.projectId(), p.projectName(), h));
            byName.merge(lineText(p.projectName()), h, BigDecimal::add);
        }

        List<PayeeBillResponse> overlaps = bills.overlappingTimesheetBills(payeeId, from, to);
        List<PayeeBillResponse> exact = overlaps.stream()
                .filter(b -> from.equals(b.periodFrom()) && to.equals(b.periodTo()))
                .toList();
        List<PayeeBillResponse> partial = overlaps.stream()
                .filter(b -> !(from.equals(b.periodFrom()) && to.equals(b.periodTo())))
                .toList();

        BigDecimal billedHours = ZERO;
        BigDecimal billedDays = ZERO;
        BigDecimal billedAmount = ZERO;
        Map<String, BigDecimal> billedByName = new LinkedHashMap<>();
        String blocked = null;
        for (PayeeBillResponse b : exact) {
            BigDecimal q = b.quantity() == null ? ZERO : b.quantity();
            if (b.unit() == PayeeBillUnit.HOUR) {
                billedHours = billedHours.add(q);
                for (PayeeBillLineResponse l : b.lines() == null ? List.<PayeeBillLineResponse>of() : b.lines()) {
                    if (l.unit() == PayeeBillUnit.HOUR && l.quantity() != null) {
                        billedByName.merge(l.description(), l.quantity(), BigDecimal::add);
                    }
                }
            } else if (b.unit() == PayeeBillUnit.DAY) {
                billedDays = billedDays.add(q);
            }
            if (b.unit() != unit && blocked == null) {
                blocked = "This period is already billed by the " + unitWord(b.unit()) + "; it cannot now be billed by"
                        + " the " + unitWord(unit) + ". Cancel that bill first";
            }
            billedAmount = billedAmount.add(b.taxableAmount() == null ? ZERO : b.taxableAmount());
        }
        if (!partial.isEmpty()) {
            PayeeBillResponse b = partial.get(0);
            blocked = "This period overlaps the timesheet bill for " + b.periodFrom() + " to " + b.periodTo()
                    + ". Bill a period that does not overlap it, or exactly the same period";
        }

        BigDecimal newHours = atLeastZero(approved.totalHours().subtract(billedHours));
        BigDecimal newDays = atLeastZero(days.subtract(billedDays));
        BigDecimal quantity = hourly ? newHours : newDays;
        if (blocked == null && quantity.signum() <= 0) {
            blocked = NOTHING_NEW;
        }
        BigDecimal amount = quantity.signum() > 0 ? TimesheetBillAmount.amount(quantity, rate) : ZERO;

        // What the lines share by: the hours per project, or for an hourly top-up the hours per project approved
        // since. When those do not add up to the new hours (a project's hours went down), one line carries it all.
        Map<String, BigDecimal> weights = byName;
        if (hourly && !exact.isEmpty()) {
            Map<String, BigDecimal> since = new LinkedHashMap<>();
            byName.forEach((name, h) -> {
                BigDecimal d = h.subtract(billedByName.getOrDefault(name, BigDecimal.ZERO));
                if (d.signum() > 0) {
                    since.put(name, d);
                }
            });
            BigDecimal sum = since.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            weights = sum.compareTo(newHours) == 0 ? since : Map.of();
        }
        List<PayeeBillLineRequest> lines = new ArrayList<>();
        if (quantity.signum() > 0) {
            String fallback = exact.isEmpty()
                    ? (hourly ? "Approved timesheet hours" : "Days worked")
                    : (hourly ? "Hours approved since the last bill" : "Days worked since the last bill");
            for (TimesheetBillAmount.Share s : TimesheetBillAmount.allocate(weights, quantity, amount, fallback)) {
                lines.add(new PayeeBillLineRequest(s.description(), s.quantity(), unit.name(), rate, s.amount()));
            }
        }

        List<String> warnings = new ArrayList<>();
        if (approved.pendingHours().signum() > 0) {
            warnings.add(number(approved.pendingHours()) + " hours are still waiting for approval and are not billed");
        }
        if (!exact.isEmpty()) {
            warnings.add("This period already has a timesheet bill for "
                    + (hourly ? number(billedHours) + " hours" : number(billedDays) + " days")
                    + "; only what was approved since is billed");
        }

        TimesheetHoursPreview preview = new TimesheetHoursPreview(
                profile.payeeId(),
                profile.name(),
                from,
                to,
                basis,
                unit,
                rate,
                approved.totalHours(),
                approved.daysWorked(),
                approved.pendingHours(),
                List.copyOf(projectRows),
                billedHours,
                billedDays,
                billedAmount.setScale(2, RoundingMode.HALF_UP),
                newHours,
                newDays,
                quantity,
                amount,
                List.copyOf(lines),
                blocked == null,
                blocked,
                List.copyOf(warnings));
        return new Plan(preview, !exact.isEmpty());
    }

    /** The preview, and whether the period was billed before (a top-up). */
    record Plan(TimesheetHoursPreview preview, boolean topUp) {

        void requireBillable() {
            if (!preview.canBill()) {
                throw new PayeeConflictException(preview.blockedReason());
            }
        }
    }

    /** W-125.7's request for the plan: a {@code TIMESHEET} bill with the payee's rate as it is now. */
    private PayeeBillRequest billRequest(Plan plan, TimesheetBillRequest r) {
        TimesheetHoursPreview p = plan.preview();
        String description =
                r == null || r.description() == null || r.description().isBlank()
                        ? (plan.topUp() ? "Timesheet hours approved since the last bill, " : "Timesheet hours, ")
                                + p.from() + " to " + p.to()
                        : r.description();
        return new PayeeBillRequest(
                p.payeeId(),
                null,
                PayeeBillSource.TIMESHEET.name(),
                r == null ? null : r.invoiceNumber(),
                r == null || r.creditDate() == null ? LocalDate.now(clock) : r.creditDate(),
                description,
                p.amount(),
                r == null ? null : r.gstAmount(),
                r == null ? null : r.gstShownSeparately(),
                p.from(),
                p.to(),
                p.quantity(),
                p.unit().name(),
                p.rate(),
                p.lines());
    }

    private static String lineText(String projectName) {
        String name = projectName == null || projectName.isBlank() ? UNNAMED_PROJECT : projectName.trim();
        return name.length() > MAX_LINE_TEXT ? name.substring(0, MAX_LINE_TEXT) : name;
    }

    /** Hours or days for a message: "16", "7.5". */
    static String number(BigDecimal value) {
        BigDecimal v = value.stripTrailingZeros();
        return (v.scale() < 0 ? v.setScale(0) : v).toPlainString();
    }

    private static BigDecimal atLeastZero(BigDecimal value) {
        return value.signum() < 0 ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String unitWord(PayeeBillUnit unit) {
        return unit == null
                ? "fixed fee"
                : unit.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
    }
}
