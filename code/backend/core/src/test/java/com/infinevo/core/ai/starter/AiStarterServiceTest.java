package com.infinevo.core.ai.starter;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.ai.help.HelpViewer;
import com.infinevo.core.ai.starter.AiStarter.Kind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-114.22 & W-126.4: permission-keyed starter selection over the shipped list. */
class AiStarterServiceTest {

    private static final List<AiStarter> SHIPPED = new AiStarterRegistry().all();

    private static HelpViewer viewer(Set<String> actions, Map<String, String> leaves) {
        return new HelpViewer(Set.copyOf(leaves.values()), actions, Set.of("custom-role"), Set.of(), leaves);
    }

    private static List<String> ids(List<AiStarter> list) {
        return list.stream().map(AiStarter::id).toList();
    }

    @Test
    @DisplayName("an employee with only the W-114.4 tools: leave left and holidays; nothing for a tool not built")
    void onlyOfferedTools() {
        List<AiStarter> out = AiStarterService.pick(
                SHIPPED,
                Set.of("core.my_leave_balances", "core.holidays"),
                viewer(Set.of("core.employee.read_own"), Map.of()));
        assertThat(ids(out)).containsExactly("leave-left", "holidays-next");
    }

    @Test
    @DisplayName("once the payslip tools are offered, the two payslip starters appear with no change here")
    void newPartAppears() {
        List<AiStarter> out = AiStarterService.pick(
                SHIPPED,
                Set.of("core.my_leave_balances", "core.holidays", "payroll.explain_payslip", "payroll.explain_tds"),
                viewer(Set.of("core.employee.read_own"), Map.of()));
        assertThat(ids(out)).containsExactly("leave-left", "payslip-explain", "tds-change", "holidays-next");
    }

    @Test
    @DisplayName("a starter whose screen is not in the caller's menu is hidden; in the menu it shows")
    void screenKeyMustBeInTheMenu() {
        Set<String> offered = Set.of("core.search_help", "core.setup_status", "core.my_role_guide", "core.find_screen");
        List<AiStarter> without = AiStarterService.pick(
                SHIPPED, offered, viewer(Set.of("core.tenant.manage"), Map.of("core.users", "/admin/users")));
        assertThat(ids(without)).contains("setup-left", "invite-hr").doesNotContain("statutory-howto", "go-roles");

        List<AiStarter> with = AiStarterService.pick(
                SHIPPED,
                offered,
                viewer(
                        Set.of("core.tenant.manage"),
                        Map.of("core.users", "/admin/users", "payroll.settings", "/payroll/settings")));
        assertThat(ids(with)).contains("statutory-howto");
    }

    @Test
    @DisplayName("W-126.4: a custom role holding hrms.exit.manage sees the HR starters")
    void customRoleWithExitManageSeesHrStarters() {
        List<AiStarter> out = AiStarterService.pick(
                SHIPPED, Set.of("core.team_on_leave", "core.joiners"), viewer(Set.of("hrms.exit.manage"), Map.of()));
        assertThat(ids(out)).containsExactly("leave-today", "joiners-month");
    }

    @Test
    @DisplayName("a caller holding only self-service actions sees only employee starters")
    void ownPermissionsOnly() {
        List<AiStarter> out = AiStarterService.pick(
                SHIPPED,
                Set.of("core.my_leave_balances", "core.holidays", "core.my_role_guide"),
                viewer(Set.of("core.employee.read_own"), Map.of()));
        assertThat(ids(out)).containsExactly("leave-left", "holidays-next");
    }

    @Test
    @DisplayName("action groups alternate in round-robin order; never more than six")
    void ordering() {
        Set<String> everything = SHIPPED.stream().map(AiStarter::toolName).collect(Collectors.toSet());
        Map<String, String> menu = Map.of(
                "core.leave.types", "/leave/types",
                "core.leave.allocations", "/leave/allocations");

        List<AiStarter> out = AiStarterService.pick(
                SHIPPED, everything, viewer(Set.of("core.employee.create", "core.approval.decide"), menu));

        assertThat(out).hasSize(6);
        assertThat(out)
                .extracting(AiStarter::group)
                .containsExactly("hr_ops", "team_approval", "hr_ops", "team_approval", "hr_ops", "team_approval");

        List<AiStarter> employeeOnly =
                AiStarterService.pick(SHIPPED, everything, viewer(Set.of("core.employee.read_own"), Map.of()));
        assertThat(employeeOnly).hasSize(6).allSatisfy(s -> assertThat(s.group())
                .isEqualTo("self_service"));
    }

    @Test
    @DisplayName("no matching actions or nothing offered yields an empty list")
    void noActionsAndNoTools() {
        List<AiStarter> out = AiStarterService.pick(
                SHIPPED, Set.of("core.find_screen"), viewer(Set.of(), Map.of("payroll.runs", "/payroll/runs")));
        assertThat(out).isEmpty();
        assertThat(AiStarterService.pick(SHIPPED, Set.of(), viewer(Set.of("core.employee.create"), Map.of())))
                .isEmpty();
        assertThat(SHIPPED).extracting(AiStarter::kind).contains(Kind.QUESTION, Kind.TASK);
    }
}
