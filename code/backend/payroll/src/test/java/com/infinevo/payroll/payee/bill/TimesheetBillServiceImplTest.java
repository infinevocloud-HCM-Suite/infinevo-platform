package com.infinevo.payroll.payee.bill;

import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.PAN;
import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.TENANT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.timesheet.ApprovedHours;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeConstitution;
import com.infinevo.payroll.payee.PayeeFeeBasis;
import com.infinevo.payroll.payee.PayeeStatus;
import com.infinevo.payroll.payee.PayeeTdsProfile;
import com.infinevo.payroll.payee.PayeeType;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-125.9 §8 — {@link TimesheetBillServiceImpl} over W-125.7's real bill service on in-memory repositories
 * ({@link PayeeBillFixtures}) and a stand-in hours port.
 */
class TimesheetBillServiceImplTest {

    private static final LocalDate JUNE_1 = LocalDate.of(2026, 6, 1);
    private static final LocalDate JUNE_30 = LocalDate.of(2026, 6, 30);
    private static final UUID ATLAS = UUID.randomUUID();
    private static final UUID BEACON = UUID.randomUUID();

    private PayeeBillFixtures f;
    private final Map<UUID, ApprovedHours> approved = new HashMap<>();
    private final List<UUID> asked = new ArrayList<>();
    private TimesheetBillServiceImpl service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        f = new PayeeBillFixtures();
        service = withPort();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /** 15 July 2026 in India: "last month" is June. */
    private static Clock july() {
        return Clock.fixed(Instant.parse("2026-07-15T04:30:00Z"), ZoneId.of("Asia/Kolkata"));
    }

    private TimesheetBillServiceImpl withPort() {
        TimesheetBillServiceImpl s = new TimesheetBillServiceImpl(f.payees, f.service, july());
        ApprovedTimesheetHours port = (tenantId, employeeId, from, to) -> {
            assertThat(tenantId).isEqualTo(TENANT);
            asked.add(employeeId);
            return approved.getOrDefault(employeeId, ApprovedHours.empty());
        };
        s.setApprovedTimesheetHours(port);
        return s;
    }

    /** A linked consultant with a fee; returns the payee id, its employee id in {@link #employeeOf}. */
    private final Map<UUID, UUID> employeeOf = new HashMap<>();

    private UUID consultant(PayeeFeeBasis basis, String rate) {
        UUID id = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        employeeOf.put(id, employee);
        f.profiles.put(
                id,
                new PayeeTdsProfile(
                        id,
                        PayeeType.LINKED,
                        employee,
                        "Ravi Kumar",
                        PayeeConstitution.INDIVIDUAL,
                        PAN,
                        PanStatus.VALID,
                        "PROFESSIONAL_FEES",
                        null,
                        basis,
                        rate == null ? null : new BigDecimal(rate),
                        PayeeStatus.ACTIVE,
                        null));
        return id;
    }

    private void hours(UUID payee, String atlas, String beacon, int days, String pending) {
        BigDecimal a = new BigDecimal(atlas);
        BigDecimal b = new BigDecimal(beacon);
        approved.put(
                employeeOf.get(payee),
                new ApprovedHours(
                        a.add(b),
                        days,
                        List.of(
                                new ApprovedHours.ProjectHours(ATLAS, "Atlas", a),
                                new ApprovedHours.ProjectHours(BEACON, "Beacon", b)),
                        new BigDecimal(pending)));
    }

    @Test
    @DisplayName("preview with no period: last calendar month, approved and pending hours, rate, amount, lines")
    void previewDefaultsToLastMonth() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        hours(payee, "10", "6", 2, "8");

        TimesheetHoursPreview p = service.preview(payee, null, null);

