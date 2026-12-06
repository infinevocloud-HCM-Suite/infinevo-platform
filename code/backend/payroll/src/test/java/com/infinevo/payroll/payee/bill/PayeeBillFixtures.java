package com.infinevo.payroll.payee.bill;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.Payee;
import com.infinevo.payroll.payee.PayeeCertificateResponse;
import com.infinevo.payroll.payee.PayeeConstitution;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeStatus;
import com.infinevo.payroll.payee.PayeeTdsCertificateRepository;
import com.infinevo.payroll.payee.PayeeTdsProfile;
import com.infinevo.payroll.payee.PayeeType;
import com.infinevo.payroll.tdsrate.TdsPayeeRateEffective;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsPaymentKind;
import com.infinevo.payroll.tdsrate.TdsPaymentKindRepository;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateSource;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * {@link PayeeBillServiceImpl} with every repository kept in memory and the payee side mocked, for
 * {@code PayeeBillServiceTest}. The five W-125.5 kinds with their suggested values; a clock that moves a second per
 * read, so approvals are ordered.
 */
final class PayeeBillFixtures {

    static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000007");
    static final String PAN = "ABCPK1234L";
    static final LocalDate JUNE = LocalDate.of(2026, 6, 10);

    final PayeeBillRepository bills = mock(PayeeBillRepository.class);
    final PayeeBillLineRepository lines = mock(PayeeBillLineRepository.class);
    final PayeeTdsDeductionRepository ledger = mock(PayeeTdsDeductionRepository.class);
    final PayeeLockRepository locks = mock(PayeeLockRepository.class);
    final PayeeService payees = mock(PayeeService.class);
    final TdsPayeeRateService rates = mock(TdsPayeeRateService.class);
    final TdsPaymentKindRepository kinds = mock(TdsPaymentKindRepository.class);
    final PayeeTdsCertificateRepository certificates = mock(PayeeTdsCertificateRepository.class);

    final Map<UUID, PayeeBill> billRows = new LinkedHashMap<>();
    final List<PayeeBillLine> lineRows = new ArrayList<>();
    final Map<UUID, PayeeTdsDeduction> ledgerRows = new LinkedHashMap<>();
    final Map<UUID, PayeeTdsProfile> profiles = new HashMap<>();
    final Map<UUID, List<PayeeCertificateResponse>> certs = new HashMap<>();
    final List<UUID> locked = new ArrayList<>();
    private final Map<String, TdsPaymentKind> kindMap = new LinkedHashMap<>();
    private final Map<String, TdsPayeeRateEffective> rateMap = new HashMap<>();

    final PayeeTdsLedgerQueryImpl ledgerQuery;
    final PayeeBillServiceImpl service;

    PayeeBillFixtures() {
        kind("PROFESSIONAL_FEES", "Professional fees", TdsThresholdRule.ANNUAL, "10", null, "50000");
        kind("TECHNICAL_FEES", "Fees for technical services", TdsThresholdRule.ANNUAL, "2", null, "50000");
        kind(
                "CONTRACTOR_INDIVIDUAL",
                "Contractor – individual or HUF",
                TdsThresholdRule.SINGLE_OR_ANNUAL,
                "1",
                "30000",
                "100000");
        kind("CONTRACTOR_OTHER", "Contractor – others", TdsThresholdRule.SINGLE_OR_ANNUAL, "2", "30000", "100000");
        kind("DIRECTOR_FEES", "Director sitting fees", TdsThresholdRule.NONE, "10", null, null);
        when(kinds.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(kindMap.get(inv.<String>getArgument(0))));
        when(kinds.findAll()).thenAnswer(inv -> List.copyOf(kindMap.values()));
        when(rates.effective(anyString(), any())).thenAnswer(inv -> {
            TdsPayeeRateEffective e = rateMap.get(inv.<String>getArgument(0));
            if (e == null) {
                throw new TdsRateNotFoundException("none");
            }
            return e;
        });

        when(payees.tdsProfile(any())).thenAnswer(inv -> {
            PayeeTdsProfile p = profiles.get(inv.<UUID>getArgument(0));
            if (p == null) {
                throw new PayeeNotFoundException("No payee");
            }
            return p;
        });
        when(payees.list(any())).thenReturn(List.of());
        when(payees.certificateInForce(any(), anyString(), any()))
                .thenAnswer(inv -> certs.getOrDefault(inv.<UUID>getArgument(0), List.of()).stream()
                        .filter(c -> c.kindCode().equals(inv.getArgument(1))
                                && !inv.<LocalDate>getArgument(2).isBefore(c.validFrom())
                                && !inv.<LocalDate>getArgument(2).isAfter(c.validTo()))
                        .findFirst());
        when(payees.certificates(any())).thenAnswer(inv -> certs.getOrDefault(inv.<UUID>getArgument(0), List.of()));
        when(locks.lock(eq(TENANT), any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(1);
            if (!profiles.containsKey(id)) {
                return Optional.empty();
            }
            locked.add(id);
            return Optional.of(mock(Payee.class));
        });

        stubBills();
        stubLines();
        stubLedger();
        when(certificates.findAllById(any())).thenReturn(List.of());

        ledgerQuery = new PayeeTdsLedgerQueryImpl(ledger, bills, payees, certificates, kinds);
        service = new PayeeBillServiceImpl(
                bills, lines, ledger, locks, payees, rates, kinds, ledgerQuery, new TickingClock());
    }

