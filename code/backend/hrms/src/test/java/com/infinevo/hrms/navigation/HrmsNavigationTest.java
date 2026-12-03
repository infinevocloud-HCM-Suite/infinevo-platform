package com.infinevo.hrms.navigation;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.holiday.HolidayCalendarController;
import com.infinevo.core.navigation.NavigationCatalogue.ItemDefinition;
import com.infinevo.core.overtime.OvertimeController;
import com.infinevo.core.payinput.PayInputController;
import com.infinevo.hrms.attendance.AttendancePreferenceController;
import com.infinevo.hrms.attendance.ClockController;
import com.infinevo.hrms.attendance.RegularizationController;
import com.infinevo.hrms.dashboard.HrmsDashboardController;
import com.infinevo.hrms.overtime.OvertimeRequestController;
import com.infinevo.hrms.project.ProjectController;
import com.infinevo.hrms.timesheet.TimesheetController;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * W-42.1 §5 and W-48.1 §4: HRMS's menu items are backed by real endpoints, with the module (and, where the endpoint
 * takes one action, the action) that endpoint enforces.
 *
 * <p>The boot-time {@code NavigationCatalogueValidator} refuses to start the application when a leaf's endpoint has no
 * {@code GET} mapping, but it only runs inside the whole application. This asks the same question of the controller
 * directly, so a renamed path or a changed guard fails here, in the module's own build, and not at the next boot.
 */
class HrmsNavigationTest {

    private final List<ItemDefinition> items = HrmsNavigation.LEAVES;

    @Test
    @DisplayName("D-110: HRMS contributes top-level dashboard plus one group holding operational screens")
    void contributesDashboardAndGroup() {
        List<ItemDefinition> contributed = new HrmsNavigation().items();
        assertThat(contributed).containsExactly(HrmsNavigation.DASHBOARD, HrmsNavigation.GROUP);
        ItemDefinition group = contributed.get(1);
        assertThat(group.key()).isEqualTo("hrms");
        assertThat(group.labelKey()).isEqualTo("nav.hrms");
        assertThat(group.requiredModule()).isEqualTo(PlatformModule.HRMS);
        assertThat(group.requiredAction()).isNull();
        assertThat(group.children()).containsExactlyElementsOf(items);
        assertThat(group.path()).isEqualTo(items.get(0).path());
    }

