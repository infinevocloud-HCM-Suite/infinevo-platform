package com.infinevo.payroll.salary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.letter.LetterErrors;
import com.infinevo.core.letter.LetterTable;
import com.infinevo.core.letter.LetterValues;
import com.infinevo.payroll.component.CalculationType;
import com.infinevo.payroll.statutory.lines.ContributionShare;
import com.infinevo.payroll.statutory.lines.SalaryStatutoryItemResponse;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-124.4: the salary revision letter's fields from a version and the one before it. */
class SalaryRevisionLetterFieldsTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();

    private final EmployeeSalaryService salaries = mock(EmployeeSalaryService.class);
    private final CtcStructureRepository structures = mock(CtcStructureRepository.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final SalaryRevisionLetterFields fields = new SalaryRevisionLetterFields(salaries, structures, permissions);

    @BeforeEach
    void bind() {
        TenantContext.set(TENANT);
    }

    @AfterEach
    void unbind() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Money in Indian grouping, whole rupees unless there are paise; change in percent")
    void formats() {
        assertThat(SalaryRevisionLetterFields.money(new BigDecimal("650000.0000")))
                .isEqualTo("₹ 6,50,000");
        assertThat(SalaryRevisionLetterFields.money(new BigDecimal("12345678.5")))
                .isEqualTo("₹ 1,23,45,678.50");
        assertThat(SalaryRevisionLetterFields.money(new BigDecimal("999"))).isEqualTo("₹ 999");
        assertThat(SalaryRevisionLetterFields.money(new BigDecimal("-70000"))).isEqualTo("- ₹ 70,000");
        assertThat(SalaryRevisionLetterFields.percent(new BigDecimal("70000"), new BigDecimal("580000")))
                .isEqualTo("12.07%");
        assertThat(SalaryRevisionLetterFields.percent(new BigDecimal("58000"), new BigDecimal("580000")))
                .isEqualTo("10%");
    }

    @Test
    @DisplayName("April 2026 revision from 5,80,000 to 6,50,000: CTC fields, salary table, bonus months and up-to note")
    void revision() {
        UUID versionId = UUID.randomUUID();
        when(structures.findByIdAndTenantId(versionId, TENANT))
                .thenReturn(Optional.of(new CtcStructure(TENANT, EMPLOYEE, LocalDate.of(2026, 4, 1), "hr")));
        SalaryVersionResponse current = version(
                versionId,
                LocalDate.of(2026, 4, 1),
                "650000",
                "54166.67",
                List.of(
                        item("Basic", "25000", "300000", true, List.of(), null),
                        item(
                                "Bonus",
                                "0",
                                "50000",
                                true,
                                List.of(
                                        new PayoutMonth(1, new BigDecimal("25000")),
                                        new PayoutMonth(7, new BigDecimal("25000"))),
                                new BigDecimal("80000")),
                        item(
                                "Joining bonus",
                                "0",
                                "20000",
                                false,
                                List.of(new PayoutMonth(9, new BigDecimal("20000"))),
                                null)));
        SalaryVersionResponse cancelled =
                withCancelled(version(UUID.randomUUID(), LocalDate.of(2025, 10, 1), "600000", "50000", List.of()));
        SalaryVersionResponse before =
                version(UUID.randomUUID(), LocalDate.of(2025, 4, 1), "580000", "48333.33", List.of());
        when(salaries.listVersions(EMPLOYEE)).thenReturn(List.of(current, cancelled, before));

        LetterValues values = fields.values(versionId);

        verify(permissions).require("payroll.salary.read");
        assertThat(values.employeeId()).isEqualTo(EMPLOYEE);
        assertThat(values.fileTitle()).isEqualTo("Salary revision 2026-04-01");
        assertThat(values.text())
                .containsEntry("effective_date", "1 April 2026")
                .containsEntry("old_ctc", "₹ 5,80,000")
                .containsEntry("new_ctc", "₹ 6,50,000")
                .containsEntry("new_monthly_ctc", "₹ 54,166.67")
                .containsEntry("ctc_change", "₹ 70,000")
                .containsEntry("ctc_change_percent", "12.07%")
                .containsEntry("variable_pay_note", "Bonus: up to ₹ 80,000, based on performance.");

        LetterTable salary = values.tables().get("salary_table");
        assertThat(salary.rows())
                .extracting(r -> r.cells().get(0))
                .containsExactly(
                        "Basic",
                        "Bonus (paid in January and July)",
                        "EPF (employer)",
                        "Total CTC",
                        "Joining bonus (paid in September) - outside CTC");
        assertThat(salary.rows().get(1).cells()).containsExactly("Bonus (paid in January and July)", "—", "₹ 50,000");
        assertThat(salary.rows().get(3).bold()).isTrue();
        assertThat(salary.rows().get(3).cells()).containsExactly("Total CTC", "₹ 54,166.67", "₹ 6,50,000");

        LetterTable variable = values.tables().get("variable_pay_table");
        assertThat(variable.rows())
                .extracting(LetterTable.Row::cells)
                .containsExactly(
                        List.of("Bonus", "January", "₹ 25,000"),
                        List.of("Bonus", "July", "₹ 25,000"),
                        List.of("Joining bonus", "September", "₹ 20,000"));
    }

    @Test
    @DisplayName("A first version has no previous CTC; a cancelled or unknown version is refused")
    void firstAndRefused() {
        UUID versionId = UUID.randomUUID();
        when(structures.findByIdAndTenantId(versionId, TENANT))
                .thenReturn(Optional.of(new CtcStructure(TENANT, EMPLOYEE, LocalDate.of(2026, 4, 1), "hr")));
        when(salaries.listVersions(EMPLOYEE))
                .thenReturn(List.of(version(versionId, LocalDate.of(2026, 4, 1), "650000", "54166.67", List.of())));
        assertThat(fields.values(versionId).text())
                .containsEntry("old_ctc", "—")
                .containsEntry("ctc_change_percent", "—")
                .containsEntry("variable_pay_note", "");

        when(salaries.listVersions(EMPLOYEE))
                .thenReturn(List.of(
                        withCancelled(version(versionId, LocalDate.of(2026, 4, 1), "650000", "54166.67", List.of()))));
        assertThatThrownBy(() -> fields.values(versionId)).isInstanceOf(LetterErrors.Conflict.class);

        assertThatThrownBy(() -> fields.values(UUID.randomUUID())).isInstanceOf(LetterErrors.NotFound.class);
    }

    @Test
    @DisplayName("The field list names every value and table values() fills, and the sample fills them all")
    void fieldsMatchValues() {
        LetterValues sample = fields.sample();
        for (var field : fields.fields()) {
            if (field.table()) {
                assertThat(sample.tables()).containsKey(field.name());
            } else {
                assertThat(sample.text()).containsKey(field.name());
            }
        }
    }

    private static SalaryVersionResponse version(
            UUID id, LocalDate from, String annual, String monthly, List<SalaryComponentItemResponse> earnings) {
        SalaryStatutoryItemResponse epf = new SalaryStatutoryItemResponse(
                UUID.randomUUID(),
                "EPF",
                ContributionShare.EMPLOYER,
                new BigDecimal("15000"),
                new BigDecimal("12"),
                new BigDecimal("1800"),
                new BigDecimal("21600"),
                true);
        return new SalaryVersionResponse(
                id,
                EMPLOYEE,
                from,
                new BigDecimal(annual),
                new BigDecimal(monthly),
                false,
                null,
                null,
                null,
                earnings,
                List.of(),
                List.of(),
                earnings.isEmpty() ? List.of() : List.of(epf));
    }

    private static SalaryVersionResponse withCancelled(SalaryVersionResponse v) {
        return new SalaryVersionResponse(
                v.id(),
                v.employeeId(),
                v.effectiveFrom(),
                v.annualCtc(),
                v.monthlyCtc(),
                true,
                null,
                null,
                null,
                v.earnings(),
                v.benefits(),
                v.reimbursements(),
                v.statutory());
    }

    private static SalaryComponentItemResponse item(
            String name, String monthly, String annual, boolean inCtc, List<PayoutMonth> payouts, BigDecimal upTo) {
        return new SalaryComponentItemResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                name.toUpperCase().replace(' ', '_'),
                name,
                CalculationType.FLAT,
                null,
                null,
                new BigDecimal(monthly),
                new BigDecimal(annual),
                true,
                inCtc,
                payouts.isEmpty() ? "MONTHLY" : null,
                null,
                false,
                null,
                null,
                payouts,
                upTo);
    }
}