    /** A clock that moves one second on every read, from 2026-06-15 10:00 India. */
    static final class TickingClock extends Clock {
        private Instant now = Instant.parse("2026-06-15T04:30:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Kolkata");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public synchronized Instant instant() {
            now = now.plusSeconds(1);
            return now;
        }
    }

    private void kind(String code, String name, TdsThresholdRule rule, String rate, String single, String annual) {
        TdsPaymentKind k = mock(TdsPaymentKind.class);
        when(k.getCode()).thenReturn(code);
        when(k.getName()).thenReturn(name);
        kindMap.put(code, k);
        BigDecimal r = new BigDecimal(rate).setScale(2);
        BigDecimal s = single == null ? null : new BigDecimal(single);
        BigDecimal a = annual == null ? null : new BigDecimal(annual);
        BigDecimal noPan = new BigDecimal("20.00");
        rateMap.put(
                code,
                new TdsPayeeRateEffective(
                        code,
                        name,
                        rule,
                        r,
                        s,
                        a,
                        noPan,
                        r,
                        s,
                        a,
                        noPan,
                        TdsRateSource.SUGGESTED,
                        LocalDate.of(2026, 4, 1)));
    }

    // ── payees

    UUID payee(PayeeConstitution constitution, String kind, PanStatus panStatus, BigDecimal ownRate) {
        UUID id = UUID.randomUUID();
        profiles.put(
                id,
                new PayeeTdsProfile(
                        id,
                        PayeeType.OUTSIDE,
                        null,
                        "Payee " + id.toString().substring(0, 4),
                        constitution,
                        panStatus == PanStatus.MISSING ? null : PAN,
                        panStatus,
                        kind,
                        ownRate,
                        null,
                        null,
                        PayeeStatus.ACTIVE,
                        null));
        return id;
    }

    UUID professional() {
        return payee(PayeeConstitution.INDIVIDUAL, "PROFESSIONAL_FEES", PanStatus.VALID, null);
    }

    void close(UUID payeeId, LocalDate on) {
        PayeeTdsProfile p = profiles.get(payeeId);
        profiles.put(
                payeeId,
                new PayeeTdsProfile(
                        p.payeeId(),
                        p.payeeType(),
                        p.employeeId(),
                        p.name(),
                        p.constitution(),
                        p.pan(),
                        p.panStatus(),
                        p.defaultKindCode(),
                        p.ownRatePercent(),
                        p.feeBasis(),
                        p.feeRate(),
                        PayeeStatus.CLOSED,
                        on));
    }

    // ── requests

    static PayeeBillRequest fixed(UUID payeeId, String amount, LocalDate on) {
        return PayeeBillRequest.fixedFee(payeeId, null, null, on, null, new BigDecimal(amount), null, null);
    }

    static PayeeBillRequest withLines(UUID payeeId, LocalDate on, String taxable, List<PayeeBillLineRequest> lines) {
        return new PayeeBillRequest(
                payeeId,
                null,
                null,
                null,
                on,
                null,
                taxable == null ? null : new BigDecimal(taxable),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                lines);
    }

    static PayeeBillRequest timesheet(
            UUID payeeId, LocalDate from, LocalDate to, String quantity, String unit, String rate) {
        return new PayeeBillRequest(
                payeeId,
                null,
                "TIMESHEET",
                null,
                to,
                null,
                null,
                null,
                null,
                from,
                to,
                quantity == null ? null : new BigDecimal(quantity),
                unit,
                rate == null ? null : new BigDecimal(rate),
                List.of(new PayeeBillLineRequest(
                        "Project A", new BigDecimal("10"), "HOUR", new BigDecimal("2000"), null)));
    }

    /** Creates and approves a fixed-fee bill. */
    PayeeBillResponse approved(UUID payeeId, String amount, LocalDate on) {
        return service.approve(service.create(fixed(payeeId, amount, on)).id());
    }

