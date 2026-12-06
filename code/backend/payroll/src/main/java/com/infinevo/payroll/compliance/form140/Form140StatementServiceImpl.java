package com.infinevo.payroll.compliance.form140;

import com.infinevo.payroll.challan.PayeeAllocationService;
import com.infinevo.payroll.challan.TdsChallan;
import com.infinevo.payroll.challan.TdsChallanPayeeAllocation;
import com.infinevo.payroll.challan.TdsChallanPayeeAllocationRepository;
import com.infinevo.payroll.challan.TdsChallanRepository;
import com.infinevo.payroll.challan.TdsForm;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.challan.TdsReturn;
import com.infinevo.payroll.challan.TdsReturnRepository;
import com.infinevo.payroll.compliance.form24q.Form138Deductor;
import com.infinevo.payroll.compliance.form24q.Form138DeductorResolver;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production {@link Form140StatementService} (W-125.10). Built as Form 138's Annexure I
 * ({@code compliance/form24q/Form24QAnnexure1ServiceImpl}): one row per deduction and covering challan, the amount paid
 * split in proportion to each challan's share, what no challan covers its own row deposited 0. Rows come from W-125.7's
 * deduction ledger: a deduction is in the quarter of its deduction date; {@code OPENING} rows and below-threshold rows
 * replaced by a catch-up are not reported ({@link PayeeAllocationService#reportable}).
 */
@Service
@Transactional(readOnly = true)
public class Form140StatementServiceImpl implements Form140StatementService {

    /** Form 140 replaces 26Q from tax year 2026-27 (Income-tax Act 2025). */
    static final int FIRST_FORM_140_YEAR = 2026;

    static final String NO_PAN = "PANNOTAVBL";

    /** Always in the problems list until Protean publishes the layout (W-125.10 §2 row 8). */
    static final String LAYOUT_NOT_PUBLISHED = "Protean has not yet published the Form 140 file layout; the portal file"
            + " will be made when it is. Use the statement CSV until then";

    private final Form138DeductorResolver deductorResolver;
    private final TdsChallanRepository challanRepository;
    private final TdsChallanPayeeAllocationRepository allocationRepository;
    private final TdsReturnRepository returnRepository;
    private final PayeeTdsLedgerQuery ledger;

    public Form140StatementServiceImpl(
            Form138DeductorResolver deductorResolver,
            TdsChallanRepository challanRepository,
            TdsChallanPayeeAllocationRepository allocationRepository,
            TdsReturnRepository returnRepository,
            PayeeTdsLedgerQuery ledger) {
        this.deductorResolver = Objects.requireNonNull(deductorResolver, "deductorResolver must not be null");
        this.challanRepository = Objects.requireNonNull(challanRepository, "challanRepository must not be null");
        this.allocationRepository =
                Objects.requireNonNull(allocationRepository, "allocationRepository must not be null");
        this.returnRepository = Objects.requireNonNull(returnRepository, "returnRepository must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
    }

    @Override
    public Form140PreviewResponse preview(String financialYear, String quarter) {
        UUID tenantId = TenantContext.require();
        TdsQuarter q = quarter(financialYear, quarter);
        String fy = q.financialYear().label();

        List<TdsChallan> challans =
                challanRepository.findByTenantIdAndFormAndFinancialYearAndQuarterOrderByTenderDateAsc(
                        tenantId, TdsForm.F140, fy, q.quarter());
        Map<UUID, Integer> serialOf = new HashMap<>();
        Map<UUID, TdsChallan> challanById = new HashMap<>();
        for (TdsChallan c : challans) {
            serialOf.put(c.getId(), serialOf.size() + 1);
            challanById.put(c.getId(), c);
        }
        List<TdsChallanPayeeAllocation> allocations = challans.isEmpty()
                ? List.of()
                : allocationRepository.findByTenantIdAndChallanIdIn(tenantId, challanById.keySet());

        List<PayeeTdsLedgerRow> deductions = ledger.rows(fy, q.quarter()).stream()
                .filter(PayeeAllocationService::reportable)
                .toList();
        Set<UUID> reported = deductions.stream().map(PayeeTdsLedgerRow::id).collect(Collectors.toSet());
        Map<UUID, List<TdsChallanPayeeAllocation>> sharesOf = new HashMap<>();
        boolean strayAllocation = false;
        for (TdsChallanPayeeAllocation a : allocations) {
            if (reported.contains(a.getDeductionId())) {
                sharesOf.computeIfAbsent(a.getDeductionId(), k -> new ArrayList<>())
                        .add(a);
            } else {
                // Its bill was cancelled since, or the row is not reported: the challan pays for nothing here.
                strayAllocation = true;
            }
        }

        List<Form140PreviewResponse.Row> rows = new ArrayList<>();
        BigDecimal amountPaid = BigDecimal.ZERO;
        BigDecimal deducted = BigDecimal.ZERO;
        BigDecimal covered = BigDecimal.ZERO;
        BigDecimal notCovered = BigDecimal.ZERO;
        boolean overCovered = strayAllocation;
        Set<UUID> bills = new HashSet<>();
        Set<UUID> payeesWithoutPan = new HashSet<>();
        for (PayeeTdsLedgerRow d : deductions) {
            BigDecimal tds = money(d.tdsAmount());
            BigDecimal amount = money(d.amount());
            amountPaid = amountPaid.add(amount);
            deducted = deducted.add(tds);
            bills.add(d.taxedBillId());
            if (d.panStatus() == PanStatus.MISSING) {
                payeesWithoutPan.add(d.payeeId());
            }
            List<TdsChallanPayeeAllocation> shares = sharesOf.getOrDefault(d.id(), List.of()).stream()
                    .sorted(Comparator.comparing(a -> serialOf.getOrDefault(a.getChallanId(), 0)))
                    .toList();
            BigDecimal sharedOut =
                    shares.stream().map(TdsChallanPayeeAllocation::total).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal uncovered = tds.subtract(sharedOut);
            if (uncovered.signum() < 0) {
                overCovered = true;
            }
            boolean ownRow = uncovered.signum() > 0 || shares.isEmpty();
            int rowsHere = shares.size() + (ownRow ? 1 : 0);
            int index = 0;
            BigDecimal amountLeft = amount;
            for (TdsChallanPayeeAllocation share : shares) {
                index++;
                BigDecimal part = money(share.total());
                BigDecimal amountShare = index == rowsHere || tds.signum() == 0
                        ? amountLeft
                        : amount.multiply(part).divide(tds, 2, RoundingMode.HALF_UP);
                amountLeft = amountLeft.subtract(amountShare);
                covered = covered.add(part);
                TdsChallan c = challanById.get(share.getChallanId());
                rows.add(row(d, amountShare, part, part, c, serialOf.get(c.getId())));
            }
            if (ownRow) {
                BigDecimal left = uncovered.max(BigDecimal.ZERO);
                notCovered = notCovered.add(left);
                rows.add(row(d, amountLeft, left, money(BigDecimal.ZERO), null, 0));
            }
        }
        rows.sort(Comparator.comparingInt((Form140PreviewResponse.Row r) ->
                        r.challanSerial() == 0 ? Integer.MAX_VALUE : r.challanSerial())
                .thenComparing(Form140PreviewResponse.Row::deductionDate)
                .thenComparing(Form140PreviewResponse.Row::payeeName, Comparator.nullsLast(String::compareTo)));

        Map<UUID, Long> perChallan = rows.stream()
                .filter(r -> r.challanId() != null)
                .collect(Collectors.groupingBy(Form140PreviewResponse.Row::challanId, Collectors.counting()));
        Map<UUID, BigDecimal> allocatedPer = new HashMap<>();
        allocations.forEach(a -> allocatedPer.merge(a.getChallanId(), a.total(), BigDecimal::add));
        List<Form140PreviewResponse.Challan> challanRecords = new ArrayList<>();
        BigDecimal challanTotal = BigDecimal.ZERO;
        for (TdsChallan c : challans) {
            challanTotal = challanTotal.add(c.getTotalAmount());
            challanRecords.add(new Form140PreviewResponse.Challan(
                    c.getId(),
                    serialOf.get(c.getId()),
                    c.getBsrCode(),
                    c.getChallanSerialNo(),
                    c.getTenderDate(),
                    c.getMinorHead(),
                    money(c.getTaxAmount()),
                    money(c.getSurchargeAmount()),
                    money(c.getCessAmount()),
                    money(c.getInterestAmount()),
                    money(c.getFeePenaltyAmount()),
                    money(c.getTotalAmount()),
                    money(allocatedPer.getOrDefault(c.getId(), BigDecimal.ZERO)),
                    perChallan.getOrDefault(c.getId(), 0L).intValue()));
        }

        Form138DeductorResolver.Resolution resolution = deductorResolver.resolve();
        Form138Deductor deductor = resolution.deductor();
        Optional<TdsReturn> filed = returnRepository.findByTenantIdAndFormAndFinancialYearAndQuarter(
                tenantId, TdsForm.F140, fy, q.quarter());

        List<String> problems = new ArrayList<>();
        problems.add(LAYOUT_NOT_PUBLISHED);
        problems.addAll(resolution.missing().stream().map(m -> "Fill in: " + m).toList());
        if (deductions.isEmpty()) {
            problems.add("No payee bill was approved in this quarter; a regular statement needs at least one");
        }
        if (challans.isEmpty() && deducted.signum() > 0) {
            problems.add("Record the quarter's Form 140 TDS challans");
        }
        if (notCovered.signum() > 0) {
            problems.add("Allocate the remaining " + notCovered.toPlainString()
                    + " of TDS to challans: every payee's TDS must be covered by a Form 140 challan");
        }
        if (overCovered) {
            problems.add("Some payee's TDS is covered by more than was deducted, or a challan covers a cancelled"
                    + " bill; check the challan allocations");
        }
        String previousMissing = previousQuarterNotFiled(tenantId, q);
        if (previousMissing != null) {
            problems.add("Mark Form 140 " + previousMissing + " filed with its token number, so this statement can"
                    + " quote the previous Form 140 statement");
        }

        return new Form140PreviewResponse(
                TdsForm.F140.code(),
                fy,
                q.quarter(),
                deductor == null ? null : deductor.tan(),
                deductor == null ? null : deductor.pan(),
                deductor == null ? "" : deductor.name(),
                challanRecords,
                rows,
                new Form140PreviewResponse.Totals(
                        bills.size(),
                        money(amountPaid),
                        money(deducted),
                        money(covered),
                        money(notCovered),
                        payeesWithoutPan.size(),
                        money(challanTotal)),
                filed.isPresent(),
                filed.map(TdsReturn::getTokenNumber).orElse(null),
                filed.map(TdsReturn::getFiledOn).orElse(null),
                problems);
    }

    @Override
    public byte[] export(String financialYear, String quarter, String format) {
        String f = format == null ? "CSV" : format.trim().toUpperCase(Locale.ROOT);
        if (!"CSV".equals(f) && !"TXT".equals(f)) {
            throw new Form140ValidationException("Unsupported export format: " + format + " (expected CSV or TXT)");
        }
        Form140PreviewResponse preview = preview(financialYear, quarter);
        if ("TXT".equals(f)) {
            // The layout line is always there until Protean publishes the layout, so this always refuses for now.
            throw new Form140ValidationException(
                    "The portal file cannot be made yet: " + String.join("; ", preview.portalFileProblems()));
        }
        return Form140CsvFormatter.format(preview);
    }

    /** The quarter before (across the year end), or null when it is marked filed or before Form 140 began. */
    String previousQuarterNotFiled(UUID tenantId, TdsQuarter quarter) {
        int start = quarter.financialYear().startYear();
        if (start == FIRST_FORM_140_YEAR && "Q1".equals(quarter.quarter())) {
            return null;
        }
        String fy;
        String q;
        if ("Q1".equals(quarter.quarter())) {
            fy = (start - 1) + "-" + start;
            q = "Q4";
        } else {
            fy = quarter.financialYear().label();
            q = "Q" + (Integer.parseInt(quarter.quarter().substring(1)) - 1);
        }
        return returnRepository.existsByTenantIdAndFormAndFinancialYearAndQuarter(tenantId, TdsForm.F140, fy, q)
                ? null
                : q + " " + fy;
    }

    private static Form140PreviewResponse.Row row(
            PayeeTdsLedgerRow d,
            BigDecimal amountPaid,
            BigDecimal tdsDeducted,
            BigDecimal tdsDeposited,
            TdsChallan challan,
            int challanSerial) {
        String pan = d.panStatus() == PanStatus.MISSING
                        || d.panSnapshot() == null
                        || d.panSnapshot().isBlank()
                ? NO_PAN
                : d.panSnapshot();
        return new Form140PreviewResponse.Row(
                d.id(),
                d.taxedBillId(),
                d.invoiceNumber(),
                d.payeeId(),
                d.payeeName(),
                pan,
                d.panStatus(),
                d.kindCode(),
                d.kindName(),
                Form140PaymentCodes.oldSection(d.kindCode()),
                Form140PaymentCodes.paymentCode(d.kindCode()),
                d.deductionDate(),
                money(amountPaid),
                d.ratePercent(),
                money(tdsDeducted),
                money(tdsDeposited),
                d.rateReason(),
                reason(d),
                d.certificateNumber(),
                d.catchUp(),
                challan == null ? null : challan.getId(),
                challanSerial,
                challan == null ? null : challan.getBsrCode(),
                challan == null ? null : challan.getChallanSerialNo(),
                challan == null ? null : challan.getTenderDate(),
                challan == null ? null : challan.getMinorHead());
    }

    /** The rate's reason in words (W-125.10 §2 row 6). */
    public static String reason(PayeeTdsLedgerRow d) {
        String rate = d.ratePercent() == null
                ? ""
                : d.ratePercent().stripTrailingZeros().toPlainString() + "%";
        PayeeTdsRateReason why = d.rateReason();
        String words =
                switch (why == null ? PayeeTdsRateReason.COMPANY : why) {
                    case NO_PAN -> "No valid PAN: higher rate " + rate;
                    case CERTIFICATE ->
                        "Lower-deduction certificate "
                                + (d.certificateNumber() == null ? "" : d.certificateNumber() + " ")
                                + "at " + rate;
                    case BELOW_THRESHOLD -> "Below threshold: no TDS";
                    case PAYEE -> "Payee's own rate " + rate;
                    case COMPANY -> "Company rate " + rate;
                };
        return d.catchUp() ? words + "; catch-up of an earlier bill below the threshold" : words;
    }

    private static TdsQuarter quarter(String financialYear, String quarter) {
        TdsQuarter q;
        try {
            q = TdsQuarter.parse(financialYear, quarter);
        } catch (IllegalArgumentException e) {
            throw new Form140ValidationException(e.getMessage());
        }
        if (q.financialYear().startYear() < FIRST_FORM_140_YEAR) {
            throw new Form140ValidationException("Form 140 is the return from tax year 2026-27 onwards. For "
                    + q.financialYear().label() + " consultant and contractor TDS was filed in Form 26Q");
        }
        return q;
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }
}
