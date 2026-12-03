package com.infinevo.hrms.performance;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.org.ReportingLine;
import com.infinevo.core.org.ReportingLineRepository;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.shared.authz.ActionSource;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Review cycles, self-reviews and manager ratings (W-106.1 §2). The server sets every status; no request carries one.
 *
 * <ul>
 *   <li>Activation makes one review per active employee, with their primary reporting manager on the tenant's today
 *       as the rater, or none. A fixed number of queries whatever the head count: the employees, the reporting lines
 *       and one {@code saveAll}.
 *   <li>The employee self-reviews their own review, until the self-review deadline (the day itself allowed).
 *   <li>The assigned manager rates after the self-review, until the manager review deadline; a holder of
 *       {@code hrms.performance.manage} may rate any review but their own. Nobody rates their own review. A rating is
 *       final.
 *   <li>A closed cycle is read-only.
 * </ul>
 */
@Service
@Transactional
public class PerformanceReviewServiceImpl implements PerformanceReviewService {

    static final String MANAGE = "hrms.performance.manage";
    static final String REVIEW_TEAM = "hrms.performance.review_team";
    static final String UPDATE_OWN = "hrms.performance.update_own";

    static final String SELF_DEADLINE_PASSED = "The self-review deadline has passed";
    static final String MANAGER_DEADLINE_PASSED = "The manager review deadline has passed";
    static final String NOT_ACTIVE = "The cycle is not active. Reviews can be submitted only in an active cycle.";
    static final String NOT_YOUR_REVIEW = "You can only submit your own self-review";
    static final String OWN_RATING = "Nobody may rate their own review";
    static final String NOT_YOUR_TEAM = "Only the review's manager, or HR, can rate this review";
    static final String RATING_RANGE = "Rating must be a whole number from 1 to 5";
    static final String RATER_LACKS_ACTION =
            "This person cannot rate reviews. Give them the manager role first, or choose someone who has it.";

    private final PerformanceCycleRepository cycles;
    private final PerformanceReviewRepository reviews;
    private final EmployeeRepository employees;
    private final ReportingLineRepository reportingLines;
    private final EmployeeService employeeService;
    private final PermissionService permissions;
    private final ActionSource actionSource;
    private final TenantClock clock;