    List<PayeeTdsDeduction> liveRows() {
        return ledgerRows.values().stream()
                .filter(d -> d.getCancelledAt() == null)
                .toList();
    }

    // ── in-memory repositories

    private static boolean approved(PayeeBill b) {
        return b.getStatus() == PayeeBillStatus.APPROVED || b.getStatus() == PayeeBillStatus.PAID;
    }

    private void stubBills() {
        when(bills.saveAndFlush(any())).thenAnswer(inv -> {
            PayeeBill b = inv.getArgument(0);
            if (b.getId() == null) {
                ReflectionTestUtils.setField(b, "id", UUID.randomUUID());
            }
            billRows.put(b.getId(), b);
            return b;
        });
        when(bills.findByIdAndTenantId(any(), eq(TENANT)))
                .thenAnswer(inv -> Optional.ofNullable(billRows.get(inv.<UUID>getArgument(0))));
        when(bills.findPayeeIdByIdAndTenantId(any(), eq(TENANT)))
                .thenAnswer(inv -> Optional.ofNullable(billRows.get(inv.<UUID>getArgument(0)))
                        .map(PayeeBill::getPayeeId));
        when(bills.lockByIdAndTenantId(any(), eq(TENANT)))
                .thenAnswer(inv -> Optional.ofNullable(billRows.get(inv.<UUID>getArgument(0))));
        when(bills.findByTenantIdOrderByCreditDateDescCreatedAtDesc(TENANT))
                .thenAnswer(inv -> sorted(billRows.values()));
        when(bills.findByTenantIdAndPayeeIdOrderByCreditDateDescCreatedAtDesc(eq(TENANT), any()))
                .thenAnswer(inv -> sorted(billRows.values().stream()
                        .filter(b -> b.getPayeeId().equals(inv.getArgument(1)))
                        .toList()));
        when(bills.findByTenantIdAndFinancialYearOrderByCreditDateDescCreatedAtDesc(eq(TENANT), anyString()))
                .thenAnswer(inv -> sorted(billRows.values().stream()
                        .filter(b -> b.getFinancialYear().equals(inv.getArgument(1)))
                        .toList()));
        when(bills.findApprovedForYear(eq(TENANT), any(), anyString(), anyString()))
                .thenAnswer(inv -> billRows.values().stream()
                        .filter(b -> b.getPayeeId().equals(inv.getArgument(1))
                                && b.getKindCode().equals(inv.getArgument(2))
                                && b.getFinancialYear().equals(inv.getArgument(3))
                                && approved(b))
                        .sorted(Comparator.comparing(PayeeBill::getCreditDate))
                        .toList());
        when(bills.findApprovedNewestFirst(eq(TENANT), any())).thenAnswer(inv -> billRows.values().stream()
                .filter(b -> b.getPayeeId().equals(inv.getArgument(1))
                        && approved(b)
                        && b.getSource() != PayeeBillSource.OPENING)
                .sorted(Comparator.comparing(PayeeBill::getApprovedAt).reversed())
                .toList());
        when(bills.existsApprovedAfter(eq(TENANT), any(), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> billRows.values().stream()
                        .anyMatch(b -> b.getPayeeId().equals(inv.getArgument(1))
                                && b.getKindCode().equals(inv.getArgument(2))
                                && b.getFinancialYear().equals(inv.getArgument(3))
                                && !b.getId().equals(inv.getArgument(4))
                                && approved(b)
                                && b.getApprovedAt().isAfter(inv.getArgument(5))));
        when(bills.existsApprovedAfterAnyKind(eq(TENANT), any(), any(), any()))
                .thenAnswer(inv -> billRows.values().stream()
                        .anyMatch(b -> b.getPayeeId().equals(inv.getArgument(1))
                                && !b.getId().equals(inv.getArgument(2))
                                && approved(b)
                                && b.getSource() != PayeeBillSource.OPENING
                                && b.getApprovedAt().isAfter(inv.getArgument(3))));
        when(bills.findByTenantIdAndCaughtUpByBillId(eq(TENANT), any())).thenAnswer(inv -> billRows.values().stream()
                .filter(b -> inv.getArgument(1).equals(b.getCaughtUpByBillId()))
                .toList());
        when(bills.findLiveInvoiceIds(eq(TENANT), any(), anyString())).thenAnswer(inv -> billRows.values().stream()
                .filter(b -> b.getPayeeId().equals(inv.getArgument(1))
                        && inv.getArgument(2).equals(b.getInvoiceNumber())
                        && b.getStatus() != PayeeBillStatus.CANCELLED)
                .map(PayeeBill::getId)
                .toList());
        when(bills.findTimesheetOverlaps(eq(TENANT), any(), any(), any())).thenAnswer(inv -> billRows.values().stream()
                .filter(b -> b.getPayeeId().equals(inv.getArgument(1))
                        && b.getSource() == PayeeBillSource.TIMESHEET
                        && b.getStatus() != PayeeBillStatus.CANCELLED
                        && !b.getPeriodFrom().isAfter(inv.getArgument(3))
                        && !b.getPeriodTo().isBefore(inv.getArgument(2)))
                .toList());
        when(bills.findByTenantIdAndIdIn(eq(TENANT), anyCollection()))
                .thenAnswer(inv -> inv.<Collection<UUID>>getArgument(1).stream()
                        .map(billRows::get)
                        .filter(Objects::nonNull)
                        .toList());
    }

    private static List<PayeeBill> sorted(Collection<PayeeBill> rows) {
        return rows.stream()
                .sorted(Comparator.comparing(PayeeBill::getCreditDate)
                        .thenComparing(PayeeBill::getCreatedAt)
                        .reversed())
                .toList();
    }

    private void stubLines() {
        when(lines.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<PayeeBillLine> rows = new ArrayList<>();
            inv.<Iterable<PayeeBillLine>>getArgument(0).forEach(rows::add);
            lineRows.addAll(rows);
            return rows;
        });
        when(lines.deleteDraftLines(eq(TENANT), any())).thenAnswer(inv -> {
            int before = lineRows.size();
            lineRows.removeIf(l -> l.getBillId().equals(inv.getArgument(1)));
            return before - lineRows.size();
        });
        when(lines.findByTenantIdAndBillIdInOrderByLineNo(eq(TENANT), anyCollection()))
                .thenAnswer(inv -> lineRows.stream()
                        .filter(l -> inv.<Collection<UUID>>getArgument(1).contains(l.getBillId()))
                        .sorted(Comparator.comparingInt(PayeeBillLine::getLineNo))
                        .toList());
    }