    @Test
    @DisplayName("HRMS contributes dashboard plus seventeen group items, as the specs' tables say")
    void groupItemsPlusDashboard() {
        assertItem(
                HrmsNavigation.DASHBOARD,
                "hrms.dashboard",
                "nav.hrms.dashboard",
                "/hrms/dashboard",
                "/api/v1/hrms/dashboard",
                "hrms.project.read_own");
        assertThat(items).hasSize(17);
        assertItem(
                items.get(0),
                "hrms.timesheets",
                "nav.hrms.timesheets",
                "/hrms/timesheets",
                "/api/v1/hrms/timesheets/mine",
                "hrms.timesheet.read_own");
        assertItem(
                items.get(1),
                "hrms.projects",
                "nav.hrms.projects",
                "/hrms/projects",
                "/api/v1/hrms/projects",
                "hrms.project.manage");
        assertItem(
                items.get(2),
                "hrms.my_work",
                "nav.hrms.my_work",
                "/hrms/my-work",
                "/api/v1/hrms/projects/mine",
                "hrms.project.read_own");
        assertItem(
                items.get(3),
                "hrms.timesheet_review",
                "nav.hrms.timesheet_review",
                "/hrms/timesheet-review",
                "/api/v1/hrms/timesheets/managed",
                "hrms.timesheet.approve");
        assertItem(
                items.get(4),
                "hrms.attendance",
                "nav.hrms.attendance",
                "/hrms/attendance",
                "/api/v1/hrms/attendance/today",
                "hrms.attendance.mark");
        assertItem(
                items.get(5),
                "hrms.attendance_log",
                "nav.hrms.attendance_log",
                "/hrms/attendance-log",
                "/api/v1/hrms/attendance/sessions",
                "core.attendance.read");
        assertItem(
                items.get(6),
                "hrms.attendance_settings",
                "nav.hrms.attendance_settings",
                "/hrms/attendance-settings",
                "/api/v1/hrms/attendance/preferences",
                "core.attendance.manage");
        assertItem(
                items.get(7),
                "hrms.regularizations",
                "nav.hrms.regularizations",
                "/hrms/regularizations",
                "/api/v1/hrms/attendance/regularizations/mine",
                "core.attendance.read_own");
        assertItem(
                items.get(8),
                "hrms.overtime_requests",
                "nav.hrms.overtime_requests",
                "/hrms/overtime-requests",
                "/api/v1/hrms/overtime-requests/mine",
                "hrms.overtime.request");
        assertItem(
                items.get(9),
                "hrms.holidays",
                "nav.holidays",
                "/holidays",
                "/api/v1/holiday-calendars",
                "core.holiday.read");
        assertItem(
                items.get(10),
                "hrms.regularizations_all",
                "nav.hrms.regularizations_all",
                "/hrms/regularizations/all",
                "/api/v1/hrms/attendance/regularizations",
                "core.attendance.read");
        assertItem(
                items.get(11),
                "hrms.overtime_all",
                "nav.hrms.overtime_all",
                "/hrms/overtime-requests/all",
                "/api/v1/overtime",
                "core.overtime.read");
        assertItem(
                items.get(12),
                "hrms.loss_of_pay",
                "nav.hrms.loss_of_pay",
                "/hrms/loss-of-pay",
                "/api/v1/pay-inputs",
                "core.pay_input.write");
        assertThat(items.get(12)).isSameAs(HrmsNavigation.LOSS_OF_PAY);
    }

    @Test
    @DisplayName("W-103.6: Exits for HR or a manager and Exit settings for HR close the group, each a guarded GET")
    void exitItems() {
        assertItem(
                items.get(13), "hrms.exits", "nav.hrms.exits", "/hrms/exits", "/api/v1/hrms/exits", "hrms.exit.read");
        assertThat(HrmsNavigation.EXITS.anyOf()).containsExactly("hrms.exit.approve");
        assertItem(
                items.get(14),
                "hrms.exit_settings",
                "nav.hrms.exit_settings",
                "/hrms/exit-settings",
                "/api/v1/hrms/exit-settings",
                "hrms.exit.manage");
        assertGuardedGet(com.infinevo.hrms.exit.ExitController.class, HrmsNavigation.EXITS);
        assertGuardedGet(com.infinevo.hrms.exit.ExitSettingController.class, HrmsNavigation.EXIT_SETTINGS);
        assertThat(HrmsNavigation.EXITS.admits(Set.of("hrms.exit.approve")))
                .as("manager")
                .isTrue();
        assertThat(HrmsNavigation.EXITS.admits(Set.of("hrms.exit.read_own")))
                .as("employee")
                .isFalse();
    }

    @Test
    @DisplayName(
            "W-106.1: Performance cycles for HR and Team reviews for a manager follow the exits, each a guarded GET")
    void performanceItems() {
        assertItem(
                items.get(15),
                "hrms.performance_cycles",
                "nav.hrms.performance_cycles",
                "/hrms/performance-cycles",
                "/api/v1/performance/cycles",
                "hrms.performance.manage");
        assertItem(
                items.get(16),
                "hrms.performance_reviews",
                "nav.hrms.performance_reviews",
                "/hrms/performance-reviews",
                "/api/v1/performance/reviews/team",
                "hrms.performance.review_team");
        assertGuardedGet(
                com.infinevo.hrms.performance.PerformanceCycleController.class, HrmsNavigation.PERFORMANCE_CYCLES);
        assertGuardedGet(
                com.infinevo.hrms.performance.PerformanceReviewController.class, HrmsNavigation.PERFORMANCE_REVIEWS);
        assertThat(HrmsNavigation.PERFORMANCE_CYCLES.admits(Set.of("hrms.performance.read_own")))
                .as("employee")
                .isFalse();
    }

