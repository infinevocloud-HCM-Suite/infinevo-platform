package com.infinevo.payroll.payee;

import static com.infinevo.payroll.payee.PayeeFixtures.TENANT;
import static com.infinevo.payroll.payee.PayeeFixtures.outside;
import static com.infinevo.payroll.payee.PayeeFixtures.withBank;
import static com.infinevo.payroll.payee.PayeeFixtures.withFee;
import static com.infinevo.payroll.payee.PayeeFixtures.withOwnRate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.infinevo.core.org.EmploymentNature;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.6 §7 — the payee checks of {@link PayeeServiceImpl}, every collaborator mocked. */
class PayeeServiceTest {

    private PayeeFixtures f;
    private PayeeServiceImpl service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        f = new PayeeFixtures();
        service = f.service;
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static PayeeValidationException refused(Runnable call) {
        try {
            call.run();
        } catch (PayeeValidationException e) {
            return e;
        }
        throw new AssertionError("expected a PayeeValidationException");
    }

    // ── linked person

    @Test
    @DisplayName("a person whose type is EMPLOYEE (or APPRENTICE) cannot be a payee: paid through the pay run")
    void linkedEmployeeRefused() {
        for (EmploymentNature nature : List.of(EmploymentNature.EMPLOYEE, EmploymentNature.APPRENTICE)) {
            UUID person = f.person(nature);
            PayeeValidationException e =
                    refused(() -> service.create(PayeeRequest.linked(person, "PROFESSIONAL_FEES")));
            assertThat(e.getFieldErrors()).containsKey("employee_id");
            assertThat(e.getFieldErrors().get("employee_id")).contains("pay run");
        }
        verify(f.payees, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("a consultant (NON_EMPLOYEE) is linked: individual, no PAN or bank stored, PAN read from the person")
    void linkedConsultantSaved() {
        UUID person = f.person(EmploymentNature.NON_EMPLOYEE);
        f.employeePan.put(person, "ABCPK1234L");

        PayeeResponse r = service.create(PayeeRequest.linked(person, "PROFESSIONAL_FEES"));

        assertThat(r.payeeType()).isEqualTo(PayeeType.LINKED);
        assertThat(r.constitution()).isEqualTo(PayeeConstitution.INDIVIDUAL);
        assertThat(r.pan()).isEqualTo("ABCPK1234L");
        assertThat(r.panStatus()).isEqualTo(PanStatus.VALID);
        assertThat(r.warnings()).isEmpty();
        Payee stored = f.saved.get(r.id());
        assertThat(stored.getPan()).isNull();
        assertThat(stored.getBankAccountNumber()).isNull();
        assertThat(stored.getLegalName()).isNull();
    }

    @Test
    @DisplayName("a linked person's PAN or bank given on the payee is refused; an unknown person is refused")
    void linkedIdentityRefused() {
        UUID person = f.person(EmploymentNature.NON_EMPLOYEE);
        PayeeRequest base = PayeeRequest.linked(person, "PROFESSIONAL_FEES");
        PayeeRequest withPan = new PayeeRequest(
                base.payeeType(),
                person,
                null,
                null,
                "ABCPK1234L",
                false,
                null,
                null,
                null,
                null,
                "PROFESSIONAL_FEES",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        assertThat(refused(() -> service.create(withPan)).getFieldErrors()).containsKey("pan");
        assertThat(refused(() -> service.create(PayeeRequest.linked(UUID.randomUUID(), "PROFESSIONAL_FEES")))
                        .getFieldErrors())
                .containsEntry("employee_id", "No such person in this company");
    }

    @Test
    @DisplayName("a second open payee for one person is refused; once the first is closed, a new one is allowed")
    void secondOpenPayeeRefused() {
        UUID person = f.person(EmploymentNature.NON_EMPLOYEE);
        PayeeResponse first = service.create(PayeeRequest.linked(person, "PROFESSIONAL_FEES"));

        assertThatThrownBy(() -> service.create(PayeeRequest.linked(person, "TECHNICAL_FEES")))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("already has an open payee");

        service.close(first.id(), LocalDate.of(2026, 6, 30));
        PayeeResponse second = service.create(PayeeRequest.linked(person, "TECHNICAL_FEES"));
        assertThat(second.status()).isEqualTo(PayeeStatus.ACTIVE);
        // And the closed one cannot be reopened while the new one is open.
        assertThatThrownBy(() -> service.reopen(first.id())).isInstanceOf(PayeeConflictException.class);
    }

    // ── kind against constitution and nature (§2 row 3)

    @Test
    @DisplayName("contractor kind follows the constitution: individual/HUF individual kind, others the other kind")
    void contractorKindVersusConstitution() {
        assertThat(refused(() -> service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_INDIVIDUAL", null)))
                        .getFieldErrors())
                .containsKey("default_kind_code");
        assertThat(refused(() -> service.create(outside("Ravi Kumar", "INDIVIDUAL", "CONTRACTOR_OTHER", null)))
                        .getFieldErrors())
                .containsKey("default_kind_code");
        assertThat(refused(() -> service.create(outside("Sharma HUF", "HUF", "CONTRACTOR_OTHER", null)))
                        .getFieldErrors())
                .containsKey("default_kind_code");

        assertThat(service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "AAAFA1234B"))
                        .defaultKindName())
                .isEqualTo("Contractor – others");
        assertThat(service.create(outside("Sharma HUF", "HUF", "CONTRACTOR_INDIVIDUAL", null))
                        .defaultKindCode())
                .isEqualTo("CONTRACTOR_INDIVIDUAL");
        assertThat(service.create(outside("Trust", "OTHER", "CONTRACTOR_OTHER", null))
                        .status())
                .isEqualTo(PayeeStatus.ACTIVE);
    }

    @Test
    @DisplayName("director fees: a linked non-executive director or an outside individual only")
    void directorFees() {
        UUID consultant = f.person(EmploymentNature.NON_EMPLOYEE);
        UUID director = f.person(EmploymentNature.NON_EXEC_DIRECTOR);

        assertThat(refused(() -> service.create(PayeeRequest.linked(consultant, "DIRECTOR_FEES")))
                        .getFieldErrors())
                .containsKey("default_kind_code");
        assertThat(refused(() -> service.create(outside("Board Co", "COMPANY", "DIRECTOR_FEES", null)))
                        .getFieldErrors())
                .containsKey("default_kind_code");

        assertThat(service.create(PayeeRequest.linked(director, "DIRECTOR_FEES"))
                        .defaultKindCode())
                .isEqualTo("DIRECTOR_FEES");
        assertThat(service.create(outside("Meera Rao", "INDIVIDUAL", "DIRECTOR_FEES", "ABCPR1234Q"))
                        .defaultKindCode())
                .isEqualTo("DIRECTOR_FEES");
    }

    // ── PAN (§2 rows 2 and 6)

    @Test
    @DisplayName("PAN 4th letter against the constitution warns but saves; a malformed PAN is refused")
    void panLetterWarns() {
        PayeeResponse firm = service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "aaafa1234b"));
        assertThat(firm.pan()).isEqualTo("AAAFA1234B");
        assertThat(firm.warnings()).isEmpty();

        PayeeResponse wrong = service.create(outside("ABC Caterers", "INDIVIDUAL", "PROFESSIONAL_FEES", "AAAFA1234B"));
        assertThat(wrong.status()).isEqualTo(PayeeStatus.ACTIVE);
        assertThat(wrong.warnings()).singleElement().asString().contains("fourth letter is F");
        assertThat(service.check(outside("X", "INDIVIDUAL", "PROFESSIONAL_FEES", "AAAFA1234B")))
                .singleElement()
                .asString()
                .contains("fourth letter");

        assertThat(refused(() -> service.create(outside("X", "FIRM", "CONTRACTOR_OTHER", "AAAF1234B")))
                        .getFieldErrors())
                .containsKey("pan");
        assertThat(PayeeServiceImpl.panLetterWarning("AAACA1234B", PayeeConstitution.COMPANY))
                .isNull();
        assertThat(PayeeServiceImpl.panLetterWarning("AAATA1234B", PayeeConstitution.OTHER))
                .isNull();
        assertThat(PayeeServiceImpl.panLetterWarning("AAAHA1234B", PayeeConstitution.HUF))
                .isNull();
    }

