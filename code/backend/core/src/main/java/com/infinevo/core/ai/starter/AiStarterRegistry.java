package com.infinevo.core.ai.starter;

import com.infinevo.core.ai.starter.AiStarter.Kind;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * The shipped starters (W-114.22, W-126.4), keyed by action group and required permissions rather than role codes.
 */
@Component
public class AiStarterRegistry {

    static final int MAX_LABEL = 40;

    /** Action groups in round-robin order: narrower administrative/operational duties first, self-service last. */
    static final List<String> GROUP_ORDER = List.of("admin", "payroll_ops", "hr_ops", "team_approval", "self_service");

    private static final Pattern TOOL_NAME = Pattern.compile("^(core|hrms|payroll)\\.[a-z][a-z0-9]*(_[a-z0-9]+)*$");

    private static final List<String> EMPLOYEE_ACTIONS = List.of("core.employee.read_own", "hrms.leave.apply");
    private static final List<String> MANAGER_ACTIONS = List.of("core.approval.decide", "core.leave.read_team");
    private static final List<String> HR_ACTIONS = List.of(
            "core.employee.create",
            "core.leave_type.manage",
            "hrms.exit.manage",
            "core.letter_template.manage",
            "core.leave.read");
    private static final List<String> PAYROLL_ACTIONS =
            List.of("payroll.run.read", "payroll.salary.read", "payroll.run.execute");
    private static final List<String> ADMIN_ACTIONS = List.of("core.tenant.manage", "core.role.manage");
    private static final List<String> ROLE_MANAGE_ACTIONS = List.of("core.role.manage");