    public PerformanceReviewServiceImpl(
            PerformanceCycleRepository cycles,
            PerformanceReviewRepository reviews,
            EmployeeRepository employees,
            ReportingLineRepository reportingLines,
            EmployeeService employeeService,
            PermissionService permissions,
            ActionSource actionSource,
            TenantClock clock) {
        this.cycles = Objects.requireNonNull(cycles, "cycles must not be null");
        this.reviews = Objects.requireNonNull(reviews, "reviews must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.reportingLines = Objects.requireNonNull(reportingLines, "reportingLines must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
        this.actionSource = Objects.requireNonNull(actionSource, "actionSource must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    // ── cycles (HR)

    @Override
    public PerformanceCycleResponse createCycle(CreateCycleRequest request) {
        UUID tenantId = TenantContext.require();
        if (request == null) {
            throw new PerformanceValidationException("name", "The cycle's details are required");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String name = request.name() == null ? null : request.name().strip();
        if (name == null || name.isEmpty()) {
            errors.put("name", "Name is required");
        } else if (name.length() > PerformanceCycle.MAX_NAME) {
            errors.put("name", "Name must be at most " + PerformanceCycle.MAX_NAME + " characters");
        }
        if (request.periodStart() == null) {
            errors.put("periodStart", "Period start is required");
        }
        if (request.periodEnd() == null) {
            errors.put("periodEnd", "Period end is required");
        }
        if (request.periodStart() != null
                && request.periodEnd() != null
                && request.periodEnd().isBefore(request.periodStart())) {
            errors.put("periodEnd", "Period end must not be before the period start");
        }
        checkDeadlines(request.selfReviewDeadline(), request.managerReviewDeadline(), errors);
        if (!errors.isEmpty()) {
            throw new PerformanceValidationException(errors);
        }
        PerformanceCycle cycle = new PerformanceCycle(
                tenantId,
                name,
                request.periodStart(),
                request.periodEnd(),
                request.selfReviewDeadline(),
                request.managerReviewDeadline(),
                PerformanceActor.current());
        return PerformanceCycleResponse.from(cycles.save(cycle));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PerformanceCycleResponse> listCycles() {
        UUID tenantId = TenantContext.require();
        return cycles.findByTenantIdOrderByPeriodStartDescPeriodEndDesc(tenantId).stream()
                .map(PerformanceCycleResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PerformanceCycleResponse getCycle(UUID cycleId) {
        return PerformanceCycleResponse.from(cycle(TenantContext.require(), cycleId));
    }

    @Override
    public PerformanceCycleResponse updateCycleDeadlines(UUID cycleId, UpdateCycleDeadlinesRequest request) {
        UUID tenantId = TenantContext.require();
        Map<String, String> errors = new LinkedHashMap<>();
        if (request == null) {
            checkDeadlines(null, null, errors);
        } else {
            checkDeadlines(request.selfReviewDeadline(), request.managerReviewDeadline(), errors);
        }
        PerformanceCycle cycle = cycle(tenantId, cycleId);
        cycle.requireOpen();
        if (!errors.isEmpty()) {
            throw new PerformanceValidationException(errors);
        }
        cycle.changeDeadlines(
                request.selfReviewDeadline(), request.managerReviewDeadline(), PerformanceActor.current());
        return PerformanceCycleResponse.from(cycles.save(cycle));
    }

    @Override
    public PerformanceCycleResponse activateCycle(UUID cycleId) {
        UUID tenantId = TenantContext.require();
        PerformanceCycle cycle = cycle(tenantId, cycleId);
        String actor = PerformanceActor.current();
        cycle.activate(Instant.now(), actor);

        List<UUID> active = reviews.findActiveEmployeeIds(tenantId);
        Set<UUID> activeSet = new HashSet<>(active);
        Map<UUID, UUID> managerOf = new HashMap<>();
        Map<UUID, Boolean> canRate = new HashMap<>();
        for (ReportingLine line : reportingLines.findAllActivePrimaryLines(tenantId, clock.today())) {
            if (line.getEmployee() == null || line.getManager() == null) {
                continue;
            }
            UUID employeeId = line.getEmployee().getId();
            UUID managerId = line.getManager().getId();
            // A manager who has left, a line to oneself, or a manager who may not rate (no review_team action) leaves
            // the review without a manager: HR assigns someone or rates it. One permission read per distinct manager.
            if (!employeeId.equals(managerId)
                    && activeSet.contains(managerId)
                    && canRate.computeIfAbsent(managerId, id -> mayRate(tenantId, line.getManager()))) {
                managerOf.putIfAbsent(employeeId, managerId);
            }
        }
        List<PerformanceReview> created = new ArrayList<>(active.size());
        for (UUID employeeId : active) {
            created.add(new PerformanceReview(tenantId, cycle.getId(), employeeId, managerOf.get(employeeId), actor));
        }
        if (!created.isEmpty()) {
            reviews.saveAll(created);
        }
        return PerformanceCycleResponse.from(cycles.save(cycle));
    }

    @Override
    public PerformanceCycleResponse closeCycle(UUID cycleId) {
        PerformanceCycle cycle = cycle(TenantContext.require(), cycleId);
        cycle.close(Instant.now(), PerformanceActor.current());
        return PerformanceCycleResponse.from(cycles.save(cycle));
    }

    @Override
    @Transactional(readOnly = true)
    public CycleSummaryResponse getCycleSummary(UUID cycleId) {
        UUID tenantId = TenantContext.require();
        PerformanceCycle cycle = cycle(tenantId, cycleId);
        List<PerformanceReview> all = reviews.findByTenantIdAndCycleId(tenantId, cycleId);
        long completed = count(all, PerformanceReviewStatus.COMPLETED);
        long unassigned = all.stream()
                .filter(r -> r.getManagerId() == null && r.getStatus() != PerformanceReviewStatus.COMPLETED)
                .count();
        List<Integer> ratings = all.stream()
                .map(PerformanceReview::getManagerRating)
                .filter(Objects::nonNull)
                .toList();
        BigDecimal average = ratings.isEmpty()
                ? null
                : BigDecimal.valueOf(
                                ratings.stream().mapToLong(Integer::longValue).sum())
                        .divide(BigDecimal.valueOf(ratings.size()), 2, RoundingMode.HALF_UP);
        int percent = all.isEmpty() ? 0 : (int) (completed * 100 / all.size());
        return new CycleSummaryResponse(
                cycle.getId(),
                cycle.getName(),
                cycle.getStatus(),
                cycle.getSelfReviewDeadline(),
                cycle.getManagerReviewDeadline(),
                all.size(),
                completed,
                count(all, PerformanceReviewStatus.PENDING_SELF_REVIEW),
                count(all, PerformanceReviewStatus.PENDING_MANAGER_REVIEW),
                unassigned,
                percent,
                average);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PerformanceReviewResponse> getCycleReviews(UUID cycleId) {
        UUID tenantId = TenantContext.require();
        PerformanceCycle cycle = cycle(tenantId, cycleId);
        List<PerformanceReview> list = new ArrayList<>(reviews.findByTenantIdAndCycleId(tenantId, cycleId));
        Map<UUID, Employee> people = people(tenantId, list);
        list.sort(Comparator.comparing(r -> sortName(people.get(r.getEmployeeId()))));
        return views(tenantId, list, Map.of(cycle.getId(), cycle), people, false);
    }

    @Override
    public PerformanceReviewResponse reassignManager(UUID reviewId, ReassignManagerRequest request) {
        UUID tenantId = TenantContext.require();
        PerformanceReview review = review(tenantId, reviewId);
        PerformanceCycle cycle = cycle(tenantId, review.getCycleId());
        cycle.requireOpen();
        UUID managerId = request == null ? null : request.managerId();
        if (managerId == null) {
            throw new PerformanceValidationException("managerId", "Choose the manager who will rate this review");
        }
        if (managerId.equals(review.getEmployeeId())) {
            throw new PerformanceValidationException("managerId", "An employee cannot rate their own review");
        }
        Employee manager = employees
                .findByIdAndTenantIdAndDeletedFalse(managerId, tenantId)
                .orElseThrow(() -> new PerformanceValidationException("managerId", "No such employee"));
        if (manager.getStatus() != EmploymentStatus.ACTIVE) {
            throw new PerformanceValidationException("managerId", "The manager must be an active employee");
        }
        if (!mayRate(tenantId, manager)) {
            throw new PerformanceValidationException("managerId", RATER_LACKS_ACTION);
        }
        review.assignManager(managerId, PerformanceActor.current());
        PerformanceReview saved = reviews.save(review);
        return views(tenantId, List.of(saved), Map.of(cycle.getId(), cycle), people(tenantId, List.of(saved)), false)
                .get(0);
    }

    // ── the employee's own reviews

    @Override
    @Transactional(readOnly = true)
    public List<PerformanceReviewResponse> getMyReviews() {
        UUID tenantId = TenantContext.require();
        UUID me = currentEmployeeId();
        if (me == null) {
            return List.of();
        }
        return views(tenantId, reviews.findByTenantIdAndEmployeeIdOrderByCreatedAtDesc(tenantId, me), true);
    }

    @Override
    public PerformanceReviewResponse submitSelfReview(UUID reviewId, SelfReviewRequest request) {
        UUID tenantId = TenantContext.require();
        PerformanceReview review = review(tenantId, reviewId);
        UUID me = currentEmployeeId();
        if (me == null || !review.getEmployeeId().equals(me)) {
            throw new AccessDeniedException(NOT_YOUR_REVIEW);
        }
        int rating = rating("selfRating", request == null ? null : request.selfRating());
        String comments = comments("comments", request == null ? null : request.comments());
        PerformanceCycle cycle = lockedCycle(tenantId, review.getCycleId());
        requireActive(cycle);
        if (review.getStatus() == PerformanceReviewStatus.PENDING_SELF_REVIEW
                && clock.today().isAfter(cycle.getSelfReviewDeadline())) {
            throw new PerformanceConflictException(SELF_DEADLINE_PASSED);
        }
        review.submitSelfReview(rating, comments, Instant.now(), PerformanceActor.current());
        PerformanceReview saved = reviews.save(review);
        return views(tenantId, List.of(saved), Map.of(cycle.getId(), cycle), people(tenantId, List.of(saved)), true)
                .get(0);
    }

    // ── the manager's (and HR's) rating

    @Override
    @Transactional(readOnly = true)
    public List<PerformanceReviewResponse> getTeamReviews() {
        UUID tenantId = TenantContext.require();
        UUID me = currentEmployeeId();
        if (me == null) {
            return List.of();
        }
        return views(tenantId, reviews.findByTenantIdAndManagerIdOrderByCreatedAtDesc(tenantId, me), false);
    }

    @Override
    public PerformanceReviewResponse submitManagerReview(UUID reviewId, ManagerReviewRequest request) {
        UUID tenantId = TenantContext.require();
        PerformanceReview review = review(tenantId, reviewId);
        UUID me = currentEmployeeId();
        if (me != null && review.getEmployeeId().equals(me)) {
            throw new AccessDeniedException(OWN_RATING);
        }
        boolean assigned = me != null && me.equals(review.getManagerId());
        if (!assigned && !permissions.holds(MANAGE)) {
            throw new AccessDeniedException(NOT_YOUR_TEAM);
        }
        int rating = rating("managerRating", request == null ? null : request.managerRating());
        String comments = comments("comments", request == null ? null : request.comments());
        PerformanceCycle cycle = lockedCycle(tenantId, review.getCycleId());
        requireActive(cycle);
        if (review.getStatus() == PerformanceReviewStatus.PENDING_MANAGER_REVIEW
                && clock.today().isAfter(cycle.getManagerReviewDeadline())) {
            throw new PerformanceConflictException(MANAGER_DEADLINE_PASSED);
        }
        review.submitManagerReview(rating, comments, Instant.now(), PerformanceActor.current());
        PerformanceReview saved = reviews.save(review);
        return views(tenantId, List.of(saved), Map.of(cycle.getId(), cycle), people(tenantId, List.of(saved)), false)
                .get(0);
    }

    // ── shared

    private PerformanceCycle cycle(UUID tenantId, UUID cycleId) {
        if (cycleId == null) {
            throw new PerformanceNotFoundException("No such review cycle");
        }
        return cycles.findByIdAndTenantId(cycleId, tenantId)
                .orElseThrow(() -> new PerformanceNotFoundException("No such review cycle"));
    }

    /**
     * The cycle under a shared row lock, for the submits: a close that commits first is seen (the submit is refused);
     * a close that starts later waits for the submit to commit. A submit and a close never both commit against an
     * active cycle that is closed in between.
     */
    private PerformanceCycle lockedCycle(UUID tenantId, UUID cycleId) {
        return cycles.findLockedByIdAndTenantId(cycleId, tenantId)
                .orElseThrow(() -> new PerformanceNotFoundException("No such review cycle"));
    }

    /** Whether the employee's sign-in holds {@code hrms.performance.review_team}; no sign-in, no rating. */
    private boolean mayRate(UUID tenantId, Employee manager) {
        UUID account = manager == null ? null : manager.getUserAccountId();
        return account != null && actionSource.actionsOf(tenantId, account).contains(REVIEW_TEAM);
    }

    private PerformanceReview review(UUID tenantId, UUID reviewId) {
        if (reviewId == null) {
            throw new PerformanceNotFoundException("No such review");
        }
        return reviews.findByIdAndTenantId(reviewId, tenantId)
                .orElseThrow(() -> new PerformanceNotFoundException("No such review"));
    }

    private static void requireActive(PerformanceCycle cycle) {
        cycle.requireOpen();
        if (cycle.getStatus() != PerformanceCycleStatus.ACTIVE) {
            throw new PerformanceConflictException(NOT_ACTIVE);
        }
    }

    private static void checkDeadlines(LocalDate self, LocalDate manager, Map<String, String> errors) {
        if (self == null) {
            errors.put("selfReviewDeadline", "Self-review deadline is required");
        }
        if (manager == null) {
            errors.put("managerReviewDeadline", "Manager review deadline is required");
        }
        if (self != null && manager != null && self.isAfter(manager)) {
            errors.put("selfReviewDeadline", "The self-review deadline must not be after the manager review deadline");
        }
    }

    private static int rating(String field, Integer value) {
        if (value == null) {
            throw new PerformanceValidationException(field, "Rating is required");
        }
        if (value < PerformanceReview.MIN_RATING || value > PerformanceReview.MAX_RATING) {
            throw new PerformanceValidationException(field, RATING_RANGE);
        }
        return value;
    }

    private static String comments(String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip();
        if (text.length() > PerformanceReview.MAX_COMMENTS) {
            throw new PerformanceValidationException(
                    field, "Comments must be at most " + PerformanceReview.MAX_COMMENTS + " characters");
        }
        return text;
    }

    private static long count(List<PerformanceReview> list, PerformanceReviewStatus status) {
        return list.stream().filter(r -> r.getStatus() == status).count();
    }

    private UUID currentEmployeeId() {
        return employeeService.currentEmployee().map(EmployeeResponse::id).orElse(null);
    }

    private Map<UUID, Employee> people(UUID tenantId, List<PerformanceReview> list) {
        Set<UUID> ids = new HashSet<>();
        for (PerformanceReview r : list) {
            ids.add(r.getEmployeeId());
            if (r.getManagerId() != null) {
                ids.add(r.getManagerId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return employees.findByTenantIdAndIdIn(tenantId, ids).stream()
                .collect(Collectors.toMap(Employee::getId, Function.identity(), (a, b) -> a));
    }

    /** The views of reviews from several cycles: the cycles and the people in two batch reads. */
    private List<PerformanceReviewResponse> views(UUID tenantId, List<PerformanceReview> list, boolean own) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<UUID> cycleIds = list.stream().map(PerformanceReview::getCycleId).collect(Collectors.toSet());
        Map<UUID, PerformanceCycle> byId = cycles.findByTenantIdAndIdIn(tenantId, cycleIds).stream()
                .collect(Collectors.toMap(PerformanceCycle::getId, Function.identity()));
        return views(tenantId, list, byId, people(tenantId, list), own);
    }

    private List<PerformanceReviewResponse> views(
            UUID tenantId,
            List<PerformanceReview> list,
            Map<UUID, PerformanceCycle> byId,
            Map<UUID, Employee> people,
            boolean own) {
        UUID me = currentEmployeeId();
        LocalDate today = clock.today();
        boolean mayRateAny = permissions.holds(MANAGE) && permissions.holds(REVIEW_TEAM);
        boolean mayRateTeam = mayRateAny || permissions.holds(REVIEW_TEAM);
        boolean maySelfReview = permissions.holds(UPDATE_OWN);
        return list.stream()
                .map(r -> view(
                        r, byId.get(r.getCycleId()), people, own, me, today, mayRateAny, mayRateTeam, maySelfReview))
                .toList();
    }

    private static PerformanceReviewResponse view(
            PerformanceReview r,
            PerformanceCycle cycle,
            Map<UUID, Employee> people,
            boolean own,
            UUID me,
            LocalDate today,
            boolean mayRateAny,
            boolean mayRateTeam,
            boolean maySelfReview) {
        boolean active = cycle != null && cycle.getStatus() == PerformanceCycleStatus.ACTIVE;
        boolean mine = me != null && me.equals(r.getEmployeeId());
        boolean canSelfReview = maySelfReview
                && mine
                && active
                && r.getStatus() == PerformanceReviewStatus.PENDING_SELF_REVIEW
                && !today.isAfter(cycle.getSelfReviewDeadline());
        boolean rater = mayRateAny || (mayRateTeam && me != null && me.equals(r.getManagerId()));
        boolean canRate = rater
                && !mine
                && active
                && r.getStatus() == PerformanceReviewStatus.PENDING_MANAGER_REVIEW
                && !today.isAfter(cycle.getManagerReviewDeadline());
        // The employee sees the manager's rating and comments only once the review is completed.
        boolean hideRating = own && r.getStatus() != PerformanceReviewStatus.COMPLETED;
        Employee employee = people.get(r.getEmployeeId());
        Employee manager = r.getManagerId() == null ? null : people.get(r.getManagerId());
        return new PerformanceReviewResponse(
                r.getId(),
                r.getCycleId(),
                cycle == null ? null : cycle.getName(),
                cycle == null ? null : cycle.getStatus(),
                cycle == null ? null : cycle.getSelfReviewDeadline(),
                cycle == null ? null : cycle.getManagerReviewDeadline(),
                r.getEmployeeId(),
                fullName(employee),
                employee == null ? null : employee.getEmployeeNumber(),
                r.getManagerId(),
                fullName(manager),
                r.getSelfRating(),
                r.getSelfComments(),
                r.getSelfSubmittedAt(),
                hideRating ? null : r.getManagerRating(),
                hideRating ? null : r.getManagerComments(),
                hideRating ? null : r.getManagerSubmittedAt(),
                r.getStatus(),
                canSelfReview,
                canRate);
    }

    static String fullName(Employee e) {
        if (e == null) {
            return null;
        }
        String name = Stream.of(e.getFirstName(), e.getMiddleName(), e.getLastName())
                .filter(p -> p != null && !p.isBlank())
                .map(String::strip)
                .collect(Collectors.joining(" "));
        return name.isEmpty() ? e.getEmployeeNumber() : name;
    }

    private static String sortName(Employee e) {
        String name = fullName(e);
        return name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
    }
}
