package com.infinevo.payroll.challan;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.payrun.PayRunTestSchema;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * W-125.10 §8 over the real schema (V225 + V308): challans recorded before the form existed read as Form 138, Form 138
 * and Form 140 of one quarter are filed separately, filing Form 140 locks only Form 140 challans, and
 * {@code uk_tds_return_form_quarter} allows one filed row per form.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class TdsChallanFormIT extends AbstractIntegrationTest {

    private static final String FY = "2026-2027";

    @Autowired
    private TdsChallanService challanService;

    @BeforeAll
    static void applySchema() throws Exception {
        PayRunTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayRunTestSchema.clean();
    }

    @BeforeEach
    void setUp() throws SQLException {
        TenantContext.clear();
        PayRunTestSchema.clean();
        TenantContext.set(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static TdsChallanRequest q2(String serial, String tax, String form) {
        return new TdsChallanRequest(
                FY,
                "Q2",
                "0510304",
                serial,
                LocalDate.of(2026, 8, 7),
                new BigDecimal(tax),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                "200",
                null,
                form);
    }

    private static TdsReturnRequest token(String digits) {
        return new TdsReturnRequest(digits, null);
    }

    @Test
    @DisplayName("a challan written without a form (as before V308) reads as Form 138")
    void existingChallansAreForm138() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("INSERT INTO payroll.tds_challan (id, tenant_id,"
                        + " financial_year, quarter, bsr_code, challan_serial_no, tender_date, tax_amount,"
                        + " total_amount) VALUES (?, ?, '2026-2027', 'Q2', '0510304', '1', DATE '2026-08-07',"
                        + " 1000, 1000)")) {
            ps.setObject(1, id);
            ps.setObject(2, TENANT_A);
            ps.executeUpdate();
        }
        assertThat(challanService.list(FY, "Q2")).singleElement().satisfies(c -> {
            assertThat(c.id()).isEqualTo(id);
            assertThat(c.form()).isEqualTo(TdsForm.F138);
        });
        assertThat(challanService.list(TdsForm.F140, FY, "Q2")).isEmpty();
    }

    @Test
    @DisplayName("Form 138 and Form 140 of Q2 are filed and reopened independently")
    void filedPerForm() {
        TdsReturnResponse f140 = challanService.markFiled(TdsForm.F140, FY, "Q2", token("140140140140140"));
        assertThat(f140.form()).isEqualTo(TdsForm.F140);
        assertThat(challanService.returns(TdsForm.F138, FY)).isEmpty();

        TdsReturnResponse f138 = challanService.markFiled(TdsForm.F138, FY, "Q2", token("138138138138138"));
        assertThat(f138.form()).isEqualTo(TdsForm.F138);
        assertThat(challanService.returns(TdsForm.F140, FY))
                .singleElement()
                .extracting(TdsReturnResponse::tokenNumber)
                .isEqualTo("140140140140140");
        assertThatThrownBy(() -> challanService.markFiled(TdsForm.F140, FY, "Q2", token("140140140140141")))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("already marked filed");

        challanService.reopen(TdsForm.F140, FY, "Q2");
        assertThat(challanService.returns(TdsForm.F140, FY)).isEmpty();
        assertThat(challanService.returns(TdsForm.F138, FY))
                .singleElement()
                .extracting(TdsReturnResponse::tokenNumber)
                .isEqualTo("138138138138138");
    }

    @Test
    @DisplayName("filing Form 140 locks only Form 140 challans")
    void filing140LocksOnly140() {
        TdsChallanResponse salary = challanService.create(q2("21", "5000", null));
        TdsChallanResponse payees = challanService.create(q2("22", "7000", "140"));
        assertThat(salary.form()).isEqualTo(TdsForm.F138);
        assertThat(payees.form()).isEqualTo(TdsForm.F140);
        assertThat(challanService.list(TdsForm.F140, FY, "Q2"))
                .extracting(TdsChallanResponse::id)
                .containsExactly(payees.id());

        challanService.markFiled(TdsForm.F140, FY, "Q2", token("140140140140140"));

        assertThat(challanService.findById(payees.id()).orElseThrow().filed()).isTrue();
        assertThat(challanService.findById(salary.id()).orElseThrow().filed()).isFalse();
        assertThatThrownBy(() -> challanService.update(payees.id(), q2("22", "7001", "140")))
                .isInstanceOf(TdsChallanValidationException.class)
                .hasMessageContaining("Form 140 2026-2027 Q2 return is marked filed");
        assertThatThrownBy(() -> challanService.delete(payees.id())).isInstanceOf(TdsChallanValidationException.class);
        assertThatThrownBy(() -> challanService.create(q2("23", "100", "140")))
                .isInstanceOf(TdsChallanValidationException.class);

        assertThat(challanService.update(salary.id(), q2("21", "5100", null)).taxAmount())
                .isEqualByComparingTo("5100");
        assertThat(challanService.create(q2("24", "100", "138")).form()).isEqualTo(TdsForm.F138);
    }

    @Test
    @DisplayName("an update with no form keeps the challan's form; only create defaults to Form 138")
    void updateWithoutFormKeepsForm() {
        TdsChallanResponse payees = challanService.create(q2("31", "7000", "140"));
        assertThat(payees.form()).isEqualTo(TdsForm.F140);
        assertThat(challanService.update(payees.id(), q2("31", "7100", null)).form())
                .isEqualTo(TdsForm.F140);
        assertThat(challanService.update(payees.id(), q2("31", "7200", " ")).form())
                .isEqualTo(TdsForm.F140);
        assertThat(challanService.findById(payees.id()).orElseThrow().form()).isEqualTo(TdsForm.F140);
    }

    @Test
    @DisplayName("uk_tds_return_form_quarter: one filed row per form, year and quarter")
    void oneRowPerForm() throws SQLException {
        String insert = "INSERT INTO payroll.tds_return (tenant_id, form, financial_year, quarter, token_number,"
                + " filed_on) VALUES (?, ?, '2026-2027', 'Q3', ?, DATE '2027-01-20')";
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            for (String[] row : new String[][] {{"138", "111111111111111"}, {"140", "222222222222222"}}) {
                try (PreparedStatement ps = conn.prepareStatement(insert)) {
                    ps.setObject(1, TENANT_A);
                    ps.setString(2, row[0]);
                    ps.setString(3, row[1]);
                    assertThat(ps.executeUpdate()).isEqualTo(1);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(insert)) {
                ps.setObject(1, TENANT_A);
                ps.setString(2, "140");
                ps.setString(3, "333333333333333");
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("uk_tds_return_form_quarter");
            }
        }
    }
}
