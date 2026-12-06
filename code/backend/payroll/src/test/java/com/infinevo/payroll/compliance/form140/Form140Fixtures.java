package com.infinevo.payroll.compliance.form140;

import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeBillSource;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerSource;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Ledger rows and preview rows for the W-125.10 unit tests. */
final class Form140Fixtures {

    private Form140Fixtures() {}

    static PayeeTdsLedgerRow ledgerRow(
            String payee,
            String kind,
            LocalDate on,
            String amount,
            String rate,
            String tds,
            PayeeTdsRateReason reason,
            String pan) {
        return ledgerRow(
                UUID.randomUUID(), payee, kind, on, amount, rate, tds, reason, pan, null, PayeeTdsLedgerSource.BILL);
    }

    @SuppressWarnings("java:S107")
    static PayeeTdsLedgerRow ledgerRow(
            UUID payeeId,
            String payee,
            String kind,
            LocalDate on,
            String amount,
            String rate,
            String tds,
            PayeeTdsRateReason reason,
            String pan,
            UUID supersededBy,
            PayeeTdsLedgerSource source) {
        PanStatus status = pan == null
                ? PanStatus.MISSING
                : reason == PayeeTdsRateReason.NO_PAN ? PanStatus.INOPERATIVE : PanStatus.VALID;
        UUID bill = UUID.randomUUID();
        return new PayeeTdsLedgerRow(
                UUID.randomUUID(),
                bill,
                bill,
                payeeId,
                payee,
                kind,
                kind.equals("PROFESSIONAL_FEES") ? "Professional fees" : "Contractor",
                "2026-2027",
                "Q3",
                on,
                PayeeTdsLedgerRow.depositDueDate(on),
                new BigDecimal(amount).setScale(2),
                new BigDecimal(rate).setScale(2),
                new BigDecimal(tds).setScale(2),
                reason,
                reason == PayeeTdsRateReason.CERTIFICATE ? UUID.randomUUID() : null,
                reason == PayeeTdsRateReason.CERTIFICATE ? "LDC0001234" : null,
                pan,
                status,
                false,
                supersededBy,
                source,
                PayeeBillSource.FIXED_FEE,
                "INV-" + payee.charAt(0));
    }

    static Form140PreviewResponse preview(List<Form140PreviewResponse.Row> rows) {
        return new Form140PreviewResponse(
                "140",
                "2026-2027",
                "Q3",
                "BLRA12345B",
                "AAACA1234A",
                "Acme",
                List.of(),
                rows,
                new Form140PreviewResponse.Totals(
                        rows.size(),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        0,
                        BigDecimal.ZERO),
                false,
                null,
                null,
                List.of(Form140StatementServiceImpl.LAYOUT_NOT_PUBLISHED));
    }
}
