package com.infinevo.hrms.exit;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The experience and the relieving letter (W-103.5 §8). Each opens only when its rule allows; before then it is a
 * {@code 409} with the reason. The first opening stores the date printed on it, so every reprint matches. HR opens
 * any exit's letters; the leaver opens their own through {@code /me}.
 */
@Service
public class ExitLetterService {

    private static final Logger log = LoggerFactory.getLogger(ExitLetterService.class);

    private final EmployeeExitRepository exits;
    private final ExitViews views;
    private final ExitPeople people;
    private final ExitSettingRepository settings;
    private final JdbcTemplate jdbc;

    public ExitLetterService(
            EmployeeExitRepository exits,
            ExitViews views,
            ExitPeople people,
            ExitSettingRepository settings,
            JdbcTemplate jdbc) {
        this.exits = Objects.requireNonNull(exits, "exits must not be null");
        this.views = Objects.requireNonNull(views, "views must not be null");
        this.people = Objects.requireNonNull(people, "people must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
    }

    /** One letter of any exit, for {@code hrms.exit.manage}. */
    @Transactional
    public ExitLetterResponse letter(UUID exitId, String kind) {
        ExitLetterKind letterKind = ExitLetterKind.fromPath(kind);
        UUID tenantId = TenantContext.require();
        EmployeeExit exit = exitId == null
                ? null
                : exits.findByTenantIdAndId(tenantId, exitId).orElse(null);
        if (exit == null) {
            throw new ExitNotFoundException("No exit " + exitId + " in this tenant");
        }
        return open(exit, letterKind);
    }

    /** One letter of the signed-in employee's own exit. */
    @Transactional
    public ExitLetterResponse ownLetter(String kind) {
        ExitLetterKind letterKind = ExitLetterKind.fromPath(kind);
        UUID tenantId = TenantContext.require();
        EmployeeResponse me = people.me()
                .orElseThrow(() -> new AccessDeniedException("No employee profile linked to current user account"));
        EmployeeExit exit = exits.findFirstByTenantIdAndEmployeeIdAndStatusIn(tenantId, me.id(), ExitStatus.LIVE)
                .orElseThrow(() -> new ExitNotFoundException("You have no exit"));
        return open(exit, letterKind);
    }

    private ExitLetterResponse open(EmployeeExit exit, ExitLetterKind kind) {
        boolean payroll = views.payrollModule();
        FinalSettlementFacts.FinalSettlement settlement = views.settlementOf(exit);
        ExitLetterState state = views.letters(exit, settlement, payroll).stream()
                .filter(s -> s.kind() == kind)
                .findFirst()
                .orElseThrow();
        if (!state.available()) {
            throw new ExitConflictException(state.notReadyReason());
        }
        LocalDate issuedOn = exit.letterIssued(kind, people.today());
        exits.saveAndFlush(exit);
        return ExitLetterBuilder.build(kind, exit, facts(exit, payroll), issuedOn);
    }

    private ExitLetterBuilder.Facts facts(EmployeeExit exit, boolean payroll) {
        UUID tenantId = exit.getTenantId();
        EmployeeResponse employee =
                people.employees(List.of(exit.getEmployeeId())).get(exit.getEmployeeId());
        String fullName = people.names(List.of(exit.getEmployeeId())).get(exit.getEmployeeId());
        if (fullName == null && employee != null) {
            fullName = String.join(
                            " ",
                            java.util.stream.Stream.of(employee.firstName(), employee.middleName(), employee.lastName())
                                    .filter(p -> p != null && !p.isBlank())
                                    .toList())
                    .strip();
        }
        ExitSetting setting = settings.findByTenantId(tenantId).orElse(null);
        return new ExitLetterBuilder.Facts(
                employee == null ? null : employee.firstName(),
                fullName == null || fullName.isBlank() ? "the employee" : fullName,
                employee == null ? null : employee.employeeNumber(),
                employee == null ? null : employee.dateOfJoining(),
                employee == null ? null : name("core.designation", tenantId, employee.designationId()),
                employee == null ? null : name("core.department", tenantId, employee.departmentId()),
                one("SELECT name FROM core.tenant WHERE tenant_id = ?", tenantId),
                address(tenantId),
                setting == null ? null : setting.getSignatoryName(),
                setting == null ? ExitSetting.DEFAULT_TITLE : setting.getSignatoryTitle(),
                payroll);
    }

    /** The name of a designation or department of the tenant, or null. */
    private String name(String table, UUID tenantId, UUID id) {
        if (id == null) {
            return null;
        }
        return one("SELECT name FROM " + table + " WHERE tenant_id = ? AND id = ?", tenantId, id);
    }

    private String one(String sql, Object... args) {
        try {
            return jdbc.query(sql, rs -> rs.next() ? rs.getString(1) : null, args);
        } catch (DataAccessException e) {
            log.warn("Letter fact not read ({}): {}", sql, e.toString());
            return null;
        }
    }

    /** The address of the work location marked as the filing address, if any (W-103 §8). */
    private List<String> address(UUID tenantId) {
        try {
            List<String> lines = jdbc.query(
                    "SELECT address_line1, address_line2, city, state, zip_code FROM core.work_location"
                            + " WHERE tenant_id = ? AND is_filing_address",
                    rs -> rs.next()
                            ? ExitLetterBuilder.addressLines(
                                    rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5))
                            : List.<String>of(),
                    tenantId);
            return lines == null ? List.of() : lines;
        } catch (DataAccessException e) {
            log.warn("Filing address not read for the letter of tenant {}: {}", tenantId, e.toString());
            return List.of();
        }
    }
}