    @Test
    @DisplayName("PAN status: VALID, MISSING with no PAN, INOPERATIVE when ticked; profile carries it for W-125.7")
    void panStatus() {
        PayeeResponse none = service.create(outside("No Pan Ltd", "COMPANY", "TECHNICAL_FEES", null));
        assertThat(none.panStatus()).isEqualTo(PanStatus.MISSING);

        PayeeRequest r = outside("Dormant Co", "COMPANY", "TECHNICAL_FEES", "AAACD1234E");
        PayeeRequest inoperative = new PayeeRequest(
                r.payeeType(),
                null,
                r.legalName(),
                r.constitution(),
                r.pan(),
                true,
                null,
                null,
                null,
                null,
                r.defaultKindCode(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        PayeeResponse ticked = service.create(inoperative);
        assertThat(ticked.panStatus()).isEqualTo(PanStatus.INOPERATIVE);

        PayeeTdsProfile profile = service.tdsProfile(ticked.id());
        assertThat(profile.pan()).isEqualTo("AAACD1234E");
        assertThat(profile.panStatus()).isEqualTo(PanStatus.INOPERATIVE);
        assertThat(profile.panStatus().noPanRate()).isTrue();
        assertThat(profile.constitution()).isEqualTo(PayeeConstitution.COMPANY);
        assertThat(profile.employeeId()).isNull();
        assertThat(profile.defaultKindCode()).isEqualTo("TECHNICAL_FEES");
    }

    // ── own rate (§2 row 4)

    @Test
    @DisplayName("own rate below the suggestion needs a reason, then saves with a warning; at or above needs none")
    void ownRateBelowSuggestionNeedsReason() {
        PayeeRequest base = outside("Dr Iyer", "INDIVIDUAL", "PROFESSIONAL_FEES", "ABCPI1234K");

        PayeeValidationException e = refused(() -> service.create(withOwnRate(base, "5", null)));
        assertThat(e.getFieldErrors()).containsKey("own_rate_reason");
        assertThat(e.getMessage()).contains("5.00%").contains("10.00%");

        PayeeResponse saved = service.create(withOwnRate(base, "5", "Lower-deduction agreed by the CA"));
        assertThat(saved.ownRatePercent()).isEqualByComparingTo("5");
        assertThat(saved.ownRateReason()).isEqualTo("Lower-deduction agreed by the CA");
        assertThat(saved.companyRatePercent()).isEqualByComparingTo("10");
        assertThat(saved.warnings()).singleElement().asString().contains("below the suggested 10.00%");

        PayeeResponse above =
                service.create(withOwnRate(outside("Dr Rao", "INDIVIDUAL", "PROFESSIONAL_FEES", null), "12", null));
        assertThat(above.warnings()).isEmpty();
        assertThat(refused(() -> service.create(withOwnRate(base, "101", "x"))).getFieldErrors())
                .containsKey("own_rate_percent");
    }

    // ── fee and bank (§2 rows 1 and 5)

    @Test
    @DisplayName(
            "fee rate needs both basis and amount; a bank transfer needs account and IFSC; update keeps the number")
    void feeAndBank() {
        PayeeRequest base = outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "AAAFA1234B");
        assertThat(refused(() -> service.create(withFee(base, "HOURLY", null))).getFieldErrors())
                .containsKey("fee_rate");
        assertThat(refused(() -> service.create(withFee(base, null, "500"))).getFieldErrors())
                .containsKey("fee_basis");
        assertThat(service.create(withFee(base, "daily", "2500")).feeRate()).isEqualByComparingTo("2500");

        assertThat(refused(() -> service.create(withBank(base, "BANK_TRANSFER", null, "0012345678")))
                        .getFieldErrors())
                .containsKey("ifsc_code");
        assertThat(refused(() -> service.create(withBank(base, null, "SBIN001234", "0012345678")))
                        .getFieldErrors())
                .containsKey("ifsc_code");

        PayeeResponse r = service.create(withBank(base, null, "sbin0001234", "0012 3456 78"));
        Payee stored = f.saved.get(r.id());
        assertThat(stored.getBankAccountNumber()).isEqualTo("0012345678");
        assertThat(stored.getIfscCode()).isEqualTo("SBIN0001234");
        assertThat(stored.getPaymentMode().name()).isEqualTo("BANK_TRANSFER");

        // The screen only ever sees the number masked: a PUT that leaves it out keeps it.
        service.update(r.id(), withBank(base, "BANK_TRANSFER", "SBIN0001234", null));
        assertThat(stored.getBankAccountNumber()).isEqualTo("0012345678");
        service.update(r.id(), withBank(base, "BANK_TRANSFER", "SBIN0001234", "999988887777"));
        assertThat(stored.getBankAccountNumber()).isEqualTo("999988887777");
    }

    @Test
    @DisplayName("an update cannot change the type or the linked person")
    void typeAndPersonFixed() {
        PayeeResponse r = service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", null));
        PayeeRequest asLinked = PayeeRequest.linked(UUID.randomUUID(), "PROFESSIONAL_FEES");
        assertThat(refused(() -> service.update(r.id(), asLinked)).getFieldErrors())
                .containsKeys("payee_type", "employee_id");
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), outside("X", "FIRM", "CONTRACTOR_OTHER", null)))
                .isInstanceOf(PayeeNotFoundException.class);
    }

    // ── close and reopen (§2 row 8)

    @Test
    @DisplayName("close blocks nothing retroactive: bills up to closed_on allowed, a future date too; reopen clears it")
    void closeAndReopen() {
        PayeeResponse r = service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", null));
        assertThatThrownBy(() -> service.close(r.id(), null)).isInstanceOf(PayeeValidationException.class);

        PayeeResponse closed = service.close(r.id(), LocalDate.of(2026, 5, 31));
        assertThat(closed.status()).isEqualTo(PayeeStatus.CLOSED);
        assertThat(closed.closedOn()).isEqualTo(LocalDate.of(2026, 5, 31));
        PayeeTdsProfile profile = service.tdsProfile(r.id());
        assertThat(profile.acceptsBillDated(LocalDate.of(2026, 5, 1))).isTrue();
        assertThat(profile.acceptsBillDated(LocalDate.of(2026, 5, 31))).isTrue();
        assertThat(profile.acceptsBillDated(LocalDate.of(2026, 6, 1))).isFalse();

        // A future date (W-125.13's planned conversion): today's bill is still allowed.
        service.close(r.id(), LocalDate.of(2026, 9, 30));
        assertThat(service.tdsProfile(r.id()).acceptsBillDated(PayeeFixtures.TODAY))
                .isTrue();

        PayeeResponse open = service.reopen(r.id());
        assertThat(open.status()).isEqualTo(PayeeStatus.ACTIVE);
        assertThat(open.closedOn()).isNull();
        assertThatThrownBy(() -> service.reopen(r.id()))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("already open");
    }

    @Test
    @DisplayName("reopening a linked payee re-checks the person: one now an employee is refused as create refuses")
    void reopenRechecksNature() {
        UUID person = f.person(EmploymentNature.NON_EMPLOYEE);
        PayeeResponse r = service.create(PayeeRequest.linked(person, "PROFESSIONAL_FEES"));
        service.close(r.id(), LocalDate.of(2026, 6, 30));
        f.natureOf.put(person, EmploymentNature.EMPLOYEE);

        PayeeValidationException e = refused(() -> service.reopen(r.id()));
        assertThat(e.getFieldErrors().get("employee_id")).contains("pay run");
        assertThat(f.saved.get(r.id()).getStatus()).isEqualTo(PayeeStatus.CLOSED);

        f.natureOf.put(person, EmploymentNature.NON_EXEC_DIRECTOR);
        assertThat(service.reopen(r.id()).status()).isEqualTo(PayeeStatus.ACTIVE);
    }

    // ── list

    @Test
    @DisplayName("list filters by type, kind, status, PAN status and name")
    void listFilters() {
        UUID person = f.person(EmploymentNature.NON_EMPLOYEE);
        service.create(PayeeRequest.linked(person, "PROFESSIONAL_FEES"));
        PayeeResponse firm = service.create(outside("ABC Caterers", "FIRM", "CONTRACTOR_OTHER", "AAAFA1234B"));
        service.create(outside("Zed Transport", "COMPANY", "CONTRACTOR_OTHER", null));
        service.close(firm.id(), LocalDate.of(2026, 6, 30));

        assertThat(service.list(PayeeFilter.all()))
                .extracting(PayeeResponse::name)
                .containsExactly("ABC Caterers", "Linked Person", "Zed Transport");
        assertThat(service.list(new PayeeFilter(PayeeType.LINKED, null, null, null, null)))
                .hasSize(1);
        assertThat(service.list(new PayeeFilter(null, "contractor_other", null, null, null)))
                .hasSize(2);
        assertThat(service.list(new PayeeFilter(null, null, PayeeStatus.CLOSED, null, null)))
                .extracting(PayeeResponse::name)
                .containsExactly("ABC Caterers");
        assertThat(service.list(new PayeeFilter(null, null, null, PanStatus.MISSING, null)))
                .extracting(PayeeResponse::name)
                .containsExactly("Linked Person", "Zed Transport");
        assertThat(service.list(new PayeeFilter(null, null, null, null, "zed")))
                .extracting(PayeeResponse::name)
                .containsExactly("Zed Transport");
    }

    @Test
    @DisplayName("an outside payee needs a name, a constitution and a known kind")
    void outsideRequired() {
        PayeeValidationException e = refused(() -> service.create(outside(null, null, "NOPE", null)));
        assertThat(e.getFieldErrors()).containsKeys("legal_name", "constitution", "default_kind_code");
        assertThat(refused(() -> service.create(PayeeRequest.outside("A", "FIRM", null, null)))
                        .getFieldErrors())
                .containsEntry("default_kind_code", "The payment kind is required");
    }
}
