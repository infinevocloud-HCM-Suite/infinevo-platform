package com.infinevo.core.payinput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.infinevo.shared.money.Money;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.sql.SQLException;
import java.time.YearMonth;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

/**
 * W-90.3 - {@code EXEMPT_PAYOUT} and {@code TAX_DEDUCTION} on the real ledger: the widened CHECK
 * (V282) takes them, the Java seam takes them only tagged to a run, and the HTTP API never does.
 */
@SpringBootTest(classes = PayInputTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            PayInputTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class PayInputSettlementKindsIT extends AbstractIntegrationTest {

    private static final YearMonth PERIOD = YearMonth.of(2026, 4);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PayInputService payInputService;

    private UUID tenant;
    private UUID admin;
    private UUID employee;

    @BeforeEach
    void seed() throws SQLException {
        tenant = PayInputTestSchema.insertTenant("Settlement kinds " + UUID.randomUUID());
        employee = PayInputTestSchema.insertEmployee(tenant, "FNF-" + UUID.randomUUID());
        admin = UUID.randomUUID();
        PayInputTestSchema.insertMember(tenant, admin, "tenant-admin");
        TenantContext.set(tenant);
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("Tagged to a run, both kinds are recorded and read back by forRun with their totals")
    void taggedSettlementKindsAreRecorded() {
        UUID run = UUID.randomUUID();

        payInputService.record(new PayInputCommand(
                employee,
                PERIOD,
                PayInputKind.EXEMPT_PAYOUT,
                null,
                Money.of("250000"),
                "payroll",
                "fnf:" + run + ":gratuity",
                run,
                "Gratuity (tax-free part)"));
        payInputService.record(new PayInputCommand(
                employee,
                PERIOD,
                PayInputKind.TAX_DEDUCTION,
                null,
                Money.of("12000"),
                "payroll",
                "fnf:" + run + ":tds",
                run));

        PayInputRunResponse read = payInputService.forRun(run);
        assertThat(read.rows())
                .extracting(PayInputResponse::kind)
                .containsExactlyInAnyOrder(PayInputKind.EXEMPT_PAYOUT, PayInputKind.TAX_DEDUCTION);
        assertThat(read.rows())
                .filteredOn(row -> row.kind() == PayInputKind.EXEMPT_PAYOUT)
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.amount()).isEqualByComparingTo("250000");
                    assertThat(row.note()).isEqualTo("Gratuity (tax-free part)");
                    assertThat(row.runRef()).isEqualTo(run);
                });
        // Never a month-level entry: the regular run's read does not see them.
        assertThat(payInputService.forPeriod(PERIOD).rows()).isEmpty();
    }

    @Test
    @DisplayName("Untagged, without an amount or with a quantity, a settlement kind is refused before any write")
    void untaggedSettlementKindIsRefused() throws SQLException {
        for (PayInputKind kind : new PayInputKind[] {PayInputKind.EXEMPT_PAYOUT, PayInputKind.TAX_DEDUCTION}) {
            assertThatThrownBy(() -> payInputService.record(new PayInputCommand(
                            employee, PERIOD, kind, null, Money.of("100"), "payroll", "untagged-" + kind)))
                    .isInstanceOf(PayInputService.ValidationException.class)
                    .satisfies(e -> assertThat(((PayInputService.ValidationException) e).fieldErrors())
                            .containsKey("kind"));
            assertThatThrownBy(() -> payInputService.record(new PayInputCommand(
                            employee, PERIOD, kind, null, null, "payroll", "no-amount-" + kind, UUID.randomUUID())))
                    .isInstanceOf(PayInputService.ValidationException.class)
                    .satisfies(e -> assertThat(((PayInputService.ValidationException) e).fieldErrors())
                            .containsKey("amount"));
        }
        assertThat(PayInputTestSchema.count("SELECT count(*) FROM core.pay_input WHERE tenant_id = ?", tenant))
                .isZero();
    }

    @Test
    @DisplayName(
            "POST /api/v1/pay-inputs: 400 for EXEMPT_PAYOUT and TAX_DEDUCTION, tagged or not, and nothing is written")
    void httpApiRefusesSettlementKinds() throws Exception {
        for (String kind : new String[] {"EXEMPT_PAYOUT", "TAX_DEDUCTION"}) {
            for (String runRef : new String[] {"", ", \"run_ref\": \"" + UUID.randomUUID() + "\""}) {
                String body =
                        """
                        {
                          "employee_id": "%s",
                          "period": "2026-04",
                          "kind": "%s",
                          "amount": 5000,
                          "source_ref": "http-%s"%s
                        }
                        """
                                .formatted(employee, kind, UUID.randomUUID(), runRef);

                mvc.perform(post("/api/v1/pay-inputs")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)
                                .header("X-Tenant-ID", tenant.toString())
                                .with(jwt().jwt(j ->
                                        j.subject(admin.toString()).claim("email", admin + "@payinput.test"))))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                        .andExpect(content().string(containsString("final settlement")));
            }
        }
        assertThat(PayInputTestSchema.count("SELECT count(*) FROM core.pay_input WHERE tenant_id = ?", tenant))
                .isZero();
    }
}
