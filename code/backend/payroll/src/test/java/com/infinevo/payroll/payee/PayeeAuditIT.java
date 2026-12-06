package com.infinevo.payroll.payee;

import static com.infinevo.payroll.PayrollTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.employee.detail.BankAccountType;
import com.infinevo.core.employee.detail.PaymentMode;
import com.infinevo.core.employee.detail.TransferType;
import com.infinevo.payroll.PayrollTestSchema;
import com.infinevo.payroll.payee.audit.PayeeAuditTestApp;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-125.6 §7 and §9 — an outside payee's write reaches {@code core.audit_log} ({@code @Audited}) with the account
 * number, the IFSC and the PAN redacted: the columns keep the names the audit writer redacts
 * ({@code shared/audit/AuditWriter.java:58,74-75}).
 */
@SpringBootTest(classes = PayeeAuditTestApp.class)
class PayeeAuditIT extends AbstractIntegrationTest {

    private static final String ACCOUNT = "001234567890";
    private static final String IFSC = "SBIN0001234";
    private static final String PAN = "AAAFA1234B";

    @Autowired
    private PayeeRepository payees;

    @Autowired
    private PlatformTransactionManager transactions;

    @BeforeAll
    static void initSchema() throws Exception {
        PayrollTestSchema.apply();
        try (Connection conn = PayrollTestSchema.migrationConnection()) {
            if (!PayrollTestSchema.tableExists(conn, "core", "audit_log")) {
                PayrollTestSchema.executeResource(conn, "db/migration/core/V008__audit_log.sql");
            }
        }
        PayrollTestSchema.seedTenants();
    }

    @BeforeEach
    @AfterEach
    void clean() throws SQLException {
        TenantContext.clear();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement a = conn.prepareStatement(
                        "DELETE FROM core.audit_log WHERE entity_schema = 'payroll' AND entity_table = 'payee'");
                PreparedStatement p = conn.prepareStatement("DELETE FROM payroll.payee")) {
            a.executeUpdate();
            p.executeUpdate();
        }
    }

    @Test
    @DisplayName("an outside payee's insert is audited with the bank account number, IFSC and PAN redacted")
    void bankRedacted() throws SQLException {
        TenantContext.set(TENANT_A);
        UUID id = new TransactionTemplate(transactions).execute(status -> {
            Payee p = new Payee(TENANT_A, PayeeType.OUTSIDE, null, "tester");
            p.details(
                    "ABC Caterers",
                    PayeeConstitution.FIRM,
                    false,
                    null,
                    null,
                    null,
                    null,
                    "CONTRACTOR_OTHER",
                    null,
                    null,
                    null,
                    null);
            p.ownIdentity(
                    PAN,
                    PaymentMode.BANK_TRANSFER,
                    "ABC Caterers",
                    "State Bank of India",
                    IFSC,
                    ACCOUNT,
                    BankAccountType.CURRENT,
                    TransferType.NEFT);
            return payees.saveAndFlush(p).getId();
        });

        Map<String, String> values = newValues(id);
        assertThat(values).containsEntry("legal_name", "ABC Caterers");
        assertThat(values).containsEntry("bank_account_number", "***");
        assertThat(values).containsEntry("ifsc_code", "***");
        assertThat(values).containsEntry("pan", "***");
        assertThat(values.values()).doesNotContain(ACCOUNT, IFSC, PAN);
    }

    /** The {@code new_values} of the payee's INSERT audit row, read as the owner. */
    private static Map<String, String> newValues(UUID id) throws SQLException {
        Map<String, String> values = new LinkedHashMap<>();
        try (Connection conn = PayrollTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        """
                        SELECT kv.key, kv.value
                          FROM core.audit_log a, LATERAL jsonb_each_text(a.new_values) AS kv
                         WHERE a.tenant_id = ? AND a.entity_schema = 'payroll' AND a.entity_table = 'payee'
                           AND a.entity_id = ? AND a.operation = 'INSERT'
                        """)) {
            ps.setObject(1, TENANT_A);
            ps.setString(2, id.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    values.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        return values;
    }
}
