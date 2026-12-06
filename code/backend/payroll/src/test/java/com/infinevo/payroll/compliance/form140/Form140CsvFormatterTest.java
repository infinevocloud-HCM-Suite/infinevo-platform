package com.infinevo.payroll.compliance.form140;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.10 §8: the statement CSV. */
class Form140CsvFormatterTest {

    @SuppressWarnings("java:S107")
    private static Form140PreviewResponse.Row row(
            String payee,
            String pan,
            PanStatus status,
            String kind,
            String amount,
            String rate,
            String tds,
            String deposited,
            PayeeTdsRateReason reason,
            String reasonWords,
            String certificate,
            int challanSerial) {
        return row(
                payee,
                pan,
                status,
                kind,
                amount,
                rate,
                tds,
                deposited,
                reason,
                reasonWords,
                certificate,
                challanSerial,
                challanSerial > 0 ? "200" : null);
    }

    @SuppressWarnings("java:S107")
    private static Form140PreviewResponse.Row row(
            String payee,
            String pan,
            PanStatus status,
            String kind,
            String amount,
            String rate,
            String tds,
            String deposited,
            PayeeTdsRateReason reason,
            String reasonWords,
            String certificate,
            int challanSerial,
            String minorHead) {
        boolean covered = challanSerial > 0;
        return new Form140PreviewResponse.Row(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "INV-1",
                UUID.randomUUID(),
                payee,
                pan,
                status,
                kind,
                "Kind " + kind,
                Form140PaymentCodes.oldSection(kind),
                Form140PaymentCodes.paymentCode(kind),
                LocalDate.of(2026, 10, 5),
                new BigDecimal(amount),
                new BigDecimal(rate),
                new BigDecimal(tds),
                new BigDecimal(deposited),
                reason,
                reasonWords,
                certificate,
                false,
                covered ? UUID.randomUUID() : null,
                challanSerial,
                covered ? "0510304" : null,
                covered ? "12" : null,
                covered ? LocalDate.of(2026, 11, 7) : null,
                minorHead);
    }

    private static List<String> lines(Form140PreviewResponse p) {
        return List.of(new String(Form140CsvFormatter.format(p), StandardCharsets.UTF_8).split("\r\n"));
    }

    @Test
    @DisplayName("header, then one line per row with 18 columns; amounts are excluding GST")
    void columns() {
        List<String> out = lines(Form140Fixtures.preview(List.of(row(
                "Asha Rao",
                "ABCPK1234L",
                PanStatus.VALID,
                "PROFESSIONAL_FEES",
                "60000",
                "10",
                "6000",
                "6000",
                PayeeTdsRateReason.COMPANY,
                "Company rate 10%",
                null,
                1))));

        assertThat(out.get(0)).isEqualTo(Form140CsvFormatter.HEADER);
        assertThat(out.get(0).split(",")).hasSize(18);
        assertThat(out).hasSize(2);
        assertThat(out.get(1))
                .isEqualTo("\"1\",\"0510304\",\"12\",\"2026-11-07\",\"200\",\"Asha Rao\",\"ABCPK1234L\","
                        + "\"Kind PROFESSIONAL_FEES\",\"194J(b)\",\"\",\"INV-1\",\"2026-10-05\",60000.00,10.00,"
                        + "6000.00,6000.00,\"Company rate 10%\",\"\"");
    }

    @Test
    @DisplayName("the minor head is the covering challan's as stored, not a constant 200")
    void minorHeadAsStored() {
        List<String> out = lines(Form140Fixtures.preview(List.of(row(
                "Asha Rao",
                "ABCPK1234L",
                PanStatus.VALID,
                "PROFESSIONAL_FEES",
                "60000",
                "10",
                "6000",
                "6000",
                PayeeTdsRateReason.COMPANY,
                "Company rate 10%",
                null,
                1,
                "400"))));

        assertThat(out.get(1)).startsWith("\"1\",\"0510304\",\"12\",\"2026-11-07\",\"400\",\"Asha Rao\"");
    }

    @Test
    @DisplayName("a no-PAN row shows PANNOTAVBL and the higher rate; uncovered, it has no challan and deposits 0")
    void noPanRow() {
        List<String> out = lines(Form140Fixtures.preview(List.of(row(
                "Ravi",
                "PANNOTAVBL",
                PanStatus.MISSING,
                "CONTRACTOR_INDIVIDUAL",
                "50000",
                "20",
                "10000",
                "0",
                PayeeTdsRateReason.NO_PAN,
                "No valid PAN: higher rate 20%",
                null,
                0))));

        assertThat(out.get(1))
                .startsWith("\"\",\"\",\"\",\"\",\"\",\"Ravi\",\"PANNOTAVBL\"")
                .contains("\"194C\"")
                .contains(",50000.00,20.00,10000.00,0.00,\"No valid PAN: higher rate 20%\"");
    }

    @Test
    @DisplayName("a lower-deduction row carries the certificate number; a below-threshold row shows TDS 0")
    void certificateAndBelowThreshold() {
        List<String> out = lines(Form140Fixtures.preview(List.of(
                row(
                        "Meera",
                        "ABCPM1234L",
                        PanStatus.VALID,
                        "TECHNICAL_FEES",
                        "80000",
                        "1",
                        "800",
                        "800",
                        PayeeTdsRateReason.CERTIFICATE,
                        "Lower-deduction certificate LDC0001234 at 1%",
                        "LDC0001234",
                        1),
                row(
                        "Kiran",
                        "ABCPK9999L",
                        PanStatus.VALID,
                        "CONTRACTOR_OTHER",
                        "20000",
                        "0",
                        "0",
                        "0",
                        PayeeTdsRateReason.BELOW_THRESHOLD,
                        "Below threshold: no TDS",
                        null,
                        0))));

        assertThat(out.get(1))
                .contains("\"194J(a)\"")
                .endsWith("\"Lower-deduction certificate LDC0001234 at 1%\"," + "\"LDC0001234\"");
        assertThat(out.get(2)).contains(",20000.00,0.00,0.00,0.00,\"Below threshold: no TDS\",\"\"");
    }

    @Test
    @DisplayName("a payee name that a spreadsheet would run as a formula is quoted harmless")
    void formulaGuard() {
        assertThat(Form140CsvFormatter.escape("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
        assertThat(Form140CsvFormatter.escape("Rao, Asha")).isEqualTo("\"Rao, Asha\"");
        assertThat(Form140CsvFormatter.escape(null)).isEqualTo("\"\"");
    }

    @Test
    @DisplayName("payment codes stay empty until confirmed; old sections are the four 1961-Act ones")
    void paymentCodes() {
        assertThat(Form140PaymentCodes.PAYMENT_CODE.values()).allMatch(String::isEmpty);
        assertThat(Form140PaymentCodes.oldSection("DIRECTOR_FEES")).isEqualTo("194J(ba)");
        assertThat(Form140PaymentCodes.oldSection("UNKNOWN")).isEmpty();
    }
}
