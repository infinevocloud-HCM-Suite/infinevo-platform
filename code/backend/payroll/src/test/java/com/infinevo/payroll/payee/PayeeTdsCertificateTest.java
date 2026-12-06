package com.infinevo.payroll.payee;

import static com.infinevo.payroll.payee.PayeeFixtures.TENANT;
import static com.infinevo.payroll.payee.PayeeFixtures.certificate;
import static com.infinevo.payroll.payee.PayeeFixtures.outside;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.6 §7 — lower-deduction certificates: overlap, nil rate, dates, edit while unused, retire. */
class PayeeTdsCertificateTest {

    private PayeeFixtures f;
    private PayeeServiceImpl service;
    private UUID payeeId;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        f = new PayeeFixtures();
        service = f.service;
        payeeId = service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "AAAFA1234B"))
                .id();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("an overlapping period for the same kind is refused; another kind, or the next day, is allowed")
    void overlapRefused() {
        service.addCertificate(payeeId, certificate("LDC-1", "CONTRACTOR_OTHER", "0.5", "2026-04-01", "2027-03-31"));

        assertThatThrownBy(() -> service.addCertificate(
                        payeeId, certificate("LDC-2", "CONTRACTOR_OTHER", "1", "2027-03-31", "2027-06-30")))
                .isInstanceOf(PayeeValidationException.class)
                .hasMessageContaining("LDC-1")
                .hasMessageContaining("may not overlap");
        assertThatThrownBy(() -> service.addCertificate(
                        payeeId, certificate("LDC-3", "CONTRACTOR_OTHER", "1", "2026-01-01", "2026-12-31")))
                .isInstanceOf(PayeeValidationException.class);

        assertThat(service.addCertificate(
                                payeeId, certificate("LDC-4", "PROFESSIONAL_FEES", "2", "2026-04-01", "2027-03-31"))
                        .kindName())
                .isEqualTo("Professional fees");
        assertThat(service.addCertificate(
                                payeeId, certificate("LDC-5", "CONTRACTOR_OTHER", "1", "2027-04-01", "2028-03-31"))
                        .validFrom())
                .isEqualTo(LocalDate.of(2027, 4, 1));
        assertThat(service.certificates(payeeId)).hasSize(3);
    }

    @Test
    @DisplayName("a nil rate (0%) is allowed and in force today; the amount limit is kept at four places")
    void nilRateAllowed() {
        PayeeCertificateResponse c = service.addCertificate(
                payeeId, certificate("nil-77", "CONTRACTOR_OTHER", "0", "2026-04-01", "2027-03-31"));
        assertThat(c.ratePercent()).isEqualByComparingTo("0");
        assertThat(c.certificateNumber()).isEqualTo("NIL-77");
        assertThat(c.amountLimit()).isEqualByComparingTo("500000");
        assertThat(c.inForceToday()).isTrue();
        assertThat(c.editable()).isTrue();
        assertThat(service.certificateInForce(payeeId, "CONTRACTOR_OTHER", LocalDate.of(2026, 6, 15)))
                .get()
                .extracting(PayeeCertificateResponse::certificateNumber)
                .isEqualTo("NIL-77");
        assertThat(service.certificateInForce(payeeId, "CONTRACTOR_OTHER", LocalDate.of(2027, 4, 1)))
                .isEmpty();
        assertThat(service.certificateInForce(payeeId, "PROFESSIONAL_FEES", LocalDate.of(2026, 6, 15)))
                .isEmpty();
    }

    @Test
    @DisplayName("an end date before the start is refused; missing values and a rate over 100 are named")
    void datesAndValues() {
        PayeeValidationException e =
                (PayeeValidationException) org.assertj.core.api.Assertions.catchThrowable(() -> service.addCertificate(
                        payeeId, certificate("LDC-1", "CONTRACTOR_OTHER", "1", "2026-04-01", "2026-03-31")));
        assertThat(e.getFieldErrors()).containsKey("valid_to");

        PayeeValidationException missing = (PayeeValidationException) org.assertj.core.api.Assertions.catchThrowable(
                () -> service.addCertificate(payeeId, certificate(null, "NOPE", "101", null, null)));
        assertThat(missing.getFieldErrors())
                .containsKeys("certificate_number", "kind_code", "rate_percent", "valid_from", "valid_to");

        // A single day is a valid period.
        assertThat(service.addCertificate(
                                payeeId, certificate("LDC-1", "CONTRACTOR_OTHER", "1", "2026-04-01", "2026-04-01"))
                        .validTo())
                .isEqualTo(LocalDate.of(2026, 4, 1));
    }

    @Test
    @DisplayName(
            "edit moves its own period without clashing with itself; retired: not edited, not in force, re-addable")
    void editAndRetire() {
        PayeeCertificateResponse c = service.addCertificate(
                payeeId, certificate("LDC-1", "CONTRACTOR_OTHER", "0.5", "2026-04-01", "2027-03-31"));

        PayeeCertificateResponse edited = service.updateCertificate(
                payeeId, c.id(), certificate("LDC-1", "CONTRACTOR_OTHER", "0.75", "2026-05-01", "2027-03-31"));
        assertThat(edited.ratePercent()).isEqualByComparingTo("0.75");

        PayeeCertificateResponse retired = service.retireCertificate(payeeId, c.id());
        assertThat(retired.retiredAt()).isNotNull();
        assertThat(retired.inForceToday()).isFalse();
        assertThat(retired.editable()).isFalse();
        assertThatThrownBy(() -> service.retireCertificate(payeeId, c.id())).isInstanceOf(PayeeConflictException.class);
        assertThatThrownBy(() -> service.updateCertificate(
                        payeeId, c.id(), certificate("LDC-1", "CONTRACTOR_OTHER", "1", "2026-05-01", "2027-03-31")))
                .isInstanceOf(PayeeConflictException.class);
        assertThat(service.certificateInForce(payeeId, "CONTRACTOR_OTHER", LocalDate.of(2026, 6, 15)))
                .isEmpty();

        // The retired one no longer blocks the period.
        assertThat(service.addCertificate(
                                payeeId, certificate("LDC-2", "CONTRACTOR_OTHER", "1", "2026-04-01", "2027-03-31"))
                        .certificateNumber())
                .isEqualTo("LDC-2");
        assertThatThrownBy(() -> service.retireCertificate(payeeId, UUID.randomUUID()))
                .isInstanceOf(PayeeNotFoundException.class);
    }

    @Test
    @DisplayName("a certificate a bill has used (W-125.7's usage port) cannot be edited, only retired")
    void usedNotEditable() {
        PayeeCertificateResponse c = service.addCertificate(
                payeeId, certificate("LDC-1", "CONTRACTOR_OTHER", "0.5", "2026-04-01", "2027-03-31"));
        service.setUsage((tenant, id) -> id.equals(c.id()));

        assertThat(service.certificates(payeeId))
                .singleElement()
                .extracting(PayeeCertificateResponse::editable)
                .isEqualTo(false);
        assertThatThrownBy(() -> service.updateCertificate(
                        payeeId, c.id(), certificate("LDC-1", "CONTRACTOR_OTHER", "1", "2026-04-01", "2027-03-31")))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("used");
        assertThat(service.retireCertificate(payeeId, c.id()).retiredAt()).isNotNull();
    }

    @Test
    @DisplayName("periods overlap when they share a day")
    void overlaps() {
        LocalDate a = LocalDate.of(2026, 4, 1);
        LocalDate b = LocalDate.of(2026, 4, 30);
        assertThat(PayeeTdsCertificate.overlaps(a, b, b, b.plusDays(5))).isTrue();
        assertThat(PayeeTdsCertificate.overlaps(a, b, b.plusDays(1), b.plusDays(5)))
                .isFalse();
        assertThat(PayeeTdsCertificate.overlaps(a, b, a.minusDays(9), a.minusDays(1)))
                .isFalse();
        assertThat(PayeeTdsCertificate.overlaps(a, b, a.plusDays(3), a.plusDays(4)))
                .isTrue();
    }
}
