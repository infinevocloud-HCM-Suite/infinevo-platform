package com.infinevo.payroll.compliance.form131;

import com.infinevo.core.tenant.TenantBranding;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.core.tenant.TenantProfileService;
import com.infinevo.payroll.challan.PayeeAllocationService;
import com.infinevo.payroll.challan.PayeeDeductionChallan;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.challan.TdsReturnResponse;
import com.infinevo.payroll.form16.DeductorDetails;
import com.infinevo.payroll.form16.exception.DeductorNotSetException;
import com.infinevo.payroll.payee.PayeeFilter;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.taxdeductor.TaxDeductorResponse;
import com.infinevo.payroll.taxdeductor.TaxDeductorService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production {@link Form131Service} (W-125.11 §4). The deductor and company name are read as Form 16 reads them
 * ({@code Form16ServiceImpl.java:122-138}); the rows from W-125.7's ledger, the challans and the filed return through
 * W-125.10's {@link PayeeAllocationService}, so Form 131 shows the same rows as Form 140. Every read is of the bound
 * tenant: another tenant's payee is not found.
 */
@Service
@Transactional(readOnly = true)
public class Form131ServiceImpl implements Form131Service {

    /** Form 131 replaces 16A from tax year 2026-27 (Income-tax Act 2025), as Form 140 replaces 26Q. */
    static final int FIRST_FORM_131_YEAR = 2026;

    private final TaxDeductorService taxDeductorService;
    private final TenantProfileService tenantProfileService;
    private final PayeeService payeeService;
    private final PayeeTdsLedgerQuery ledger;
    private final PayeeAllocationService allocations;
    private final TenantClock tenantClock;

    public Form131ServiceImpl(
            TaxDeductorService taxDeductorService,
            TenantProfileService tenantProfileService,
            PayeeService payeeService,
            PayeeTdsLedgerQuery ledger,
            PayeeAllocationService allocations,
            TenantClock tenantClock) {
        this.taxDeductorService = Objects.requireNonNull(taxDeductorService, "taxDeductorService must not be null");
        this.tenantProfileService =
                Objects.requireNonNull(tenantProfileService, "tenantProfileService must not be null");
        this.payeeService = Objects.requireNonNull(payeeService, "payeeService must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.allocations = Objects.requireNonNull(allocations, "allocations must not be null");
        this.tenantClock = Objects.requireNonNull(tenantClock, "tenantClock must not be null");
    }

    @Override
    public Form131PayeeList payees(String financialYear, String quarter) {
        return payees(quarter(financialYear, quarter));
    }

    @Override
    public Form131PayeeList currentQuarterPayees() {
        TdsQuarter today = TdsQuarter.of(tenantClock.today());
        return payees(today.financialYear().label(), today.quarter());
    }

    private Form131PayeeList payees(TdsQuarter q) {
        String fy = q.financialYear().label();
        List<PayeeTdsLedgerRow> all = ledger.rows(fy, q.quarter()).stream()
                .filter(PayeeAllocationService::reportable)
                .toList();
        Map<UUID, List<PayeeTdsLedgerRow>> byPayee = all.stream()
                .collect(Collectors.groupingBy(PayeeTdsLedgerRow::payeeId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, List<PayeeDeductionChallan>> challans = all.isEmpty()
                ? Map.of()
                : allocations.challansByDeduction(
                        all.stream().map(PayeeTdsLedgerRow::id).toList());
        Optional<TdsReturnResponse> filed = allocations.filedReturn(fy, q.quarter());
        Map<UUID, PayeeResponse> known = byPayee.isEmpty()
                ? Map.of()
                : payeeService.list(PayeeFilter.all()).stream()
                        .collect(Collectors.toMap(PayeeResponse::id, Function.identity(), (a, b) -> a));

        List<Form131PayeeList.Payee> lines = new ArrayList<>();
        for (Map.Entry<UUID, List<PayeeTdsLedgerRow>> e : byPayee.entrySet()) {
            List<PayeeTdsLedgerRow> rows = Form131Assembler.payeeRows(e.getValue(), e.getKey());
            Form131Assembler.Totals t = Form131Assembler.totals(q, rows, challans, filed);
            if (t.tdsDeducted().signum() == 0) {
                continue; // below-threshold rows only: no TDS, no certificate
            }
            PayeeResponse p = known.get(e.getKey());
            PayeeTdsLedgerRow first = rows.get(0);
            // The PAN status as recorded on the quarter's latest deduction, never the payee's current one.
            lines.add(new Form131PayeeList.Payee(
                    e.getKey(),
                    p != null && p.name() != null ? p.name() : first.payeeName(),
                    Form131Assembler.latest(rows).panStatus(),
                    t.deductions(),
                    t.amountPaid(),
                    t.tdsDeducted(),
                    t.tdsDeposited(),
                    t.notCovered(),
                    t.isFinal()));
        }
        lines.sort(Comparator.comparing(Form131PayeeList.Payee::name, Comparator.nullsLast(String::compareTo)));
        return new Form131PayeeList(
                fy,
                q.quarter(),
                Form131Assembler.dueDate(q),
                filed.isPresent(),
                filed.map(TdsReturnResponse::tokenNumber).orElse(null),
                filed.map(TdsReturnResponse::filedOn).orElse(null),
                taxDeductorService.current().isPresent(),
                lines);
    }

    @Override
    public Form131Statement statement(String financialYear, String quarter, UUID payeeId) {
        Objects.requireNonNull(payeeId, "payeeId must not be null");
        TdsQuarter q = quarter(financialYear, quarter);

        // As Form 16 (Form16ServiceImpl.java:122-138): no deductor is refused; the deductor is the tenant, by name.
        TaxDeductorResponse d = taxDeductorService.current().orElseThrow(DeductorNotSetException::new);
        String deductorName = tenantProfileService
                .branding()
                .map(TenantBranding::name)
                .filter(Objects::nonNull)
                .orElse("");
        DeductorDetails deductor = new DeductorDetails(
                deductorName,
                d.tan(),
                d.pan(),
                d.tdsCircle(),
                d.signatoryName(),
                d.signatoryParentName(),
                d.signatoryDesignation());

        PayeeResponse p = payeeService.get(payeeId); // PayeeNotFoundException for another tenant's or no payee
        Form131Assembler.PayeeFacts payee = new Form131Assembler.PayeeFacts(
                p.id(), p.name(), p.pan(), p.panStatus(), p.address(), p.defaultKindName());

        String fy = q.financialYear().label();
        List<PayeeTdsLedgerRow> rows = Form131Assembler.payeeRows(ledger.rows(fy, q.quarter()), payeeId);
        Map<UUID, List<PayeeDeductionChallan>> challans = rows.isEmpty()
                ? Map.of()
                : allocations.challansByDeduction(
                        rows.stream().map(PayeeTdsLedgerRow::id).toList());
        Optional<TdsReturnResponse> filed = allocations.filedReturn(fy, q.quarter());
        return Form131Assembler.statement(q, deductor, payee, rows, challans, filed, Instant.now());
    }

    static TdsQuarter quarter(String financialYear, String quarter) {
        TdsQuarter q;
        try {
            q = TdsQuarter.parse(financialYear, quarter);
        } catch (IllegalArgumentException e) {
            throw new Form131ValidationException(e.getMessage());
        }
        if (q.financialYear().startYear() < FIRST_FORM_131_YEAR) {
            throw new Form131ValidationException("Form 131 is the TDS certificate from tax year 2026-27 onwards. For "
                    + q.financialYear().label() + " the certificate was Form 16A, issued from TRACES");
        }
        return q;
    }
}