        assertThat(p.from()).isEqualTo(JUNE_1);
        assertThat(p.to()).isEqualTo(JUNE_30);
        assertThat(asked).containsExactly(employeeOf.get(payee));
        assertThat(p.approvedHours()).isEqualByComparingTo("16");
        assertThat(p.pendingHours()).isEqualByComparingTo("8");
        assertThat(p.unit()).isEqualTo(PayeeBillUnit.HOUR);
        assertThat(p.quantity()).isEqualByComparingTo("16");
        assertThat(p.amount()).isEqualByComparingTo("32000");
        assertThat(p.canBill()).isTrue();
        assertThat(p.byProject())
                .extracting(TimesheetHoursPreview.ProjectRow::projectName)
                .containsExactly("Atlas", "Beacon");
        assertThat(p.lines())
                .extracting(PayeeBillLineRequest::amount)
                .containsExactly(new BigDecimal("20000.00"), new BigDecimal("12000.00"));
        assertThat(p.warnings()).anyMatch(w -> w.contains("8 hours are still waiting for approval"));
    }

    @Test
    @DisplayName("create: a draft TIMESHEET bill with period, hours, unit, the payee's rate and a line per project")
    void createsTimesheetBill() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        hours(payee, "10", "6", 2, "0");

        PayeeBillResponse bill = service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));

        assertThat(f.locked).contains(payee);
        assertThat(bill.status()).isEqualTo(PayeeBillStatus.DRAFT);
        assertThat(bill.source()).isEqualTo(PayeeBillSource.TIMESHEET);
        assertThat(bill.periodFrom()).isEqualTo(JUNE_1);
        assertThat(bill.periodTo()).isEqualTo(JUNE_30);
        assertThat(bill.quantity()).isEqualByComparingTo("16");
        assertThat(bill.unit()).isEqualTo(PayeeBillUnit.HOUR);
        assertThat(bill.rate()).isEqualByComparingTo("2000");
        assertThat(bill.taxableAmount()).isEqualByComparingTo("32000");
        assertThat(bill.creditDate()).isEqualTo(LocalDate.of(2026, 7, 15));
        assertThat(bill.lines()).extracting(PayeeBillLineResponse::description).containsExactly("Atlas", "Beacon");
        assertThat(bill.lines())
                .extracting(PayeeBillLineResponse::quantity)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("10"), new BigDecimal("6"));
    }

    @Test
    @DisplayName("daily: days with any approved hours times the day rate")
    void dailyBill() {
        UUID payee = consultant(PayeeFeeBasis.DAILY, "5000");
        hours(payee, "16", "8", 3, "0");

        PayeeBillResponse bill = service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));

        assertThat(bill.unit()).isEqualTo(PayeeBillUnit.DAY);
        assertThat(bill.quantity()).isEqualByComparingTo("3");
        assertThat(bill.taxableAmount()).isEqualByComparingTo("15000");
        assertThat(bill.lines())
                .extracting(PayeeBillLineResponse::amount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("10000"), new BigDecimal("5000"));
    }

    @Test
    @DisplayName("an outside payee is refused: \"This payee has no linked person\"")
    void noLinkedPerson() {
        UUID outside = f.professional();
        assertThatThrownBy(() -> service.preview(outside, JUNE_1, JUNE_30))
                .isInstanceOf(PayeeValidationException.class)
                .hasMessage(TimesheetBillServiceImpl.NO_PERSON);
        assertThatThrownBy(() -> service.create(TimesheetBillRequest.of(outside, JUNE_1, JUNE_30)))
                .isInstanceOf(PayeeValidationException.class)
                .hasMessage(TimesheetBillServiceImpl.NO_PERSON);
    }

    @Test
    @DisplayName("no hourly or daily rate is refused: a monthly fee, a fixed fee, no fee")
    void noRate() {
        for (UUID payee : List.of(
                consultant(PayeeFeeBasis.MONTHLY, "100000"),
                consultant(PayeeFeeBasis.FIXED, "5000"),
                consultant(null, null))) {
            assertThatThrownBy(() -> service.preview(payee, JUNE_1, JUNE_30))
                    .isInstanceOf(PayeeValidationException.class)
                    .hasMessage(TimesheetBillServiceImpl.NO_RATE);
        }
    }

    @Test
    @DisplayName("no ApprovedTimesheetHours bean (no HRMS): 409 \"Timesheets are not available\"")
    void noPort() {
        TimesheetBillServiceImpl bare = new TimesheetBillServiceImpl(f.payees, f.service, july());
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        assertThatThrownBy(() -> bare.preview(payee, JUNE_1, JUNE_30))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessage(TimesheetBillServiceImpl.NOT_AVAILABLE);
        assertThatThrownBy(() -> bare.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30)))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessage(TimesheetBillServiceImpl.NOT_AVAILABLE);
        assertThat(f.billRows).isEmpty();
    }

    @Test
    @DisplayName("a period that partly overlaps another timesheet bill is refused; the preview says why")
    void overlapRefused() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        hours(payee, "10", "6", 2, "0");
        service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));
        LocalDate from = LocalDate.of(2026, 6, 15);
        LocalDate to = LocalDate.of(2026, 7, 14);

        TimesheetHoursPreview p = service.preview(payee, from, to);
        assertThat(p.canBill()).isFalse();
        assertThat(p.blockedReason()).contains("overlaps the timesheet bill for 2026-06-01 to 2026-06-30");
        assertThatThrownBy(() -> service.create(TimesheetBillRequest.of(payee, from, to)))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("overlaps");
        assertThat(f.billRows).hasSize(1);
    }

    @Test
    @DisplayName("the same period again bills only the hours approved since, on the projects that grew")
    void samePeriodTopUp() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        hours(payee, "10", "6", 2, "8");
        service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));
        hours(payee, "10", "14", 3, "0");

        TimesheetHoursPreview p = service.preview(payee, JUNE_1, JUNE_30);
        assertThat(p.alreadyBilledHours()).isEqualByComparingTo("16");
        assertThat(p.alreadyBilledAmount()).isEqualByComparingTo("32000");
        assertThat(p.newHours()).isEqualByComparingTo("8");
        assertThat(p.quantity()).isEqualByComparingTo("8");
        assertThat(p.amount()).isEqualByComparingTo("16000");

        PayeeBillResponse topUp = service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));
        assertThat(topUp.quantity()).isEqualByComparingTo("8");
        assertThat(topUp.taxableAmount()).isEqualByComparingTo("16000");
        assertThat(topUp.lines()).singleElement().satisfies(l -> {
            assertThat(l.description()).isEqualTo("Beacon");
            assertThat(l.quantity()).isEqualByComparingTo("8");
        });
    }

    @Test
    @DisplayName("nothing approved since the last bill of the period: \"Nothing new to bill\"")
    void nothingNew() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        hours(payee, "10", "6", 2, "0");
        service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));

        assertThat(service.preview(payee, JUNE_1, JUNE_30).blockedReason())
                .isEqualTo(TimesheetBillServiceImpl.NOTHING_NEW);
        assertThatThrownBy(() -> service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30)))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessage(TimesheetBillServiceImpl.NOTHING_NEW);
        assertThat(f.billRows).hasSize(1);
    }

    @Test
    @DisplayName("no approved hours at all: nothing to bill")
    void noHours() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        assertThatThrownBy(() -> service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30)))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessage(TimesheetBillServiceImpl.NOTHING_NEW);
    }

    @Test
    @DisplayName("a cancelled timesheet bill frees its period")
    void cancelledFreesPeriod() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        hours(payee, "10", "6", 2, "0");
        PayeeBillResponse first = service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));
        f.service.cancel(first.id(), "Wrong rate");

        PayeeBillResponse again = service.create(TimesheetBillRequest.of(payee, JUNE_1, JUNE_30));
        assertThat(again.quantity()).isEqualByComparingTo("16");
    }

    @Test
    @DisplayName("half a period, an end before the start, or more than a year is refused")
    void badPeriod() {
        UUID payee = consultant(PayeeFeeBasis.HOURLY, "2000");
        assertThatThrownBy(() -> service.preview(payee, JUNE_1, null)).isInstanceOf(PayeeValidationException.class);
        assertThatThrownBy(() -> service.preview(payee, JUNE_30, JUNE_1)).isInstanceOf(PayeeValidationException.class);
        assertThatThrownBy(
                        () -> service.preview(payee, JUNE_1, JUNE_1.plusYears(1).plusDays(1)))
                .isInstanceOf(PayeeValidationException.class);
    }
}
