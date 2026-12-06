package com.infinevo.payroll.compliance.form140;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * The Form 140 statement as RFC 4180 CSV (W-125.10 §2 row 9), one line per preview row, grouped by challan. Amounts are
 * excluding GST. The payment code column stays empty until the Form 140 codes are confirmed; the old section is for
 * reference only. A cell that a spreadsheet would read as a formula is prefixed with an apostrophe.
 */
public final class Form140CsvFormatter {

    static final String HEADER = "Challan No in Statement,BSR Code,Challan Serial No,Challan Date,Minor Head,"
            + "Name of Payee,PAN of Payee,Payment Kind,Old Section (reference),Form 140 Payment Code,Bill No,"
            + "Date of Payment or Credit,Amount Paid or Credited (excl. GST),Rate %,TDS Deducted,TDS Deposited,"
            + "Reason,Lower-deduction Certificate No";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private Form140CsvFormatter() {}

    public static byte[] format(Form140PreviewResponse preview) {
        StringBuilder sb = new StringBuilder(HEADER).append("\r\n");
        for (Form140PreviewResponse.Row r : preview.rows()) {
            sb.append(r.challanSerial() == 0 ? "\"\"" : escape(Integer.toString(r.challanSerial())))
                    .append(',');
            sb.append(escape(r.bsrCode())).append(',');
            sb.append(escape(r.challanSerialNo())).append(',');
            sb.append(escape(date(r.challanDate()))).append(',');
            sb.append(escape(r.challanId() == null ? "" : r.challanMinorHead())).append(',');
            sb.append(escape(r.payeeName())).append(',');
            sb.append(escape(r.pan())).append(',');
            sb.append(escape(r.kindName())).append(',');
            sb.append(escape(r.oldSection())).append(',');
            sb.append(escape(r.paymentCode())).append(',');
            sb.append(escape(r.invoiceNumber())).append(',');
            sb.append(escape(date(r.deductionDate()))).append(',');
            sb.append(amount(r.amountPaid())).append(',');
            sb.append(
                            r.ratePercent() == null
                                    ? ""
                                    : r.ratePercent()
                                            .setScale(2, RoundingMode.HALF_UP)
                                            .toPlainString())
                    .append(',');
            sb.append(amount(r.tdsDeducted())).append(',');
            sb.append(amount(r.tdsDeposited())).append(',');
            sb.append(escape(r.reason())).append(',');
            sb.append(escape(r.certificateNumber()));
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String date(LocalDate d) {
        return d == null ? "" : d.format(DATE);
    }

    private static String amount(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v)
                .setScale(2, RoundingMode.HALF_UP)
                .toPlainString();
    }

    static String escape(String value) {
        if (value == null) {
            return "\"\"";
        }
        String v = value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }
}
