package com.infinevo.hrms.navigation;

import com.infinevo.core.navigation.NavigationCatalogue.ItemDefinition;
import com.infinevo.core.navigation.NavigationContributor;
import com.infinevo.shared.entitlement.PlatformModule;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * HRMS's menu items (W-42.1 §5). Each is here because its screen is in this module: the boot-time catalogue check
 * ({@code NavigationCatalogueValidator}) refuses an item whose {@code targetEndpoint} has no {@code GET} mapping.
 */
@Component
public class HrmsNavigation implements NavigationContributor {

    /** The caller's timesheets: {@code TimesheetController}'s {@code GET /api/v1/hrms/timesheets/mine}. */
    public static final ItemDefinition TIMESHEETS = new ItemDefinition(
            "hrms.timesheets",
            "nav.hrms.timesheets",
            "/hrms/timesheets",
            "/api/v1/hrms/timesheets/mine",
            PlatformModule.HRMS,
            "hrms.timesheet.read_own");

    /** Every project the caller manages or may read: {@code ProjectController}'s {@code GET /api/v1/hrms/projects}. */
    public static final ItemDefinition PROJECTS = new ItemDefinition(
            "hrms.projects",
            "nav.hrms.projects",
            "/hrms/projects",
            "/api/v1/hrms/projects",
            PlatformModule.HRMS,
            "hrms.project.manage");

    /** The caller's own projects and tasks: {@code ProjectController}'s {@code GET /api/v1/hrms/projects/mine}. */
    public static final ItemDefinition MY_WORK = new ItemDefinition(
            "hrms.my_work",
            "nav.hrms.my_work",
            "/hrms/my-work",
            "/api/v1/hrms/projects/mine",
            PlatformModule.HRMS,
            "hrms.project.read_own");

    /** Weeks on the caller's projects to approve (W-48.3): {@code TimesheetController}'s {@code GET /api/v1/hrms/timesheets/managed}. */
    public static final ItemDefinition TIMESHEET_REVIEW = new ItemDefinition(
            "hrms.timesheet_review",
            "nav.hrms.timesheet_review",
            "/hrms/timesheet-review",
            "/api/v1/hrms/timesheets/managed",
            PlatformModule.HRMS,
            "hrms.timesheet.approve");

    /** The caller's clock card (W-48.4): {@code ClockController}'s {@code GET /api/v1/hrms/attendance/today}. */
    public static final ItemDefinition ATTENDANCE = new ItemDefinition(
            "hrms.attendance",
            "nav.hrms.attendance",
            "/hrms/attendance",
            "/api/v1/hrms/attendance/today",
            PlatformModule.HRMS,
            "hrms.attendance.mark");

    /** Every clock session, for HR (W-48.4): {@code ClockController}'s {@code GET /api/v1/hrms/attendance/sessions}. */
    public static final ItemDefinition ATTENDANCE_LOG = new ItemDefinition(
            "hrms.attendance_log",
            "nav.hrms.attendance_log",
            "/hrms/attendance-log",
            "/api/v1/hrms/attendance/sessions",
            PlatformModule.HRMS,
            "core.attendance.read");

    /** The tenant's attendance settings (W-48.4): {@code AttendancePreferenceController}'s {@code GET /api/v1/hrms/attendance/preferences}. */
    public static final ItemDefinition ATTENDANCE_SETTINGS = new ItemDefinition(
            "hrms.attendance_settings",
            "nav.hrms.attendance_settings",
            "/hrms/attendance-settings",
            "/api/v1/hrms/attendance/preferences",
            PlatformModule.HRMS,
            "core.attendance.manage");

    /**
     * The caller's HRMS dashboard (W-48.6): {@code HrmsDashboardController}'s {@code GET /api/v1/hrms/dashboard}.
     * Employees, managers and HR all see it (D-76): the employee by their own projects, the manager by the team, HR
     * by approving timesheets. Every code here is one the endpoint admits.
     */
    public static final ItemDefinition DASHBOARD = new ItemDefinition(
                    "hrms.dashboard",
                    "nav.hrms.dashboard",
                    "/hrms/dashboard",
                    "/api/v1/hrms/dashboard",
                    PlatformModule.HRMS,
                    "hrms.project.read_own")
            .withAnyOf("hrms.project.read_team", "hrms.timesheet.read_team", "hrms.timesheet.approve");

    /** The caller's regularizations (W-48.5): {@code RegularizationController}'s {@code GET .../regularizations/mine}. */
    public static final ItemDefinition REGULARIZATIONS = new ItemDefinition(
            "hrms.regularizations",
            "nav.hrms.regularizations",
            "/hrms/regularizations",
            "/api/v1/hrms/attendance/regularizations/mine",
            PlatformModule.HRMS,
            "core.attendance.read_own");

    /** The caller's overtime requests (W-48.5): {@code OvertimeRequestController}'s {@code GET .../overtime-requests/mine}. */
    public static final ItemDefinition OVERTIME_REQUESTS = new ItemDefinition(
            "hrms.overtime_requests",
            "nav.hrms.overtime_requests",
            "/hrms/overtime-requests",
            "/api/v1/hrms/overtime-requests/mine",
            PlatformModule.HRMS,
            "hrms.overtime.request");

