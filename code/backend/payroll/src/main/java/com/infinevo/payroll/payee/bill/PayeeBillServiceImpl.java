package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.payee.PayeeCertificateResponse;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeFilter;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeTdsProfile;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.payroll.tdsrate.TdsPayeeRateEffective;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsPaymentKind;
import com.infinevo.payroll.tdsrate.TdsPaymentKindRepository;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateText;
import com.infinevo.shared.money.Money;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link PayeeBillService} (W-125.7). The checks of a bill are in {@link #checked}; the
 * TDS is {@link PayeeTdsCalculator}'s, fed by {@link #work}; approval writes the ledger in {@link #approve}.
 */
@Service
public class PayeeBillServiceImpl implements PayeeBillService {

    static final String PAYEE = "payee_id";
    static final String KIND = "kind_code";
    static final String SOURCE = "source";
    static final String INVOICE = "invoice_number";
    static final String CREDIT_DATE = "credit_date";
    static final String DESCRIPTION = "description";
    static final String TAXABLE = "taxable_amount";
    static final String GST = "gst_amount";
    static final String PERIOD_FROM = "period_from";
    static final String PERIOD_TO = "period_to";
    static final String QUANTITY = "quantity";
    static final String UNIT = "unit";
    static final String RATE = "rate";
    static final String LINES = "lines";
    static final String PAID_ON = "paid_on";
    static final String PAYMENT_MODE = "payment_mode";
    static final String PAYMENT_REFERENCE = "payment_reference";
    static final String REASON = "reason";
    static final String AMOUNT = "amount";
    static final String TDS = "tds_amount";
    static final String CERTIFICATE = "certificate_id";

    static final String CONTRACTOR_INDIVIDUAL = "CONTRACTOR_INDIVIDUAL";
    static final String CONTRACTOR_OTHER = "CONTRACTOR_OTHER";
    static final String FIXED_FEE_LINE = "Fixed fee";
    static final String OPENING_LINE = "Opening entry: paid before the company used the app";

    static final int MAX_TEXT = 500;
    static final int MAX_INVOICE = 50;
    static final int MAX_REFERENCE = 64;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    /** NUMERIC(19,4): fifteen digits before the point. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.9999");
    /** NUMERIC(12,2). */
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("9999999999.99");

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final PayeeBillRepository bills;
    private final PayeeBillLineRepository lines;
    private final PayeeTdsDeductionRepository ledger;
    private final PayeeLockRepository locks;
    private final PayeeService payees;
    private final TdsPayeeRateService rates;
    private final TdsPaymentKindRepository kinds;
    private final PayeeTdsLedgerQueryImpl ledgerRows;
    private final Clock clock;

    @Autowired
    public PayeeBillServiceImpl(
            PayeeBillRepository bills,
            PayeeBillLineRepository lines,
            PayeeTdsDeductionRepository ledger,
            PayeeLockRepository locks,
            PayeeService payees,
            TdsPayeeRateService rates,
            TdsPaymentKindRepository kinds,
            PayeeTdsLedgerQueryImpl ledgerRows) {
        this(bills, lines, ledger, locks, payees, rates, kinds, ledgerRows, Clock.system(INDIA));
    }

    PayeeBillServiceImpl(
            PayeeBillRepository bills,
            PayeeBillLineRepository lines,
            PayeeTdsDeductionRepository ledger,
            PayeeLockRepository locks,
            PayeeService payees,
            TdsPayeeRateService rates,
            TdsPaymentKindRepository kinds,
            PayeeTdsLedgerQueryImpl ledgerRows,
            Clock clock) {
        this.bills = Objects.requireNonNull(bills, "bills must not be null");
        this.lines = Objects.requireNonNull(lines, "lines must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.locks = Objects.requireNonNull(locks, "locks must not be null");
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.rates = Objects.requireNonNull(rates, "rates must not be null");
        this.kinds = Objects.requireNonNull(kinds, "kinds must not be null");
        this.ledgerRows = Objects.requireNonNull(ledgerRows, "ledgerRows must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    // ── read

    @Override
    @Transactional(readOnly = true)
    public List<PayeeBillResponse> list(PayeeBillFilter filter) {
        UUID tenantId = TenantContext.require();
        PayeeBillFilter f = filter == null ? PayeeBillFilter.all() : filter;
        String fy = f.financialYear() == null || f.financialYear().isBlank()
                ? null
                : TdsQuarter.parse(f.financialYear(), "Q1").financialYear().label();
        String quarter = f.quarter() == null || f.quarter().isBlank()
                ? null
                : TdsQuarter.parse(fy == null ? "2026-2027" : fy, f.quarter()).quarter();
        List<PayeeBill> rows;
        if (f.payeeId() != null) {
            rows = bills.findByTenantIdAndPayeeIdOrderByCreditDateDescCreatedAtDesc(tenantId, f.payeeId());
        } else if (fy != null) {
            rows = bills.findByTenantIdAndFinancialYearOrderByCreditDateDescCreatedAtDesc(tenantId, fy);
        } else {
            rows = bills.findByTenantIdOrderByCreditDateDescCreatedAtDesc(tenantId);
        }
        String kind = upper(f.kindCode());
        List<PayeeBill> kept = rows.stream()
                .filter(b -> kind == null || kind.equals(b.getKindCode()))
                .filter(b -> f.status() == null || f.status() == b.getStatus())
                .filter(b -> fy == null || fy.equals(b.getFinancialYear()))
                .filter(b -> quarter == null
                        || quarter.equals(TdsQuarter.of(b.getCreditDate()).quarter()))
                .toList();
        if (kept.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = payeeNames();
        return responses(tenantId, kept, names);
    }

    @Override
    @Transactional(readOnly = true)
    public PayeeBillResponse get(UUID billId) {
        UUID tenantId = TenantContext.require();
        PayeeBill bill = bill(tenantId, billId);
        return response(tenantId, bill);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PayeeBillResponse> overlappingTimesheetBills(UUID payeeId, LocalDate from, LocalDate to) {
        UUID tenantId = TenantContext.require();
        if (from == null || to == null || to.isBefore(from)) {
            throw new PayeeValidationException(
                    Map.of(PERIOD_TO, "The period must have a start and an end on or after it"));
        }
        PayeeTdsProfile profile = payees.tdsProfile(payeeId);
        List<PayeeBill> found = bills.findTimesheetOverlaps(tenantId, profile.payeeId(), from, to);
        return responses(tenantId, found, Map.of(profile.payeeId(), name(profile)));
    }

    @Override
    @Transactional
    public void lockPayee(UUID payeeId) {
        UUID tenantId = TenantContext.require();
        lock(tenantId, payeeId);
    }

    // ── create, edit, preview

    @Override
    @Transactional(readOnly = true)
    public PayeeBillPreview preview(PayeeBillRequest request) {
        UUID tenantId = TenantContext.require();
        Checked c = checked(tenantId, request, null);
        PayeeTdsCalculator.Bill b = c.calcBill(null);
        return preview(
                c.profile(), c.kind(), b, work(tenantId, c.profile(), c.kind().getCode(), b, null));
    }

    @Override
    @Transactional
    public PayeeBillResponse create(PayeeBillRequest request) {
        UUID tenantId = TenantContext.require();
        if (request != null && request.payeeId() != null) {
            lock(tenantId, request.payeeId());
        }
        Checked c = checked(tenantId, request, null);
        String actor = actorLabel();
        Instant now = Instant.now(clock);
        PayeeBill bill = new PayeeBill(tenantId, c.profile().payeeId(), c.source(), actor, now);
        apply(bill, c);
        figures(
                bill,
                work(tenantId, c.profile(), c.kind().getCode(), c.calcBill(null), null)
                        .result());
        bill = bills.saveAndFlush(bill);
        writeLines(tenantId, bill.getId(), c.lines(), actor, now);
        return response(tenantId, bill);
    }

    @Override
    @Transactional
    public PayeeBillResponse update(UUID billId, PayeeBillRequest request) {
        UUID tenantId = TenantContext.require();
        // The payee first, then the bill, and the bill loaded only under both locks (W-125.7 §4).
        PayeeBill bill = lockedForWrite(tenantId, billId);
        if (bill.getStatus() != PayeeBillStatus.DRAFT) {
            throw new PayeeConflictException("Only a draft bill can be edited; this one is " + words(bill.getStatus()));
        }
        Checked c = checked(tenantId, request, bill);
        String actor = actorLabel();
        Instant now = Instant.now(clock);
        apply(bill, c);
        Work w = work(tenantId, c.profile(), c.kind().getCode(), c.calcBill(bill.getId()), bill.getId());
        figures(bill, w.result());
        bill.touched(actor, now);
        bill = bills.saveAndFlush(bill);
        lines.deleteDraftLines(tenantId, bill.getId());
        writeLines(tenantId, bill.getId(), c.lines(), actor, now);
        return response(tenantId, bill);
    }

    @Override
    @Transactional(readOnly = true)
    public PayeeBillPreview preview(UUID billId) {
        UUID tenantId = TenantContext.require();
        PayeeBill bill = bill(tenantId, billId);
        if (bill.getStatus() != PayeeBillStatus.DRAFT) {
            throw new PayeeConflictException(
                    "This bill is " + words(bill.getStatus()) + ": its TDS is fixed and listed in its deductions");
        }
        PayeeTdsProfile profile = payees.tdsProfile(bill.getPayeeId());
        TdsPaymentKind kind = kinds.findById(bill.getKindCode())
                .orElseThrow(() -> new PayeeNotFoundException("No payment kind " + bill.getKindCode()));
        PayeeTdsCalculator.Bill b = calcBill(bill);
        return preview(profile, kind, b, work(tenantId, profile, bill.getKindCode(), b, bill.getId()));
    }

    private static void apply(PayeeBill bill, Checked c) {
        bill.details(
                c.kind().getCode(),
                c.invoiceNumber(),
                c.creditDate(),
                TdsQuarter.of(c.creditDate()).financialYear().label(),
                c.description(),
                c.taxable(),
                c.gst(),
                c.gstShownSeparately());
        bill.timesheet(c.periodFrom(), c.periodTo(), c.quantity(), c.unit(), c.rate());
    }

    private static void figures(PayeeBill bill, PayeeTdsCalculator.Result r) {
        bill.figures(
                r.base().toAmount(),
                r.totalTds().toAmount(),
                r.taxed(),
                r.recoveryApplied().toAmount(),
                r.recoveryCarried().toAmount(),
                r.netPayable().toAmount());
    }

    private void writeLines(UUID tenantId, UUID billId, List<CheckedLine> checked, String actor, Instant now) {
        List<PayeeBillLine> rows = new ArrayList<>();
        int no = 1;
        for (CheckedLine l : checked) {
            rows.add(new PayeeBillLine(
                    tenantId, billId, no++, l.description(), l.quantity(), l.unit(), l.rate(), l.amount(), actor, now));
        }
        lines.saveAllAndFlush(rows);
    }

    // ── approve

    @Override
    @Transactional
    public PayeeBillResponse approve(UUID billId) {
        UUID tenantId = TenantContext.require();
        // The payee first, then the bill, and the bill loaded only under both locks (W-125.7 §4).
        PayeeBill bill = lockedForWrite(tenantId, billId);
        if (bill.getStatus() != PayeeBillStatus.DRAFT) {
            throw new PayeeConflictException(
                    "Only a draft bill can be approved; this one is " + words(bill.getStatus()));
        }
        PayeeTdsProfile profile = payees.tdsProfile(bill.getPayeeId());
        Map<String, String> errors = new LinkedHashMap<>();
        creditDate(bill.getCreditDate(), profile, errors);
        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }
        Work w = work(tenantId, profile, bill.getKindCode(), calcBill(bill), bill.getId());
        PayeeTdsCalculator.Result r = w.result();
        String actor = actorLabel();
        Instant now = Instant.now(clock);
        Set<UUID> caughtUp = new LinkedHashSet<>();
        for (PayeeTdsCalculator.Row row : r.rows()) {
            UUID taxed = row.taxedBillId() == null ? bill.getId() : row.taxedBillId();
            PayeeTdsDeduction d = ledger.saveAndFlush(new PayeeTdsDeduction(
                    tenantId,
                    bill.getId(),
                    taxed,
                    bill.getPayeeId(),
                    bill.getKindCode(),
                    r.financialYear(),
                    r.quarter(),
                    bill.getCreditDate(),
                    row.amount(),
                    row.ratePercent(),
                    row.tdsAmount(),
                    row.reason(),
                    row.certificateId(),
                    profile.pan(),
                    row.catchUp(),
                    PayeeTdsLedgerSource.BILL,
                    actor,
                    now));
            if (row.supersedes() != null) {
                PayeeTdsDeduction old = ledger.findById(row.supersedes())
                        .filter(o -> tenantId.equals(o.getTenantId()))
                        .orElseThrow(() -> new IllegalStateException("Ledger row " + row.supersedes() + " vanished"));
                old.supersededBy(d.getId());
                ledger.saveAndFlush(old);
            }
            if (row.catchUp()) {
                caughtUp.add(taxed);
            }
        }
        if (!caughtUp.isEmpty()) {
            for (PayeeBill earlier : bills.findByTenantIdAndIdIn(tenantId, caughtUp)) {
                earlier.caughtUpBy(bill.getId());
                earlier.touched(actor, now);
            }
        }
        figures(bill, r);
        bill.approve(actor, now);
        bill.touched(actor, now);
        bill = bills.saveAndFlush(bill);
        return response(tenantId, bill);
    }

    // ── pay, cancel

    @Override
    @Transactional
    public PayeeBillResponse markPaid(UUID billId, PayeeBillPaidRequest request) {
        UUID tenantId = TenantContext.require();
        // The payee first, then the bill, and the bill loaded only under both locks (W-125.7 §4).
        PayeeBill bill = lockedForWrite(tenantId, billId);
        if (bill.getSource() == PayeeBillSource.OPENING) {
            throw new PayeeConflictException("An opening entry was paid before the company used the app");
        }
        if (bill.getStatus() != PayeeBillStatus.APPROVED) {
            throw new PayeeConflictException(
                    "Only an approved bill can be marked paid; this one is " + words(bill.getStatus()));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (request == null) {
            throw new PayeeValidationException(Map.of(PAID_ON, "Request body must not be null"));
        }
        LocalDate approvedOn = LocalDate.ofInstant(bill.getApprovedAt(), INDIA);
        if (request.paidOn() == null) {
            errors.put(PAID_ON, "The payment date is required");
        } else if (request.paidOn().isBefore(approvedOn)) {
            errors.put(PAID_ON, "The payment date cannot be before the bill was approved (" + approvedOn + ")");
        } else if (request.paidOn().isAfter(LocalDate.now(clock))) {
            errors.put(PAID_ON, "The payment date cannot be in the future");
        }
        PayeeBillPaymentMode mode = parse(
                PayeeBillPaymentMode.class, request.paymentMode(), PAYMENT_MODE, "The payment mode", true, errors);
        String reference = text(request.paymentReference(), MAX_REFERENCE, PAYMENT_REFERENCE, "The reference", errors);
        if (mode != null
                && mode != PayeeBillPaymentMode.CASH
                && reference == null
                && !errors.containsKey(PAYMENT_REFERENCE)) {
            errors.put(PAYMENT_REFERENCE, "The UTR or cheque number is required");
        }
        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }
        String actor = actorLabel();
        bill.paid(request.paidOn(), mode, reference);
        bill.touched(actor, Instant.now(clock));
        return response(tenantId, bills.saveAndFlush(bill));
    }

    @Override
    @Transactional
    public PayeeBillResponse cancel(UUID billId, String reason) {
        UUID tenantId = TenantContext.require();
        // The payee first, then the bill, and the bill loaded only under both locks (W-125.7 §4).
        PayeeBill bill = lockedForWrite(tenantId, billId);
        Map<String, String> errors = new LinkedHashMap<>();
        String why = text(reason, MAX_TEXT, REASON, "The reason", errors);
        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }
        switch (bill.getStatus()) {
            case CANCELLED -> throw new PayeeConflictException("This bill is already cancelled");
            case PAID -> throw new PayeeConflictException("A paid bill cannot be cancelled");
            case APPROVED -> {
                if (bills.existsApprovedAfter(
                        tenantId,
                        bill.getPayeeId(),
                        bill.getKindCode(),
                        bill.getFinancialYear(),
                        bill.getId(),
                        bill.getApprovedAt())) {
                    throw new PayeeConflictException("A later bill of this payee for the same kind and tax year is"
                            + " approved: its TDS counted this one. Cancel the later bill first");
                }
                // The recovery this bill carried was taken by the payee's next approved bill of any kind or year.
                if (bill.getRecoveryCarried() != null
                        && bill.getRecoveryCarried().signum() > 0
                        && bills.existsApprovedAfterAnyKind(
                                tenantId, bill.getPayeeId(), bill.getId(), bill.getApprovedAt())) {
                    throw new PayeeConflictException("A later approved bill of this payee took the TDS recovery this"
                            + " one carried. Cancel the later bill first");
                }
            }
            default -> {
                // a draft: nothing written yet
            }
        }
        String actor = actorLabel();
        Instant now = Instant.now(clock);
        if (bill.getStatus() == PayeeBillStatus.APPROVED) {
            List<PayeeTdsDeduction> own =
                    ledger.findByTenantIdAndBillIdAndCancelledAtIsNullOrderByCreatedAt(tenantId, bill.getId());
            List<UUID> ownIds = own.stream().map(PayeeTdsDeduction::getId).toList();
            if (!ownIds.isEmpty()) {
                for (PayeeTdsDeduction superseded : ledger.findByTenantIdAndSupersededByIn(tenantId, ownIds)) {
                    superseded.supersededBy(null);
                }
            }
            for (PayeeTdsDeduction d : own) {
                d.cancel(now);
            }
            ledger.saveAllAndFlush(own);
            for (PayeeBill earlier : bills.findByTenantIdAndCaughtUpByBillId(tenantId, bill.getId())) {
                earlier.caughtUpBy(null);
                earlier.touched(actor, now);
            }
        }
        bill.cancel(actor, now, why);
        bill.touched(actor, now);
        return response(tenantId, bills.saveAndFlush(bill));
    }

    // ── opening entry

    @Override
    @Transactional
    public PayeeBillResponse opening(PayeeBillOpeningRequest request) {
        UUID tenantId = TenantContext.require();
        if (request == null) {
            throw new PayeeValidationException(Map.of(PAYEE, "Request body must not be null"));
        }
        if (request.payeeId() == null) {
            throw new PayeeValidationException(Map.of(PAYEE, "The payee is required"));
        }
        lock(tenantId, request.payeeId());
        PayeeTdsProfile profile = payees.tdsProfile(request.payeeId());
        Map<String, String> errors = new LinkedHashMap<>();
        TdsPaymentKind kind = kind(request.kindCode() == null ? profile.defaultKindCode() : request.kindCode(), errors);
        creditDate(request.creditDate(), profile, errors);
        BigDecimal amount = amount(request.amount(), AMOUNT, "The amount", errors);
        if (request.amount() == null) {
            errors.put(AMOUNT, "The amount paid is required");
        }
        BigDecimal tds =
                amount(request.tdsAmount() == null ? BigDecimal.ZERO : request.tdsAmount(), TDS, "The TDS", errors);
        if (amount != null && tds != null && tds.compareTo(amount) > 0) {
            errors.put(TDS, "The TDS cannot be more than the amount");
        }
        String description = text(request.description(), MAX_TEXT, DESCRIPTION, "The description", errors);
        PayeeCertificateResponse cert = null;
        if (request.certificateId() != null) {
            cert = payees.certificates(profile.payeeId()).stream()
                    .filter(x -> x.id().equals(request.certificateId()))
                    .findFirst()
                    .orElse(null);
            if (cert == null) {
                errors.put(CERTIFICATE, "No such certificate on this payee");
            } else if (kind != null && !cert.kindCode().equals(kind.getCode())) {
                errors.put(CERTIFICATE, "The certificate is for another payment kind");
            }
        }
        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }
        String actor = actorLabel();
        Instant now = Instant.now(clock);
        TdsQuarter q = TdsQuarter.of(request.creditDate());
        PayeeBill bill = new PayeeBill(tenantId, profile.payeeId(), PayeeBillSource.OPENING, actor, now);
        bill.details(
                kind.getCode(),
                null,
                request.creditDate(),
                q.financialYear().label(),
                description == null ? OPENING_LINE : description,
                amount,
                BigDecimal.ZERO.setScale(4),
                true);
        boolean taxed = tds.signum() > 0;
        bill.figures(amount, tds, taxed, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        bill.approve(actor, now);
        bill = bills.saveAndFlush(bill);
        writeLines(
                tenantId,
                bill.getId(),
                List.of(new CheckedLine(
                        description == null ? OPENING_LINE : description,
                        BigDecimal.ONE.setScale(2),
                        PayeeBillUnit.LUMP_SUM,
                        amount,
                        amount)),
                actor,
                now);
        PayeeTdsRateReason reason = cert != null
                ? PayeeTdsRateReason.CERTIFICATE
                : taxed ? PayeeTdsRateReason.COMPANY : PayeeTdsRateReason.BELOW_THRESHOLD;
        BigDecimal rate = amount.signum() == 0
                ? BigDecimal.ZERO.setScale(2)
                : tds.multiply(HUNDRED).divide(amount, 2, RoundingMode.HALF_UP).min(HUNDRED);
        ledger.saveAndFlush(new PayeeTdsDeduction(
                tenantId,
                bill.getId(),
                bill.getId(),
                profile.payeeId(),
                kind.getCode(),
                q.financialYear().label(),
                q.quarter(),
                request.creditDate(),
                amount,
                rate,
                tds,
                reason,
                cert == null ? null : cert.id(),
                profile.pan(),
                false,
                PayeeTdsLedgerSource.OPENING,
                actor,
                now));
        return response(tenantId, bill);
    }

    // ── the TDS

    /** What the calculator read and worked out. */
    record Work(
            PayeeTdsCalculator.Result result,
            TdsPayeeRateEffective rate,
            PayeeTdsProfile profile,
            PayeeCertificateResponse certificate,
            BigDecimal certificateUsed) {}

    /** Reads the payee's year, rates, certificate and recovery, and works out the TDS of {@code bill}. */
    Work work(UUID tenantId, PayeeTdsProfile profile, String kindCode, PayeeTdsCalculator.Bill bill, UUID self) {
        TdsPayeeRateEffective rate = effective(kindCode, bill.creditDate());
        String fy = TdsQuarter.of(bill.creditDate()).financialYear().label();
        List<PayeeBill> year = bills.findApprovedForYear(tenantId, profile.payeeId(), kindCode, fy).stream()
                .filter(b -> self == null || !self.equals(b.getId()))
                .toList();
        List<UUID> untaxed =
                year.stream().filter(b -> !taxed(b)).map(PayeeBill::getId).toList();
        Map<UUID, UUID> belowRow = new HashMap<>();
        if (!untaxed.isEmpty()) {
            for (PayeeTdsDeduction d : ledger.findOpenBelowThreshold(tenantId, untaxed)) {
                belowRow.putIfAbsent(d.getTaxedBillId(), d.getId());
            }
        }
        List<PayeeTdsCalculator.PriorBill> priors = year.stream()
                .map(b -> new PayeeTdsCalculator.PriorBill(
                        b.getId(),
                        b.getCreditDate(),
                        b.getInvoiceNumber(),
                        b.getTdsBase(),
                        taxed(b),
                        belowRow.get(b.getId())))
                .toList();
        PayeeCertificateResponse cert = payees.certificateInForce(profile.payeeId(), kindCode, bill.creditDate())
                .orElse(null);
        BigDecimal used = BigDecimal.ZERO;
        PayeeTdsCalculator.Certificate certificate = null;
        if (cert != null) {
            used = ledger.sumAmountByCertificate(tenantId, cert.id());
            certificate = new PayeeTdsCalculator.Certificate(
                    cert.id(),
                    cert.certificateNumber(),
                    cert.ratePercent(),
                    cert.validFrom(),
                    cert.validTo(),
                    cert.amountLimit(),
                    used);
        }
        BigDecimal recoveryIn = bills.findApprovedNewestFirst(tenantId, profile.payeeId()).stream()
                .filter(b -> self == null || !self.equals(b.getId()))
                .findFirst()
                .map(PayeeBill::getRecoveryCarried)
                .orElse(BigDecimal.ZERO);
        PayeeTdsCalculator.Rates r = new PayeeTdsCalculator.Rates(
                rate.thresholdRule(),
                rate.ratePercent(),
                rate.singleBillThreshold(),
                rate.annualThreshold(),
                rate.noPanRatePercent(),
                profile.ownRatePercent());
        PayeeTdsCalculator.Result result = PayeeTdsCalculator.calculate(new PayeeTdsCalculator.Input(
                bill, priors, r, certificate, profile.panStatus(), profile.pan(), recoveryIn));
        return new Work(result, rate, profile, cert, used);
    }

    /** Taxed on its own approval, or caught up by a later bill. */
    private static boolean taxed(PayeeBill b) {
        return b.isTdsApplied() || b.getCaughtUpByBillId() != null;
    }

    private TdsPayeeRateEffective effective(String kindCode, LocalDate onDate) {
        try {
            return rates.effective(kindCode, onDate);
        } catch (TdsRateNotFoundException e) {
            throw new PayeeValidationException(
                    Map.of(KIND, "No TDS rule is in force for this payment kind on " + onDate));
        }
    }

    private static PayeeTdsCalculator.Bill calcBill(PayeeBill b) {
        return new PayeeTdsCalculator.Bill(
                b.getId(), b.getCreditDate(), b.getTaxableAmount(), b.getGstAmount(), b.isGstShownSeparately());
    }

    private PayeeBillPreview preview(
            PayeeTdsProfile profile, TdsPaymentKind kind, PayeeTdsCalculator.Bill bill, Work w) {
        PayeeTdsCalculator.Result r = w.result();
        TdsPayeeRateEffective rate = w.rate();
        PayeeBillPreview.CertificatePosition cert = null;
        List<String> warnings = new ArrayList<>();
        if (w.certificate() != null) {
            PayeeCertificateResponse c = w.certificate();
            boolean applies = !profile.panStatus().noPanRate();
            cert = new PayeeBillPreview.CertificatePosition(
                    c.certificateNumber(),
                    c.ratePercent(),
                    c.validTo(),
                    amount(c.amountLimit()),
                    amount(w.certificateUsed()),
                    r.certificateUsed().toAmount(),
                    applies);
            if (!applies) {
                warnings.add("Certificate " + c.certificateNumber()
                        + " is set aside: without a valid PAN the no-PAN rate applies");
            }
        }
        if (profile.panStatus().noPanRate() && r.taxed()) {
            warnings.add("No valid PAN: TDS at the higher of the rate and the no-PAN rate "
                    + TdsRateText.percent(rate.noPanRatePercent()));
        }
        if (r.recoveryCarried().isPositive()) {
            warnings.add("The TDS is more than the bill: "
                    + TdsRateText.rupees(r.recoveryCarried().toAmount())
                    + " is carried to recover from the payee's next bill");
        }
        List<PayeeBillPreview.Row> rows = r.rows().stream()
                .map(x -> new PayeeBillPreview.Row(
                        x.taxedBillId(),
                        x.taxedBillCreditDate(),
                        x.taxedBillInvoiceNumber(),
                        x.catchUp(),
                        x.amount(),
                        x.ratePercent(),
                        x.reason(),
                        x.certificateNumber(),
                        x.tdsAmount()))
                .toList();
        return new PayeeBillPreview(
                profile.payeeId(),
                name(profile),
                kind.getCode(),
                kind.getName(),
                bill.creditDate(),
                r.financialYear(),
                r.quarter(),
                r.base().toAmount(),
                bill.total().toAmount(),
                rate.thresholdRule(),
                rate.singleBillThreshold(),
                rate.annualThreshold(),
                r.yearToDate().toAmount(),
                r.yearToDateAfter().toAmount(),
                r.taxed(),
                r.singleCrossed(),
                r.annualCrossed(),
                profile.panStatus(),
                rate.ratePercent(),
                profile.ownRatePercent(),
                rate.noPanRatePercent(),
                cert,
                rows,
                r.billTds().toAmount(),
                r.catchUpTds().toAmount(),
                r.totalTds().toAmount(),
                r.recoveryIn().toAmount(),
                r.recoveryApplied().toAmount(),
                r.recoveryCarried().toAmount(),
                r.netPayable().toAmount(),
                List.copyOf(warnings));
    }

    // ── checks

    record CheckedLine(
            String description, BigDecimal quantity, PayeeBillUnit unit, BigDecimal rate, BigDecimal amount) {}

    record Checked(
            PayeeTdsProfile profile,
            TdsPaymentKind kind,
            PayeeBillSource source,
            String invoiceNumber,
            LocalDate creditDate,
            String description,
            BigDecimal taxable,
            BigDecimal gst,
            boolean gstShownSeparately,
            LocalDate periodFrom,
            LocalDate periodTo,
            BigDecimal quantity,
            PayeeBillUnit unit,
            BigDecimal rate,
            List<CheckedLine> lines) {

        PayeeTdsCalculator.Bill calcBill(UUID billId) {
            return new PayeeTdsCalculator.Bill(billId, creditDate, taxable, gst, gstShownSeparately);
        }
    }

    /** Every check of a bill (W-125.7 §2). {@code existing} is the draft being edited; null on create. */
    Checked checked(UUID tenantId, PayeeBillRequest r, PayeeBill existing) {
        if (r == null) {
            throw new PayeeValidationException(Map.of(PAYEE, "Request body must not be null"));
        }
        UUID payeeId = existing != null ? existing.getPayeeId() : r.payeeId();
        if (payeeId == null) {
            throw new PayeeValidationException(Map.of(PAYEE, "The payee is required"));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        if (existing != null && r.payeeId() != null && !r.payeeId().equals(existing.getPayeeId())) {
            errors.put(PAYEE, "The payee of a bill cannot change; cancel it and make a new one");
        }
        PayeeTdsProfile profile = payees.tdsProfile(payeeId);

        PayeeBillSource source = parse(PayeeBillSource.class, r.source(), SOURCE, "The source", false, errors);
        if (source == null && !errors.containsKey(SOURCE)) {
            source = existing != null ? existing.getSource() : PayeeBillSource.FIXED_FEE;
        }
        if (source == PayeeBillSource.OPENING) {
            errors.put(SOURCE, "Record an opening entry with the opening entry form");
        } else if (existing != null && source != null && source != existing.getSource()) {
            errors.put(SOURCE, "The source of a bill cannot change");
        }

        String kindCode = upper(r.kindCode()) != null ? r.kindCode() : profile.defaultKindCode();
        TdsPaymentKind kind = kind(kindCode, errors);
        if (kind != null) {
            if (CONTRACTOR_INDIVIDUAL.equals(kind.getCode())
                    && !profile.constitution().individualOrHuf()) {
                errors.put(KIND, "Contractor – individual or HUF is for an individual or HUF; use Contractor – others");
            } else if (CONTRACTOR_OTHER.equals(kind.getCode())
                    && profile.constitution().individualOrHuf()) {
                errors.put(KIND, "Contractor – others is not for an individual or HUF; use Contractor – individual");
            }
        }

        creditDate(r.creditDate(), profile, errors);

        String invoice = text(r.invoiceNumber(), MAX_INVOICE, INVOICE, "The invoice number", errors);
        if (invoice != null) {
            UUID self = existing == null ? null : existing.getId();
            boolean taken = bills.findLiveInvoiceIds(tenantId, payeeId, invoice).stream()
                    .anyMatch(id -> !id.equals(self));
            if (taken) {
                errors.put(INVOICE, "Another bill of this payee already has invoice number " + invoice);
            }
        }
        String description = text(r.description(), MAX_TEXT, DESCRIPTION, "The description", errors);
        BigDecimal gst = amount(r.gstAmount() == null ? BigDecimal.ZERO : r.gstAmount(), GST, "The GST", errors);
        boolean gstShown = r.gstShownSeparately() == null || r.gstShownSeparately();

        // W-125.9's header: period, quantity, unit, rate.
        if (r.periodFrom() != null && r.periodTo() != null && r.periodTo().isBefore(r.periodFrom())) {
            errors.put(PERIOD_TO, "The period must end on or after it starts");
        }
        if ((r.periodFrom() == null) != (r.periodTo() == null)) {
            errors.put(PERIOD_TO, "Give both the start and the end of the period, or neither");
        }
        BigDecimal quantity = quantity(r.quantity(), QUANTITY, "The quantity", errors);
        PayeeBillUnit unit = parse(PayeeBillUnit.class, r.unit(), UNIT, "The unit", false, errors);
        BigDecimal rate = rate(r.rate(), RATE, "The rate", errors);
        if (source == PayeeBillSource.TIMESHEET) {
            if (r.periodFrom() == null || r.periodTo() == null) {
                errors.put(PERIOD_FROM, "A timesheet bill needs its period");
            }
            if (r.quantity() == null) {
                errors.put(QUANTITY, "A timesheet bill needs its hours or days");
            }
            if (unit == null && !errors.containsKey(UNIT)) {
                errors.put(UNIT, "A timesheet bill needs its unit");
            }
            if (r.rate() == null) {
                errors.put(RATE, "A timesheet bill needs the payee's rate");
            }
        }

        List<CheckedLine> checkedLines = new ArrayList<>();
        BigDecimal taxable;
        if (r.lines() != null && !r.lines().isEmpty()) {
            Money sum = Money.ZERO;
            boolean linesOk = true;
            for (int i = 0; i < r.lines().size(); i++) {
                CheckedLine l = line(r.lines().get(i), i, errors);
                if (l == null) {
                    linesOk = false;
                } else {
                    checkedLines.add(l);
                    sum = sum.add(Money.of(l.amount()));
                }
            }
            taxable = sum.toAmount().setScale(4);
            if (linesOk && r.taxableAmount() != null && r.taxableAmount().compareTo(sum.raw()) != 0) {
                errors.put(
                        TAXABLE,
                        "The taxable amount " + TdsRateText.rupees(r.taxableAmount()) + " is not the sum of the lines, "
                                + TdsRateText.rupees(sum.toAmount()));
            }
        } else {
            taxable = amount(r.taxableAmount(), TAXABLE, "The taxable amount", errors);
            if (r.taxableAmount() == null) {
                errors.put(TAXABLE, "The taxable amount or the bill lines are required");
            } else if (taxable != null) {
                checkedLines.add(new CheckedLine(
                        description == null ? FIXED_FEE_LINE : description,
                        BigDecimal.ONE.setScale(2),
                        PayeeBillUnit.LUMP_SUM,
                        taxable,
                        taxable));
            }
        }
        if (taxable != null && taxable.signum() <= 0 && !errors.containsKey(TAXABLE)) {
            errors.put(TAXABLE, "The taxable amount must be more than 0");
        }
        if (kind != null && r.creditDate() != null && !errors.containsKey(CREDIT_DATE)) {
            try {
                rates.effective(kind.getCode(), r.creditDate());
            } catch (TdsRateNotFoundException e) {
                errors.put(KIND, "No TDS rule is in force for this payment kind on " + r.creditDate());
            }
        }
        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }
        return new Checked(
                profile,
                kind,
                source,
                invoice,
                r.creditDate(),
                description,
                taxable,
                gst,
                gstShown,
                r.periodFrom(),
                r.periodTo(),
                quantity,
                unit,
                rate,
                checkedLines);
    }

    private CheckedLine line(PayeeBillLineRequest l, int index, Map<String, String> errors) {
        String key = LINES + "[" + index + "]";
        if (l == null) {
            errors.put(key, "Line " + (index + 1) + " is empty");
            return null;
        }
        int before = errors.size();
        String description = text(l.description(), MAX_TEXT, key + "." + DESCRIPTION, "The description", errors);
        if (description == null && !errors.containsKey(key + "." + DESCRIPTION)) {
            errors.put(key + "." + DESCRIPTION, "Line " + (index + 1) + " needs a description");
        }
        BigDecimal quantity = quantity(l.quantity(), key + "." + QUANTITY, "The quantity", errors);
        if (l.quantity() == null) {
            errors.put(key + "." + QUANTITY, "Line " + (index + 1) + " needs a quantity");
        }
        PayeeBillUnit unit = parse(PayeeBillUnit.class, l.unit(), key + "." + UNIT, "The unit", true, errors);
        BigDecimal rate = rate(l.rate(), key + "." + RATE, "The rate", errors);
        if (l.rate() == null) {
            errors.put(key + "." + RATE, "Line " + (index + 1) + " needs a rate");
        }
        BigDecimal amount;
        if (l.amount() != null) {
            amount = amount(l.amount(), key + "." + AMOUNT, "The amount", errors);
        } else if (quantity != null && rate != null) {
            amount = quantity.multiply(rate)
                    .setScale(Money.MONETARY_SCALE, RoundingMode.HALF_UP)
                    .setScale(4);
        } else {
            amount = null;
        }
        if (errors.size() > before || amount == null) {
            return null;
        }
        return new CheckedLine(description, quantity, unit, rate, amount);
    }

    private void creditDate(LocalDate date, PayeeTdsProfile profile, Map<String, String> errors) {
        if (date == null) {
            errors.put(CREDIT_DATE, "The credit date is required");
        } else if (date.isBefore(PayeeTdsCalculator.FIRST_CREDIT_DATE)) {
            errors.put(
                    CREDIT_DATE,
                    "Bills credited before 1 April 2026 fall under the Income-tax Act, 1961 (Form 26Q) and cannot be"
                            + " recorded here");
        } else if (!profile.acceptsBillDated(date)) {
            errors.put(
                    CREDIT_DATE,
                    "This payee is closed from " + profile.closedOn() + ": a bill dated after it is refused");
        }
    }

    private TdsPaymentKind kind(String code, Map<String, String> errors) {
        String c = upper(code);
        if (c == null) {
            errors.put(KIND, "The payment kind is required");
            return null;
        }
        TdsPaymentKind k = kinds.findById(c).orElse(null);
        if (k == null) {
            errors.put(KIND, "No payment kind " + code);
        }
        return k;
    }

    // ── values

    private static <E extends Enum<E>> E parse(
            Class<E> type, String value, String field, String label, boolean required, Map<String, String> errors) {
        if (value == null || value.isBlank()) {
            if (required) {
                errors.put(field, label + " is required");
            }
            return null;
        }
        String norm = value.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        for (E e : type.getEnumConstants()) {
            if (e.name().equals(norm)) {
                return e;
            }
        }
        errors.put(
                field,
                label + " must be one of "
                        + java.util.Arrays.stream(type.getEnumConstants())
                                .map(Enum::name)
                                .collect(Collectors.joining(", ")));
        return null;
    }

    private static String text(String value, int max, String field, String label, Map<String, String> errors) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String t = value.trim();
        if (t.length() > max) {
            errors.put(field, label + " must be at most " + max + " characters");
            return null;
        }
        return t;
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    /** Money in: not negative, at most two decimals, fits NUMERIC(19,4). */
    private static BigDecimal amount(BigDecimal value, String field, String label, Map<String, String> errors) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            errors.put(field, label + " must not be negative");
            return null;
        }
        if (value.compareTo(MAX_AMOUNT) > 0) {
            errors.put(field, label + " is too large");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " may have at most 2 decimal places");
            return null;
        }
        return value.setScale(4, RoundingMode.UNNECESSARY);
    }

    /** A rate per unit: not negative, at most four decimals, fits NUMERIC(19,4). */
    private static BigDecimal rate(BigDecimal value, String field, String label, Map<String, String> errors) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            errors.put(field, label + " must not be negative");
            return null;
        }
        if (value.compareTo(MAX_AMOUNT) > 0) {
            errors.put(field, label + " is too large");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 4) {
            errors.put(field, label + " may have at most 4 decimal places");
            return null;
        }
        return value.setScale(4, RoundingMode.UNNECESSARY);
    }

    /** Hours, days or months: not negative, at most two decimals, fits NUMERIC(12,2). */
    private static BigDecimal quantity(BigDecimal value, String field, String label, Map<String, String> errors) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            errors.put(field, label + " must not be negative");
            return null;
        }
        if (value.compareTo(MAX_QUANTITY) > 0) {
            errors.put(field, label + " is too large");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " may have at most 2 decimal places");
            return null;
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    /** An amount for the API: two decimals. */
    static BigDecimal amount(BigDecimal value) {
        return value == null ? null : value.setScale(Money.MONETARY_SCALE, RoundingMode.HALF_UP);
    }

    private static String words(PayeeBillStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }

    // ── rows

    private void lock(UUID tenantId, UUID payeeId) {
        if (payeeId == null) {
            throw new PayeeValidationException(Map.of(PAYEE, "The payee is required"));
        }
        locks.lock(tenantId, payeeId).orElseThrow(() -> new PayeeNotFoundException("No payee " + payeeId));
    }

    private PayeeBill bill(UUID tenantId, UUID billId) {
        if (billId == null) {
            throw new PayeeNotFoundException("A bill is required");
        }
        return bills.findByIdAndTenantId(billId, tenantId)
                .orElseThrow(() -> new PayeeNotFoundException("No bill " + billId));
    }

    /**
     * Locks the bill's payee, then loads the bill for the first time with its row lock. Never load the bill before the
     * payee lock: the persistence context would hand back that stale copy, so a second approve or cancel that waited
     * on the lock would still see {@code DRAFT}.
     */
    private PayeeBill lockedForWrite(UUID tenantId, UUID billId) {
        if (billId == null) {
            throw new PayeeNotFoundException("A bill is required");
        }
        UUID payeeId = bills.findPayeeIdByIdAndTenantId(billId, tenantId)
                .orElseThrow(() -> new PayeeNotFoundException("No bill " + billId));
        lock(tenantId, payeeId);
        return lockedBill(tenantId, billId);
    }

    private PayeeBill lockedBill(UUID tenantId, UUID billId) {
        return bills.lockByIdAndTenantId(billId, tenantId)
                .orElseThrow(() -> new PayeeNotFoundException("No bill " + billId));
    }

    private Map<UUID, String> payeeNames() {
        Map<UUID, String> names = new HashMap<>();
        for (PayeeResponse p : payees.list(PayeeFilter.all())) {
            names.put(p.id(), p.name());
        }
        return names;
    }

    private static String name(PayeeTdsProfile profile) {
        return profile.name();
    }

    private PayeeBillResponse response(UUID tenantId, PayeeBill bill) {
        String name;
        try {
            name = payees.tdsProfile(bill.getPayeeId()).name();
        } catch (PayeeNotFoundException e) {
            name = null;
        }
        Map<UUID, String> names = new HashMap<>();
        names.put(bill.getPayeeId(), name);
        return responses(tenantId, List.of(bill), names).get(0);
    }

    private List<PayeeBillResponse> responses(UUID tenantId, List<PayeeBill> rows, Map<UUID, String> names) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = rows.stream().map(PayeeBill::getId).toList();
        Map<UUID, List<PayeeBillLineResponse>> linesOf = new HashMap<>();
        for (PayeeBillLine l : lines.findByTenantIdAndBillIdInOrderByLineNo(tenantId, ids)) {
            linesOf.computeIfAbsent(l.getBillId(), k -> new ArrayList<>()).add(PayeeBillLineResponse.of(l));
        }
        Map<UUID, List<PayeeTdsLedgerRow>> rowsOf = new HashMap<>();
        for (PayeeTdsLedgerRow d : ledgerRows.map(
                tenantId, ledger.findByTenantIdAndBillIdInAndCancelledAtIsNullOrderByCreatedAt(tenantId, ids), names)) {
            rowsOf.computeIfAbsent(d.billId(), k -> new ArrayList<>()).add(d);
        }
        Map<String, String> kindNames = new HashMap<>();
        for (TdsPaymentKind k : kinds.findAll()) {
            kindNames.put(k.getCode(), k.getName());
        }
        return rows.stream()
                .map(b -> new PayeeBillResponse(
                        b.getId(),
                        b.getPayeeId(),
                        names.get(b.getPayeeId()),
                        b.getKindCode(),
                        kindNames.getOrDefault(b.getKindCode(), b.getKindCode()),
                        b.getSource(),
                        b.getInvoiceNumber(),
                        b.getCreditDate(),
                        b.getFinancialYear(),
                        TdsQuarter.of(b.getCreditDate()).quarter(),
                        b.getDescription(),
                        amount(b.getTaxableAmount()),
                        amount(b.getGstAmount()),
                        b.isGstShownSeparately(),
                        amount(b.getTaxableAmount().add(b.getGstAmount())),
                        amount(b.getTdsBase()),
                        amount(b.getTdsAmount()),
                        b.isTdsApplied(),
                        b.getCaughtUpByBillId(),
                        amount(b.getRecoveryApplied()),
                        amount(b.getRecoveryCarried()),
                        amount(b.getNetPayable()),
                        b.getStatus(),
                        b.getApprovedBy(),
                        b.getApprovedAt(),
                        b.getPaidOn(),
                        b.getPaymentMode(),
                        b.getPaymentReference(),
                        b.getCancelledBy(),
                        b.getCancelledAt(),
                        b.getCancelledReason(),
                        b.getPeriodFrom(),
                        b.getPeriodTo(),
                        b.getQuantity(),
                        b.getUnit(),
                        b.getRate(),
                        List.copyOf(linesOf.getOrDefault(b.getId(), List.of())),
                        List.copyOf(rowsOf.getOrDefault(b.getId(), List.of())),
                        b.getCreatedAt(),
                        b.getUpdatedAt()))
                .toList();
    }

    // ── who (as PayeeServiceImpl)

    private static String actorLabel() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return "system";
        }
        String subject = auth.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : null;
        if (subject == null || subject.isBlank()) {
            subject = auth.getName();
        }
        if (subject == null || subject.isBlank()) {
            return "system";
        }
        return subject.length() > 100 ? subject.substring(0, 100) : subject;
    }
}