    @Test
    @DisplayName("D-140: loss of pay sits right after everyone's overtime and reads core's pay input list")
    void lossOfPayFollowsOvertimeAllAndIsARealGet() {
        assertThat(items.indexOf(HrmsNavigation.LOSS_OF_PAY)).isEqualTo(items.indexOf(HrmsNavigation.OVERTIME_ALL) + 1);
        // The menu shows the item to whoever may record a pay input; the list it reads is guarded by read, which
        // every role holding write also holds (V177 payroll-officer, V189 hr).
        Method list = getMapping(PayInputController.class, HrmsNavigation.LOSS_OF_PAY.targetEndpoint());
        assertThat(list.getAnnotation(RequiresAction.class).value()).isEqualTo("core.pay_input.read");
    }

    @Test
    @DisplayName("D-72: HR reaches everyone's regularizations and overtime from GETs guarded by the item's action")
    void allRequestListsAreGuardedGets() {
        Method regularizations =
                getMapping(RegularizationController.class, items.get(10).targetEndpoint());
        assertThat(regularizations.getAnnotation(RequiresAction.class).value()).isEqualTo("core.attendance.read");
        assertThat(RegularizationController.class
                        .getAnnotation(RequiresModule.class)
                        .value())
                .isEqualTo(PlatformModule.HRMS);
        // Everyone's overtime is core's list (W-68); the menu item still sits under HRMS.
        Method overtime = getMapping(OvertimeController.class, items.get(11).targetEndpoint());
        assertThat(overtime.getAnnotation(RequiresAction.class).value()).isEqualTo("core.overtime.read");
    }

    @Test
    @DisplayName(
            "W-48.5 / W-48.6: dashboard, regularizations, overtime requests and holidays are GETs guarded by the item's action")
    void requestAndDashboardEndpointsAreReal() {
        assertGuardedGet(HrmsDashboardController.class, HrmsNavigation.DASHBOARD);
        assertGuardedGet(RegularizationController.class, items.get(7));
        assertGuardedGet(OvertimeRequestController.class, items.get(8));
        assertGuardedGet(HolidayCalendarController.class, items.get(9));
    }

    @Test
    @DisplayName("D-76: managers and HR see the dashboard too - by team or approve actions, each one the GET admits")
    void dashboardShowsForTeamAndApproveActions() {
        ItemDefinition dashboard = HrmsNavigation.DASHBOARD;
        assertThat(dashboard.requiredAction()).isEqualTo("hrms.project.read_own");
        assertThat(dashboard.anyOf())
                .containsExactly("hrms.project.read_team", "hrms.timesheet.read_team", "hrms.timesheet.approve");

        assertThat(dashboard.admits(Set.of("hrms.project.read_own")))
                .as("employee")
                .isTrue();
        assertThat(dashboard.admits(Set.of("hrms.project.read_team", "hrms.timesheet.approve")))
                .as("seeded manager")
                .isTrue();
        assertThat(dashboard.admits(Set.of("hrms.timesheet.read", "hrms.timesheet.approve", "hrms.project.read")))
                .as("seeded hr")
                .isTrue();
        assertThat(dashboard.admits(Set.of("payroll.run.read", "core.org.read")))
                .as("finance")
                .isFalse();

        RequiresAction guard = getMapping(HrmsDashboardController.class, dashboard.targetEndpoint())
                .getAnnotation(RequiresAction.class);
        Set<String> admitted = new HashSet<>(Arrays.asList(guard.anyOf()));
        admitted.add(guard.value());
        assertThat(admitted)
                .as("every code that shows the item opens its endpoint, or the menu leads to a 403")
                .containsAll(dashboard.actions());
    }