    /**
     * Everyone's regularizations, for HR (D-72): {@code RegularizationController}'s {@code GET
     * .../regularizations}. The caller's own list sits behind an employee action HR may not hold.
     */
    public static final ItemDefinition REGULARIZATIONS_ALL = new ItemDefinition(
            "hrms.regularizations_all",
            "nav.hrms.regularizations_all",
            "/hrms/regularizations/all",
            "/api/v1/hrms/attendance/regularizations",
            PlatformModule.HRMS,
            "core.attendance.read");

    /**
     * Everyone's overtime, for HR (D-72, W-68): core's {@code OvertimeController} {@code GET /api/v1/overtime}, the
     * list the screen reads. The caller's own requests sit behind {@code hrms.overtime.request}, an employee action.
     */
    public static final ItemDefinition OVERTIME_ALL = new ItemDefinition(
            "hrms.overtime_all",
            "nav.hrms.overtime_all",
            "/hrms/overtime-requests/all",
            "/api/v1/overtime",
            PlatformModule.HRMS,
            "core.overtime.read");

    /**
     * Loss-of-pay days entered by hand, for HR (D-140): core's {@code PayInputController} {@code GET
     * /api/v1/pay-inputs}, the period list the screen reads. The item shows to whoever may record a pay input.
     */
    public static final ItemDefinition LOSS_OF_PAY = new ItemDefinition(
            "hrms.loss_of_pay",
            "nav.hrms.loss_of_pay",
            "/hrms/loss-of-pay",
            "/api/v1/pay-inputs",
            PlatformModule.HRMS,
            "core.pay_input.write");

    /** The tenant's holiday calendars (W-46.3b): core's {@code HolidayCalendarController} {@code GET /api/v1/holiday-calendars}. */
    public static final ItemDefinition HOLIDAYS = new ItemDefinition(
            "hrms.holidays",
            "nav.holidays",
            "/holidays",
            "/api/v1/holiday-calendars",
            PlatformModule.HRMS,
            "core.holiday.read");

    /**
     * Exits (W-103.6): {@code ExitController}'s {@code GET /api/v1/hrms/exits}. HR and the tenant admin see every
     * exit; a manager sees their direct reports' (the endpoint admits either code).
     */
    public static final ItemDefinition EXITS = new ItemDefinition(
                    "hrms.exits",
                    "nav.hrms.exits",
                    "/hrms/exits",
                    "/api/v1/hrms/exits",
                    PlatformModule.HRMS,
                    "hrms.exit.read")
            .withAnyOf("hrms.exit.approve");

    /** The exit settings (W-103.6): {@code ExitSettingController}'s {@code GET /api/v1/hrms/exit-settings}. */
    public static final ItemDefinition EXIT_SETTINGS = new ItemDefinition(
            "hrms.exit_settings",
            "nav.hrms.exit_settings",
            "/hrms/exit-settings",
            "/api/v1/hrms/exit-settings",
            PlatformModule.HRMS,
            "hrms.exit.manage");

    /** HR's review cycles (W-106.1): {@code PerformanceCycleController}'s {@code GET /api/v1/performance/cycles}. */
    public static final ItemDefinition PERFORMANCE_CYCLES = new ItemDefinition(
            "hrms.performance_cycles",
            "nav.hrms.performance_cycles",
            "/hrms/performance-cycles",
            "/api/v1/performance/cycles",
            PlatformModule.HRMS,
            "hrms.performance.manage");

    /**
     * A manager's direct reports' reviews to rate (W-106.1): {@code PerformanceReviewController}'s {@code GET
     * /api/v1/performance/reviews/team}.
     */
    public static final ItemDefinition PERFORMANCE_REVIEWS = new ItemDefinition(
            "hrms.performance_reviews",
            "nav.hrms.performance_reviews",
            "/hrms/performance-reviews",
            "/api/v1/performance/reviews/team",
            PlatformModule.HRMS,
            "hrms.performance.review_team");

    /** The module's screens, in menu order (excluding top-level dashboard, D-110). */
    public static final List<ItemDefinition> LEAVES = List.of(
            TIMESHEETS,
            PROJECTS,
            MY_WORK,
            TIMESHEET_REVIEW,
            ATTENDANCE,
            ATTENDANCE_LOG,
            ATTENDANCE_SETTINGS,
            REGULARIZATIONS,
            OVERTIME_REQUESTS,
            HOLIDAYS,
            REGULARIZATIONS_ALL,
            OVERTIME_ALL,
            LOSS_OF_PAY,
            EXITS,
            EXIT_SETTINGS,
            PERFORMANCE_CYCLES,
            PERFORMANCE_REVIEWS);

    /**
     * The one HRMS menu group (D-34). No action of its own: the feed hides it when every screen inside
     * is hidden, and gives it the first visible screen's path.
     */
    public static final ItemDefinition GROUP = new ItemDefinition(
            "hrms", "nav.hrms", TIMESHEETS.path(), TIMESHEETS.targetEndpoint(), PlatformModule.HRMS, null, LEAVES);

    @Override
    public List<ItemDefinition> items() {
        return List.of(DASHBOARD, GROUP);
    }
}
