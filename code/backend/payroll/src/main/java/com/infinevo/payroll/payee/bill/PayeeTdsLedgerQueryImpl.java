package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.payee.PayeeFilter;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeTdsCertificate;
import com.infinevo.payroll.payee.PayeeTdsCertificateRepository;
import com.infinevo.payroll.tdsrate.TdsPaymentKind;
import com.infinevo.payroll.tdsrate.TdsPaymentKindRepository;
import com.infinevo.shared.tenant.TenantContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link PayeeTdsLedgerQuery} (W-125.7 §4), and the one place a ledger row is turned into
 * {@link PayeeTdsLedgerRow}: {@link PayeeBillServiceImpl} uses {@link #map} for a bill's own rows.
 */
@Service
public class PayeeTdsLedgerQueryImpl implements PayeeTdsLedgerQuery {

    private final PayeeTdsDeductionRepository ledger;
    private final PayeeBillRepository bills;
    private final PayeeService payees;
    private final PayeeTdsCertificateRepository certificates;
    private final TdsPaymentKindRepository kinds;

    public PayeeTdsLedgerQueryImpl(
            PayeeTdsDeductionRepository ledger,
            PayeeBillRepository bills,
            PayeeService payees,
            PayeeTdsCertificateRepository certificates,
            TdsPaymentKindRepository kinds) {
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.bills = Objects.requireNonNull(bills, "bills must not be null");
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.certificates = Objects.requireNonNull(certificates, "certificates must not be null");
        this.kinds = Objects.requireNonNull(kinds, "kinds must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<PayeeTdsLedgerRow> rows(String financialYear, String quarter) {
        UUID tenantId = TenantContext.require();
        List<PayeeTdsDeduction> rows;
        if (quarter == null || quarter.isBlank()) {
            String fy = TdsQuarter.parse(financialYear, "Q1").financialYear().label();
            rows = ledger.findLedgerYear(tenantId, fy);
        } else {
            TdsQuarter q = TdsQuarter.parse(financialYear, quarter);
            rows = ledger.findLedgerQuarter(tenantId, q.financialYear().label(), q.quarter());
        }
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = new HashMap<>();
        for (PayeeResponse p : payees.list(PayeeFilter.all())) {
            names.put(p.id(), p.name());
        }
        return map(tenantId, rows, names);
    }

    /** Ledger rows with the payee, kind, certificate number and taxed bill filled in. */
    List<PayeeTdsLedgerRow> map(UUID tenantId, List<PayeeTdsDeduction> rows, Map<UUID, String> payeeNames) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, String> kindNames = new HashMap<>();
        for (TdsPaymentKind k : kinds.findAll()) {
            kindNames.put(k.getCode(), k.getName());
        }
        Set<UUID> certIds = new HashSet<>();
        Set<UUID> billIds = new HashSet<>();
        for (PayeeTdsDeduction d : rows) {
            if (d.getCertificateId() != null) {
                certIds.add(d.getCertificateId());
            }
            billIds.add(d.getTaxedBillId());
        }
        Map<UUID, String> certNumbers = new HashMap<>();
        if (!certIds.isEmpty()) {
            for (PayeeTdsCertificate c : certificates.findAllById(certIds)) {
                if (tenantId.equals(c.getTenantId())) {
                    certNumbers.put(c.getId(), c.getCertificateNumber());
                }
            }
        }
        Map<UUID, PayeeBill> taxed = new HashMap<>();
        for (PayeeBill b : bills.findByTenantIdAndIdIn(tenantId, billIds)) {
            taxed.put(b.getId(), b);
        }
        return rows.stream()
                .map(d -> {
                    PayeeBill b = taxed.get(d.getTaxedBillId());
                    return new PayeeTdsLedgerRow(
                            d.getId(),
                            d.getBillId(),
                            d.getTaxedBillId(),
                            d.getPayeeId(),
                            payeeNames.get(d.getPayeeId()),
                            d.getKindCode(),
                            kindNames.getOrDefault(d.getKindCode(), d.getKindCode()),
                            d.getFinancialYear(),
                            d.getQuarter(),
                            d.getDeductionDate(),
                            PayeeTdsLedgerRow.depositDueDate(d.getDeductionDate()),
                            PayeeBillServiceImpl.amount(d.getAmount()),
                            d.getRatePercent(),
                            PayeeBillServiceImpl.amount(d.getTdsAmount()),
                            d.getRateReason(),
                            d.getCertificateId(),
                            certNumbers.get(d.getCertificateId()),
                            d.getPanSnapshot() == null
                                    ? null
                                    : d.getPanSnapshot().trim(),
                            PayeeTdsLedgerRow.panStatusOf(d),
                            d.isCatchUp(),
                            d.getSupersededBy(),
                            d.getSource(),
                            b == null ? null : b.getSource(),
                            b == null ? null : b.getInvoiceNumber());
                })
                .toList();
    }
}
