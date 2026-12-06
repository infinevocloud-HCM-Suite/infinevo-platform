package com.infinevo.payroll.compliance.form131;

import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_A;
import static com.infinevo.payroll.payrun.PayRunTestSchema.TENANT_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.payroll.PayrollTestApp;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.challan.PayeeAllocationRequest;
import com.infinevo.payroll.challan.PayeeAllocationService;
import com.infinevo.payroll.challan.TdsChallanRequest;
import com.infinevo.payroll.challan.TdsChallanService;
import com.infinevo.payroll.challan.TdsForm;
import com.infinevo.payroll.challan.TdsReturnRequest;
import com.infinevo.payroll.form16.exception.DeductorNotSetException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeRequest;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.bill.PayeeBillRequest;
import com.infinevo.payroll.payee.bill.PayeeBillResponse;
import com.infinevo.payroll.payee.bill.PayeeBillService;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payrun.PayRunTestSchema;
import com.infinevo.payroll.taxdeductor.TaxDeductorRequest;
import com.infinevo.payroll.taxdeductor.TaxDeductorService;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * W-125.11 §8 over the real schema as {@code app_user}: an approved payee bill's deduction, a Form 140 challan
 * allocated to it and the quarter marked filed give a final Form 131 with the token; another tenant's payee is 404;
 * Form 138's challans and filed return never appear. Setup as {@code challan/PayeeAllocationIT}.
 */
@SpringBootTest(classes = PayrollTestApp.class)
class Form131IT extends AbstractIntegrationTest {

    private static final String FY = "2026-2027";
    private static final String TOKEN_140 = "140140140140140";
    private static final String TOKEN_138 = "138138138138138";

    @Autowired
    private TdsChallanService challans;

    @Autowired
    private PayeeAllocationService allocations;

    @Autowired
    private PayeeService payees;

    @Autowired
    private PayeeBillService bills;

    @Autowired
    private PayeeTdsLedgerQuery ledger;

    @Autowired
    private TaxDeductorService deductors;

    @Autowired
    private Form131Service form131;

    private MockMvc mvc;

    @BeforeAll
    static void applySchema() throws Exception {
        PayRunTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        PayRunTestSchema.clean();
    }

    @BeforeEach
    void setUp() throws Exception {
        TenantContext.clear();
        PayRunTestSchema.clean();
        PayrollTestSchema.seedTenants();
        TenantContext.set(TENANT_A);
        ObjectMapper json = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new Form131Controller(form131))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void deductor() {
        deductors.save(new TaxDeductorRequest(
                "BLRA12345B", "AAACA1234A", "BLR/TD/001/01", null, "Rajesh Kumar", "Suresh Kumar", "Director"));
    }

    /** An approved Q2 professional-fees bill: the payee and its one ledger row, with 10% TDS. */
    private UUID[] deduction(String name, String pan, String amount) {
        UUID payee = payees.create(PayeeRequest.outside(name, "INDIVIDUAL", "PROFESSIONAL_FEES", pan))
                .id();
        PayeeBillResponse bill = bills.create(PayeeBillRequest.fixedFee(
                payee, null, null, LocalDate.of(2026, 8, 3), null, new BigDecimal(amount), null, null));
        bills.approve(bill.id());
        UUID row = ledger.rows(FY, "Q2").stream()
                .filter(r -> r.payeeId().equals(payee))
                .map(PayeeTdsLedgerRow::id)
                .findFirst()
                .orElseThrow();
        return new UUID[] {payee, row};
    }

    private static TdsChallanRequest challan(String serial, String tax, String form) {
        return new TdsChallanRequest(
                FY,
                "Q2",
                "0510304",
                serial,
                LocalDate.of(2026, 9, 7),
                new BigDecimal(tax),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                "200",
                null,
                form);
    }

    private static PayeeAllocationRequest give(UUID deduction, String tax) {
        return new PayeeAllocationRequest(List.of(
                new PayeeAllocationRequest.DeductionAllocationItem(deduction, new BigDecimal(tax), null, null)));
    }

