package com.infinevo.payroll.payee.audit;

import com.infinevo.shared.audit.AuditIntegratorConfig;
import com.infinevo.shared.audit.AuditWriter;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * The Spring context {@code PayeeAuditIT} runs in: the payee entities and repositories <em>with</em> the audit listener
 * (W-125.6 §9, "bank details of vendors leak into the audit log"). Separate from {@code PayrollTestApp} for the reason
 * {@code CoreAuditTestApp} gives: the listener is on for a whole context or off, and every other payroll IT would then
 * write to {@code core.audit_log}. {@code PayrollTestApp}'s scan skips this class ({@code @SpringBootConfiguration}).
 * No component scan: the writer and the listener are imported by name.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@EntityScan(basePackages = {"com.infinevo.payroll.payee", "com.infinevo.shared.audit"})
@EnableJpaRepositories(basePackages = {"com.infinevo.payroll.payee", "com.infinevo.shared.audit"})
@Import({AuditWriter.class, AuditIntegratorConfig.class})
public class PayeeAuditTestApp {}