    static final List<AiStarter> SHIPPED = List.of(
            // Self-service
            q(
                    "leave-left",
                    "How many leave days do I have left?",
                    "core.my_leave_balances",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            q(
                    "payslip-explain",
                    "Explain my last payslip",
                    "payroll.explain_payslip",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            q(
                    "tds-change",
                    "Why did my TDS change this month?",
                    "payroll.explain_tds",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            q(
                    "holidays-next",
                    "Which holidays are coming up?",
                    "core.holidays",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            t(
                    "leave-apply",
                    "Apply leave for me",
                    "core.propose_leave_request",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            t(
                    "wfh-request",
                    "Request work from home",
                    "core.propose_wfh_request",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            t(
                    "leave-cancel",
                    "Cancel one of my leave requests",
                    "core.propose_leave_cancel",
                    null,
                    "self_service",
                    EMPLOYEE_ACTIONS),
            // Approvals / Team management
            q(
                    "approvals-waiting",
                    "What is waiting for my approval?",
                    "core.my_pending_approvals",
                    null,
                    "team_approval",
                    MANAGER_ACTIONS),
            q(
                    "team-leave-week",
                    "Who in my team is on leave this week?",
                    "core.team_on_leave",
                    null,
                    "team_approval",
                    MANAGER_ACTIONS),
            q(
                    "manager-guide",
                    "What can I do as a manager here?",
                    "core.my_role_guide",
                    null,
                    "team_approval",
                    MANAGER_ACTIONS),
            // HR operations
            q("leave-today", "Who is on leave today?", "core.team_on_leave", null, "hr_ops", HR_ACTIONS),
            q("joiners-month", "Who joined this month?", "core.joiners", null, "hr_ops", HR_ACTIONS),
            q(
                    "leave-type-howto",
                    "How do I add a leave type?",
                    "core.search_help",
                    "core.leave.types",
                    "hr_ops",
                    HR_ACTIONS),
            q("hr-month-end", "What should HR do before month end?", "core.my_role_guide", null, "hr_ops", HR_ACTIONS),
            t("employee-add", "Add a new employee", "core.propose_employee_create", null, "hr_ops", HR_ACTIONS),
            t(
                    "go-leave-allocations",
                    "Take me to leave allocations",
                    "core.find_screen",
                    "core.leave.allocations",
                    "hr_ops",
                    HR_ACTIONS),
            q(
                    "letter-fields",
                    "Which fields can a letter use?",
                    "core.letter_fields",
                    "core.settings.letters",
                    "hr_ops",
                    HR_ACTIONS),
            // Payroll operations
            q(
                    "payrun-summary",
                    "Summarise this month's pay run",
                    "payroll.payrun_summary",
                    null,
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            q(
                    "payrun-changes",
                    "What changed in this pay run?",
                    "payroll.pay_run_changes",
                    null,
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            q(
                    "payrun-zero-pay",
                    "Who has zero or negative pay?",
                    "payroll.payrun_summary",
                    null,
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            q(
                    "payrun-next-step",
                    "What is my next step on this run?",
                    "payroll.payrun_next_step",
                    null,
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            t("go-payruns", "Take me to the pay runs", "core.find_screen", "payroll.runs", "payroll", PAYROLL_ACTIONS),
            t(
                    "go-components",
                    "Take me to salary components",
                    "core.find_screen",
                    "payroll.components",
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            q(
                    "revision-explain",
                    "Explain a salary revision",
                    "payroll.explain_salary_revision",
                    null,
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            q(
                    "bonus-status",
                    "When is an employee's bonus paid?",
                    "payroll.variable_pay_status",
                    null,
                    "payroll_ops",
                    PAYROLL_ACTIONS),
            // Tenant administration
            q("setup-left", "What is left to set up?", "core.setup_status", null, "admin", ADMIN_ACTIONS),
            q("invite-hr", "How do I invite my HR team?", "core.search_help", "core.users", "admin", ADMIN_ACTIONS),
            q("roles-what", "What can each role do?", "core.my_role_guide", "core.roles", "admin", ADMIN_ACTIONS),
            q(
                    "statutory-howto",
                    "How do I set up statutory details?",
                    "core.search_help",
                    "payroll.settings",
                    "admin",
                    ADMIN_ACTIONS),
            t(
                    "go-company",
                    "Take me to the company profile",
                    "core.find_screen",
                    "core.settings.company",
                    "admin",
                    ADMIN_ACTIONS),
            t("go-roles", "Take me to roles", "core.find_screen", "core.roles", "admin", ADMIN_ACTIONS),
            // W-126.6: only a caller who may change roles
            t(
                    "role-from-existing",
                    "Make a new role from an existing one",
                    "core.propose_role_create",
                    "core.roles",
                    "admin",
                    ROLE_MANAGE_ACTIONS));

    private final List<AiStarter> starters;

    public AiStarterRegistry() {
        this(SHIPPED);
    }

    /** For tests: another list, checked the same way. */
    AiStarterRegistry(List<AiStarter> starters) {
        this.starters = List.copyOf(check(starters));
    }

    /** Every starter, in registry order. */
    public List<AiStarter> all() {
        return starters;
    }

    /** The rule 7 checks; throws {@link IllegalStateException} naming the first bad starter. */
    static List<AiStarter> check(List<AiStarter> starters) {
        Objects.requireNonNull(starters, "starters must not be null");
        Set<String> ids = new HashSet<>();
        for (AiStarter s : starters) {
            if (s.id() == null || s.id().isBlank() || !ids.add(s.id())) {
                throw new IllegalStateException("AI starter id missing or used twice: " + s.id());
            }
            if (s.label() == null || s.label().isBlank() || s.label().length() > MAX_LABEL) {
                throw new IllegalStateException(
                        "AI starter " + s.id() + " needs a label of 1 to " + MAX_LABEL + " characters");
            }
            if (s.prompt() == null || s.prompt().isBlank() || s.kind() == null) {
                throw new IllegalStateException("AI starter " + s.id() + " needs a prompt and a kind");
            }
            if (s.toolName() == null || !TOOL_NAME.matcher(s.toolName()).matches()) {
                throw new IllegalStateException(
                        "AI starter " + s.id() + " names a tool not in module.verb_noun form: " + s.toolName());
            }
        }
        return starters;
    }

    private static AiStarter q(
            String id, String label, String tool, String screenKey, String group, List<String> requiredActions) {
        return new AiStarter(id, label, label, Kind.QUESTION, tool, screenKey, group, requiredActions);
    }

    private static AiStarter t(
            String id, String label, String tool, String screenKey, String group, List<String> requiredActions) {
        return new AiStarter(id, label, label, Kind.TASK, tool, screenKey, group, requiredActions);
    }
}
