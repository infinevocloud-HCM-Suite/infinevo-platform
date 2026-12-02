package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.hrms.attendance.HrmsAttendanceTestSchema;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-103 §6: row-level security on the four new tables. On a raw {@code app_user} connection another tenant sees
 * none of this tenant's rows, the tenant itself sees them, and no tenant bound sees nothing.
 */
class ExitRlsIT extends ExitItSupport {

    private static final String[] TABLES = {
        "hrms.employee_exit", "hrms.exit_clearance", "hrms.exit_checklist_item", "hrms.exit_setting"
    };

    @Test
    @DisplayName("Each table shows its rows to its own tenant only")
    void rowsStayInTheirTenant() throws Exception {
        confirmedExit();
        UUID other = HrmsAttendanceTestSchema.insertTenant("Exit RLS other " + UUID.randomUUID());

        for (String table : TABLES) {
            assertThat(visible(table, tenant))
                    .as("%s seen by its tenant", table)
                    .isPositive();
            assertThat(visible(table, other))
                    .as("%s rows seen by another tenant", table)
                    .isZero();
            assertThat(visibleUnbound(table))
                    .as("%s with no tenant bound", table)
                    .isZero();
        }
    }

    /** Rows of {@code tenant} an app_user connection bound to {@code boundTo} can see. */
    private long visible(String table, UUID boundTo) throws SQLException {
        try (Connection conn = HrmsAttendanceTestSchema.appConnection()) {
            HrmsAttendanceTestSchema.bindTenant(conn, boundTo);
            try (PreparedStatement ps =
                    conn.prepareStatement("SELECT count(*) FROM " + table + " WHERE tenant_id = ?")) {
                ps.setObject(1, tenant);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        }
    }

    private long visibleUnbound(String table) throws SQLException {
        try (Connection conn = HrmsAttendanceTestSchema.appConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM " + table);
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