    private void stubLedger() {
        when(ledger.saveAndFlush(any())).thenAnswer(inv -> {
            PayeeTdsDeduction d = inv.getArgument(0);
            if (d.getId() == null) {
                ReflectionTestUtils.setField(d, "id", UUID.randomUUID());
            }
            ledgerRows.put(d.getId(), d);
            return d;
        });
        when(ledger.saveAllAndFlush(any())).thenAnswer(inv -> {
            List<PayeeTdsDeduction> rows = new ArrayList<>();
            inv.<Iterable<PayeeTdsDeduction>>getArgument(0).forEach(rows::add);
            return rows;
        });
        when(ledger.findById(any())).thenAnswer(inv -> Optional.ofNullable(ledgerRows.get(inv.<UUID>getArgument(0))));
        when(ledger.findByTenantIdAndBillIdAndCancelledAtIsNullOrderByCreatedAt(eq(TENANT), any()))
                .thenAnswer(inv -> liveRows().stream()
                        .filter(d -> d.getBillId().equals(inv.getArgument(1)))
                        .toList());
        when(ledger.findByTenantIdAndBillIdInAndCancelledAtIsNullOrderByCreatedAt(eq(TENANT), anyCollection()))
                .thenAnswer(inv -> liveRows().stream()
                        .filter(d -> inv.<Collection<UUID>>getArgument(1).contains(d.getBillId()))
                        .toList());
        when(ledger.findOpenBelowThreshold(eq(TENANT), anyCollection())).thenAnswer(inv -> liveRows().stream()
                .filter(d -> inv.<Collection<UUID>>getArgument(1).contains(d.getTaxedBillId())
                        && d.getRateReason() == PayeeTdsRateReason.BELOW_THRESHOLD
                        && d.getSupersededBy() == null)
                .toList());
        when(ledger.findByTenantIdAndSupersededByIn(eq(TENANT), anyCollection()))
                .thenAnswer(inv -> ledgerRows.values().stream()
                        .filter(d -> d.getSupersededBy() != null
                                && inv.<Collection<UUID>>getArgument(1).contains(d.getSupersededBy()))
                        .toList());
        when(ledger.sumAmountByCertificate(eq(TENANT), any())).thenAnswer(inv -> liveRows().stream()
                .filter(d -> inv.getArgument(1).equals(d.getCertificateId()))
                .map(PayeeTdsDeduction::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
        when(ledger.findLedgerQuarter(eq(TENANT), anyString(), anyString())).thenAnswer(inv -> liveRows().stream()
                .filter(d -> d.getFinancialYear().equals(inv.getArgument(1))
                        && d.getQuarter().equals(inv.getArgument(2)))
                .toList());
    }
}