    private static void assertGuardedGet(Class<?> controller, ItemDefinition item) {
        Method target = getMapping(controller, item.targetEndpoint());
        RequiresAction action = target.getAnnotation(RequiresAction.class);
        if (action == null) {
            action = controller.getAnnotation(RequiresAction.class);
        }
        assertThat(action.value()).isEqualTo(item.requiredAction());
        assertThat(action.anyOf()).contains(item.anyOf().toArray(String[]::new));
        RequiresModule module = controller.getAnnotation(RequiresModule.class);
        if (module != null) {
            assertThat(module.value()).isEqualTo(item.requiredModule());
        }
    }

    @Test
    @DisplayName("W-48.3 / W-48.4: every new item's targetEndpoint is a GET of its controller under HRMS")
    void newItemsEndpointsAreReal() {
        assertThat(getMapping(TimesheetController.class, items.get(3).targetEndpoint()))
                .isNotNull();
        assertThat(getMapping(ClockController.class, items.get(4).targetEndpoint()))
                .isNotNull();
        assertThat(getMapping(ClockController.class, items.get(5).targetEndpoint()))
                .isNotNull();
        assertThat(getMapping(AttendancePreferenceController.class, items.get(6).targetEndpoint()))
                .isNotNull();
        for (ItemDefinition item : items) {
            assertThat(item.requiredModule()).isEqualTo(PlatformModule.HRMS);
        }
    }

    @Test
    @DisplayName("Timesheets: a GET of TimesheetController, behind the same module and action")
    void timesheetsEndpointIsRealAndGuardedAsTheItemSays() {
        ItemDefinition item = items.get(0);
        Method target = getMapping(TimesheetController.class, item.targetEndpoint());
        assertThat(target.getAnnotation(RequiresAction.class).value())
                .as("the action the endpoint enforces is the one the menu hides the item by")
                .isEqualTo(item.requiredAction());
        assertThat(TimesheetController.class.getAnnotation(RequiresModule.class).value())
                .isEqualTo(item.requiredModule());
    }

    @Test
    @DisplayName("Projects: a GET of ProjectController under HRMS (menu action is manage, which hr and manager hold)")
    void projectsEndpointIsReal() {
        ItemDefinition item = items.get(1);
        assertThat(getMapping(ProjectController.class, item.targetEndpoint())).isNotNull();
        assertThat(ProjectController.class.getAnnotation(RequiresModule.class).value())
                .isEqualTo(item.requiredModule());
    }

    @Test
    @DisplayName("My work: a GET of ProjectController, behind the same module and action")
    void myWorkEndpointIsRealAndGuardedAsTheItemSays() {
        ItemDefinition item = items.get(2);
        Method target = getMapping(ProjectController.class, item.targetEndpoint());
        assertThat(target.getAnnotation(RequiresAction.class).value()).isEqualTo(item.requiredAction());
        assertThat(ProjectController.class.getAnnotation(RequiresModule.class).value())
                .isEqualTo(item.requiredModule());
    }

    private static void assertItem(
            ItemDefinition item, String key, String label, String path, String endpoint, String action) {
        assertThat(item.key()).isEqualTo(key);
        assertThat(item.labelKey()).isEqualTo(label);
        assertThat(item.path()).isEqualTo(path);
        assertThat(item.targetEndpoint()).isEqualTo(endpoint);
        assertThat(item.requiredModule()).isEqualTo(PlatformModule.HRMS);
        assertThat(item.requiredAction()).isEqualTo(action);
    }

    private static Method getMapping(Class<?> controller, String endpoint) {
        RequestMapping req = controller.getAnnotation(RequestMapping.class);
        String base = (req != null && req.value().length > 0) ? req.value()[0] : "";
        return Arrays.stream(controller.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(GetMapping.class))
                .filter(m -> {
                    // A bare @GetMapping maps the base path itself.
                    String[] paths = m.getAnnotation(GetMapping.class).value();
                    return Arrays.stream(paths.length == 0 ? new String[] {""} : paths)
                            .anyMatch(p -> (base + p).equals(endpoint));
                })
                .findFirst()
                .orElseThrow(() -> new AssertionError("no GET mapping serves " + endpoint));
    }
}