    @Test
    @DisplayName("bill -> deduction -> Form 140 challans -> allocate -> mark filed: final, with the 140 token only")
    void finalWithToken() throws Exception {
        deductor();
        UUID[] asha = deduction("Asha Rao", "ABCPK1234L", "60000");
        UUID c1 = challans.create(challan("11", "4000", "140")).id();
        UUID c2 = challans.create(challan("12", "2000", "140")).id();
        // Form 138's challan and filed return, which must never show on Form 131.
        challans.create(challan("99", "9000", null));
        challans.markFiled(TdsForm.F138, FY, "Q2", new TdsReturnRequest(TOKEN_138, null));

        allocations.allocate(c1, give(asha[1], "4000"));
        Form131Statement draft = form131.statement(FY, "Q2", asha[0]);
        assertThat(draft.isFinal()).isFalse();
        assertThat(draft.summary().tokenNumber()).isNull();
        assertThat(draft.summary().notCovered()).isEqualByComparingTo("2000");
        assertThat(draft.draftReasons()).hasSize(2);

        allocations.allocate(c2, give(asha[1], "2000"));
        challans.markFiled(TdsForm.F140, FY, "Q2", new TdsReturnRequest(TOKEN_140, null));

        Form131Statement s = form131.statement(FY, "Q2", asha[0]);
        assertThat(s.isFinal()).isTrue();
        assertThat(s.draftReasons()).isEmpty();
        assertThat(s.summary().tokenNumber()).isEqualTo(TOKEN_140);
        assertThat(s.summary().amountPaid()).isEqualByComparingTo("60000");
        assertThat(s.summary().tdsDeducted()).isEqualByComparingTo("6000");
        assertThat(s.summary().tdsDeposited()).isEqualByComparingTo("6000");
        assertThat(s.deductor().name()).isEqualTo("Acme Manufacturing");
        assertThat(s.deductor().tan()).isEqualTo("BLRA12345B");
        assertThat(s.deductee().name()).isEqualTo("Asha Rao");
        assertThat(s.deductee().pan()).isEqualTo("ABCPK1234L");
        assertThat(s.rows()).singleElement().satisfies(r -> assertThat(r.challans())
                .extracting(Form131Statement.Challan::challanSerialNo)
                .containsExactlyInAnyOrder("11", "12"));
        assertThat(s.toString()).doesNotContain(TOKEN_138).doesNotContain("challanSerialNo=99");

        Form131PayeeList list = form131.payees(FY, "Q2");
        assertThat(list.filed()).isTrue();
        assertThat(list.tokenNumber()).isEqualTo(TOKEN_140);
        assertThat(list.payees()).singleElement().satisfies(p -> {
            assertThat(p.payeeId()).isEqualTo(asha[0]);
            assertThat(p.isFinal()).isTrue();
        });

        mvc.perform(get(Form131Controller.BASE + "/" + FY + "/Q2/payees/" + asha[0]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.final").value(true))
                .andExpect(jsonPath("$.data.summary.tokenNumber").value(TOKEN_140));
    }

    @Test
    @DisplayName("another tenant's payee is 404; that tenant's list is empty")
    void otherTenantsPayeeIsNotFound() throws Exception {
        deductor();
        UUID[] asha = deduction("Asha Rao", "ABCPK1234L", "60000");

        TenantContext.set(TENANT_B);
        deductor();
        assertThatThrownBy(() -> form131.statement(FY, "Q2", asha[0])).isInstanceOf(PayeeNotFoundException.class);
        mvc.perform(get(Form131Controller.BASE + "/" + FY + "/Q2/payees/" + asha[0]))
                .andExpect(status().isNotFound());
        mvc.perform(get(Form131Controller.BASE + "/" + FY + "/Q2/payees/" + UUID.randomUUID()))
                .andExpect(status().isNotFound());
        assertThat(form131.payees(FY, "Q2").payees()).isEmpty();
    }

    @Test
    @DisplayName("no deductor is refused as Form 16; a payee with no TDS in the quarter gets an empty statement")
    void noDeductorAndEmpty() {
        UUID[] asha = deduction("Asha Rao", "ABCPK1234L", "60000");
        assertThatThrownBy(() -> form131.statement(FY, "Q2", asha[0])).isInstanceOf(DeductorNotSetException.class);

        deductor();
        Form131Statement q3 = form131.statement(FY, "Q3", asha[0]);
        assertThat(q3.rows()).isEmpty();
        assertThat(q3.isFinal()).isFalse();
        assertThat(q3.summary().tdsDeducted()).isEqualByComparingTo("0");
    }
}
