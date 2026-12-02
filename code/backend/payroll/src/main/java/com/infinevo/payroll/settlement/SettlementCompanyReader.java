package com.infinevo.payroll.settlement;

import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The company name printed at the top of a settlement statement (W-90 §10), read from
 * {@code core.tenant} as the payslip reads it ({@code PayslipServiceImpl}). The payslip carries a name
 * and no address, so the statement does the same. Unlike the payslip there is no stand-in name: a
 * company whose name cannot be read gets no company block, never another company's name.
 */
@Component
public class SettlementCompanyReader {

    private static final Logger log = LoggerFactory.getLogger(SettlementCompanyReader.class);

    private final JdbcTemplate jdbcTemplate;

    public SettlementCompanyReader(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    /**
     * Null when the tenant has no name on record. In a transaction of its own when none is open: the
     * tenant binding lives in a transaction, and a settlement is often built with none open.
     */
    @Transactional(readOnly = true)
    public SettlementResponse.Company company(UUID tenantId) {
        if (tenantId == null) {
            return null;
        }
        try {
            String name = jdbcTemplate.query(
                    "SELECT name FROM core.tenant WHERE tenant_id = ?",
                    rs -> rs.next() ? rs.getString(1) : null,
                    tenantId);
            return name == null || name.isBlank() ? null : new SettlementResponse.Company(name.strip());
        } catch (DataAccessException e) {
            log.warn("Company name not read for the settlement statement of tenant {}", tenantId, e);
            return null;
        }
    }
}
