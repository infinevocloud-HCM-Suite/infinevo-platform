package com.infinevo.hrms.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmploymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** W-106.1 §2 and §7: the cycle and review rules of {@link PerformanceReviewServiceImpl}. */
class PerformanceReviewServiceImplTest {

    private PerformanceFixture f;
    private final UUID employee = UUID.randomUUID();
    private final UUID manager = UUID.randomUUID();
    private final UUID hr = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        f = new PerformanceFixture();
    }

    @AfterEach
    void tearDown() {
        f.close();
    }

    // ── cycles

    @Test
    @DisplayName("A cycle is created in DRAFT, with no rating scale")
    void createsDraft() {
        f.actAs(hr, "hrms.performance.manage");
        PerformanceCycleResponse created = f.service.createCycle(new CreateCycleRequest(
                " FY 2026 ",
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                LocalDate.of(2026, 11, 30),
                LocalDate.of(2026, 12, 10)));
        assertThat(created.status()).isEqualTo(PerformanceCycleStatus.DRAFT);
        assertThat(created.name()).isEqualTo("FY 2026");
    }

    @Test
    @DisplayName("Create refuses a missing name, a period backwards and a self deadline after the manager deadline")
    void createValidates() {
        assertThatThrownBy(() -> f.service.createCycle(new CreateCycleRequest(
                        " ",
                        LocalDate.of(2026, 4, 1),
                        LocalDate.of(2026, 3, 1),
                        LocalDate.of(2026, 12, 30),
                        LocalDate.of(2026, 12, 10))))
                .isInstanceOfSatisfying(PerformanceValidationException.class, e -> assertThat(e.getFieldErrors())
                        .containsKeys("name", "periodEnd", "selfReviewDeadline"));
        assertThatThrownBy(() -> f.service.createCycle(null)).isInstanceOf(PerformanceValidationException.class);
    }

    @Test
    @DisplayName("Activation makes one review per active employee; one with no reporting line gets no manager")
    void activationMakesReviews() {
        PerformanceCycle cycle = f.draftCycle();
        UUID loner = UUID.randomUUID();
        when(f.reviews.findActiveEmployeeIds(f.tenantId)).thenReturn(List.of(employee, manager, loner));
        var lines = f.lines(f.line(employee, manager));
        when(f.lines.findAllActivePrimaryLines(f.tenantId, PerformanceFixture.TODAY))
                .thenReturn(lines);

        PerformanceCycleResponse result = f.service.activateCycle(cycle.getId());

        assertThat(result.status()).isEqualTo(PerformanceCycleStatus.ACTIVE);
        List<PerformanceReview> made = savedReviews();
        assertThat(made).hasSize(3);
        assertThat(made)
                .allSatisfy(r -> assertThat(r.getStatus()).isEqualTo(PerformanceReviewStatus.PENDING_SELF_REVIEW));
        assertThat(managerOf(made, employee)).isEqualTo(manager);
        assertThat(managerOf(made, manager)).isNull();
        assertThat(managerOf(made, loner)).isNull();
    }

    @Test
    @DisplayName("Activation never makes an employee their own manager, nor a manager who is not active")
    void activationSkipsSelfAndInactiveManagers() {
        PerformanceCycle cycle = f.draftCycle();
        UUID left = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        when(f.reviews.findActiveEmployeeIds(f.tenantId)).thenReturn(List.of(employee, other));
        var lines = f.lines(f.line(employee, employee), f.line(other, left));
        when(f.lines.findAllActivePrimaryLines(any(), any())).thenReturn(lines);

        f.service.activateCycle(cycle.getId());

        List<PerformanceReview> made = savedReviews();
        assertThat(managerOf(made, employee)).isNull();
        assertThat(managerOf(made, other)).isNull();
    }

    @Test
    @DisplayName("Activation leaves a review for HR when the reporting manager may not rate; one permission read per"
            + " manager")
    void activationSkipsManagersWhoMayNotRate() {
        PerformanceCycle cycle = f.draftCycle();
        UUID second = UUID.randomUUID();
        UUID plain = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        f.nonRaters.add(plain);
        when(f.reviews.findActiveEmployeeIds(f.tenantId)).thenReturn(List.of(employee, second, third, manager, plain));
        var lines = f.lines(f.line(employee, manager), f.line(second, manager), f.line(third, plain));
        when(f.lines.findAllActivePrimaryLines(any(), any())).thenReturn(lines);

        f.service.activateCycle(cycle.getId());

        List<PerformanceReview> made = savedReviews();
        assertThat(managerOf(made, employee)).isEqualTo(manager);
        assertThat(managerOf(made, second)).isEqualTo(manager);
        assertThat(managerOf(made, third)).isNull();
        verify(f.actionSource, times(1)).actionsOf(f.tenantId, manager);
        verify(f.actionSource, times(1)).actionsOf(f.tenantId, plain);
    }

    @Test
    @DisplayName("Activation issues a fixed number of queries whatever the head count: no query or save per employee")
    void activationIsBatched() {
        PerformanceCycle cycle = f.draftCycle();
        List<UUID> many = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            many.add(UUID.randomUUID());
        }
        when(f.reviews.findActiveEmployeeIds(f.tenantId)).thenReturn(many);
        when(f.lines.findAllActivePrimaryLines(any(), any())).thenReturn(List.of());

        f.service.activateCycle(cycle.getId());

        verify(f.reviews, times(1)).findActiveEmployeeIds(f.tenantId);
        verify(f.lines, times(1)).findAllActivePrimaryLines(any(), any());
        verify(f.reviews, times(1)).saveAll(anyList());
        verify(f.reviews, never()).save(any());
        verify(f.employees, never()).findByIdAndTenantIdAndDeletedFalse(any(), any());
        assertThat(savedReviews()).hasSize(250);
    }

    @Test
    @DisplayName("Only a draft cycle activates; only an active one closes; a closed one is final")
    void cycleTransitions() {
        PerformanceCycle cycle = f.activeCycle();
        assertThatThrownBy(() -> f.service.activateCycle(cycle.getId()))
                .isInstanceOf(PerformanceConflictException.class);
        assertThat(f.service.closeCycle(cycle.getId()).status()).isEqualTo(PerformanceCycleStatus.CLOSED);
        assertThatThrownBy(() -> f.service.closeCycle(cycle.getId())).isInstanceOf(PerformanceConflictException.class);
        PerformanceCycle draft = f.draftCycle();
        assertThatThrownBy(() -> f.service.closeCycle(draft.getId())).isInstanceOf(PerformanceConflictException.class);
    }

    @Test
    @DisplayName("Another tenant's or an unknown cycle is not found")
    void unknownCycle() {
        assertThatThrownBy(() -> f.service.getCycle(UUID.randomUUID()))
                .isInstanceOf(PerformanceNotFoundException.class);
        assertThatThrownBy(() -> f.service.submitManagerReview(UUID.randomUUID(), new ManagerReviewRequest(3, null)))
                .isInstanceOf(PerformanceNotFoundException.class);
    }

    // ── deadlines

    @Test
    @DisplayName("Deadlines can be extended while the cycle is open, in order; never once it is closed")
    void deadlinesCanBeExtended() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceCycleResponse moved = f.service.updateCycleDeadlines(
                cycle.getId(), new UpdateCycleDeadlinesRequest(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 20)));
        assertThat(moved.selfReviewDeadline()).isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(moved.managerReviewDeadline()).isEqualTo(LocalDate.of(2026, 12, 20));

        assertThatThrownBy(() -> f.service.updateCycleDeadlines(
                        cycle.getId(),
                        new UpdateCycleDeadlinesRequest(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 20))))
                .isInstanceOf(PerformanceValidationException.class);

        f.service.closeCycle(cycle.getId());
        assertThatThrownBy(() -> f.service.updateCycleDeadlines(
                        cycle.getId(),
                        new UpdateCycleDeadlinesRequest(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 20))))
                .isInstanceOf(PerformanceConflictException.class);
    }

    @Test
    @DisplayName("A self-review the day after the self deadline is refused; on the day itself, and after an extension,"
            + " it is accepted")
    void selfDeadline() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, manager);
        f.actAs(employee, "hrms.performance.update_own");

        f.today = LocalDate.of(2026, 12, 1);
        assertThatThrownBy(() -> f.service.submitSelfReview(review.getId(), new SelfReviewRequest(4, "ok")))
                .isInstanceOf(PerformanceConflictException.class)
                .hasMessage("The self-review deadline has passed");

        f.service.updateCycleDeadlines(
                cycle.getId(), new UpdateCycleDeadlinesRequest(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 10)));
        PerformanceReviewResponse done = f.service.submitSelfReview(review.getId(), new SelfReviewRequest(4, "ok"));
        assertThat(done.status()).isEqualTo(PerformanceReviewStatus.PENDING_MANAGER_REVIEW);
        assertThat(done.selfRating()).isEqualTo(4);
    }

    @Test
    @DisplayName("A rating the day after the manager deadline is refused, for HR too")
    void managerDeadline() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.selfReviewed(cycle, employee, manager);
        f.today = LocalDate.of(2026, 12, 11);

        f.actAs(manager, "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(5, null)))
                .isInstanceOf(PerformanceConflictException.class)
                .hasMessage("The manager review deadline has passed");
        f.actAs(hr, "hrms.performance.review_team", "hrms.performance.manage");
        assertThatThrownBy(() -> f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(5, null)))
                .isInstanceOf(PerformanceConflictException.class)
                .hasMessage("The manager review deadline has passed");

        f.today = LocalDate.of(2026, 12, 10);
        assertThat(f.service
                        .submitManagerReview(review.getId(), new ManagerReviewRequest(5, null))
                        .status())
                .isEqualTo(PerformanceReviewStatus.COMPLETED);
    }

    // ── transitions and ratings

    @Test
    @DisplayName("Self-review then manager rating: PENDING_SELF_REVIEW to PENDING_MANAGER_REVIEW to COMPLETED")
    void bothTransitions() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, manager);
        f.actAs(employee, "hrms.performance.update_own");
        f.service.submitSelfReview(review.getId(), new SelfReviewRequest(4, " Shipped two releases "));
        assertThat(review.getSelfComments()).isEqualTo("Shipped two releases");

        f.actAs(manager, "hrms.performance.review_team");
        PerformanceReviewResponse rated =
                f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(5, "Outstanding"));
        assertThat(rated.status()).isEqualTo(PerformanceReviewStatus.COMPLETED);
        assertThat(rated.managerRating()).isEqualTo(5);
        assertThat(review.getRatedBy()).isNotNull();
    }

    @Test
    @DisplayName("A rating of 0, 6 or none is refused as bad input, on both submits")
    void ratingOutOfRange() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview own = f.review(cycle, employee, manager);
        f.actAs(employee, "hrms.performance.update_own");
        for (Integer bad : new Integer[] {0, 6, null}) {
            assertThatThrownBy(() -> f.service.submitSelfReview(own.getId(), new SelfReviewRequest(bad, null)))
                    .isInstanceOf(PerformanceValidationException.class);
        }
        PerformanceReview ready = f.selfReviewed(cycle, UUID.randomUUID(), manager);
        f.actAs(manager, "hrms.performance.review_team");
        for (Integer bad : new Integer[] {0, 6, null}) {
            assertThatThrownBy(() -> f.service.submitManagerReview(ready.getId(), new ManagerReviewRequest(bad, null)))
                    .isInstanceOf(PerformanceValidationException.class);
        }
        assertThat(ready.getStatus()).isEqualTo(PerformanceReviewStatus.PENDING_MANAGER_REVIEW);
    }

    @Test
    @DisplayName("A manager rating before the self-review is refused")
    void ratingBeforeSelfReview() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, manager);
        f.actAs(manager, "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(3, null)))
                .isInstanceOf(PerformanceConflictException.class);
        assertThat(review.getManagerRating()).isNull();
    }

    @Test
    @DisplayName("A completed review cannot be re-rated: the rating stays")
    void noReRating() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.selfReviewed(cycle, employee, manager);
        f.actAs(manager, "hrms.performance.review_team");
        f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(5, null));
        assertThatThrownBy(() -> f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(2, null)))
                .isInstanceOf(PerformanceConflictException.class);
        assertThat(review.getManagerRating()).isEqualTo(5);
    }

    @Test
    @DisplayName("A second self-review is refused")
    void noSecondSelfReview() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.selfReviewed(cycle, employee, manager);
        f.actAs(employee, "hrms.performance.update_own");
        assertThatThrownBy(() -> f.service.submitSelfReview(review.getId(), new SelfReviewRequest(5, null)))
                .isInstanceOf(PerformanceConflictException.class);
    }

    @Test
    @DisplayName("Nothing in a closed cycle can change: self-review, rating and reassignment are refused")
    void closedCycleIsReadOnly() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview pending = f.review(cycle, employee, manager);
        PerformanceReview ready = f.selfReviewed(cycle, UUID.randomUUID(), manager);
        f.service.closeCycle(cycle.getId());

        f.actAs(employee, "hrms.performance.update_own");
        assertThatThrownBy(() -> f.service.submitSelfReview(pending.getId(), new SelfReviewRequest(3, null)))
                .isInstanceOf(PerformanceConflictException.class);
        f.actAs(manager, "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitManagerReview(ready.getId(), new ManagerReviewRequest(3, null)))
                .isInstanceOf(PerformanceConflictException.class);
        f.actAs(hr, "hrms.performance.manage");
        f.employee(manager, EmploymentStatus.ACTIVE);
        assertThatThrownBy(() -> f.service.reassignManager(pending.getId(), new ReassignManagerRequest(manager)))
                .isInstanceOf(PerformanceConflictException.class);
    }

    // ── reassign

    @Test
    @DisplayName("HR assigns an active manager to a review with none; the review then shows in that manager's team")
    void reassign() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, null);
        f.employee(manager, EmploymentStatus.ACTIVE);
        f.actAs(hr, "hrms.performance.manage");

        PerformanceReviewResponse moved =
                f.service.reassignManager(review.getId(), new ReassignManagerRequest(manager));
        assertThat(moved.managerId()).isEqualTo(manager);

        when(f.reviews.findByTenantIdAndManagerIdOrderByCreatedAtDesc(f.tenantId, manager))
                .thenReturn(List.of(review));
        f.actAs(manager, "hrms.performance.review_team");
        assertThat(f.service.getTeamReviews())
                .extracting(PerformanceReviewResponse::id)
                .containsExactly(review.getId());
    }

    @Test
    @DisplayName("Reassign refuses no manager, the employee themselves, an inactive or unknown employee, and a"
            + " completed review")
    void reassignRules() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, null);
        UUID suspended = UUID.randomUUID();
        f.employee(suspended, EmploymentStatus.SUSPENDED);
        f.employee(employee, EmploymentStatus.ACTIVE);
        f.actAs(hr, "hrms.performance.manage");

        assertThatThrownBy(() -> f.service.reassignManager(review.getId(), new ReassignManagerRequest(null)))
                .isInstanceOf(PerformanceValidationException.class);
        assertThatThrownBy(() -> f.service.reassignManager(review.getId(), new ReassignManagerRequest(employee)))
                .isInstanceOf(PerformanceValidationException.class);
        assertThatThrownBy(() -> f.service.reassignManager(review.getId(), new ReassignManagerRequest(suspended)))
                .isInstanceOf(PerformanceValidationException.class);
        assertThatThrownBy(
                        () -> f.service.reassignManager(review.getId(), new ReassignManagerRequest(UUID.randomUUID())))
                .isInstanceOf(PerformanceValidationException.class);

        PerformanceReview rated = f.selfReviewed(cycle, UUID.randomUUID(), manager);
        rated.submitManagerReview(3, null, Instant.now(), "m");
        f.employee(hr, EmploymentStatus.ACTIVE);
        assertThatThrownBy(() -> f.service.reassignManager(rated.getId(), new ReassignManagerRequest(hr)))
                .isInstanceOf(PerformanceConflictException.class);
    }

    @Test
    @DisplayName("Reassign refuses a person who may not rate (no review_team), so the review cannot get stuck")
    void reassignRefusesNonRater() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, null);
        UUID plain = UUID.randomUUID();
        f.employee(plain, EmploymentStatus.ACTIVE);
        f.nonRaters.add(plain);
        f.actAs(hr, "hrms.performance.manage");

        assertThatThrownBy(() -> f.service.reassignManager(review.getId(), new ReassignManagerRequest(plain)))
                .isInstanceOf(PerformanceValidationException.class)
                .satisfies(e -> assertThat(((PerformanceValidationException) e).getFieldErrors())
                        .containsEntry("managerId", PerformanceReviewServiceImpl.RATER_LACKS_ACTION));
        assertThat(review.getManagerId()).isNull();
    }

    @Test
    @DisplayName("Both submits read the cycle under a row lock, so a concurrent close and submit cannot both commit")
    void submitsLockTheCycle() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview pending = f.review(cycle, employee, manager);
        PerformanceReview ready = f.selfReviewed(cycle, UUID.randomUUID(), manager);

        f.actAs(employee, "hrms.performance.update_own");
        f.service.submitSelfReview(pending.getId(), new SelfReviewRequest(4, null));
        f.actAs(manager, "hrms.performance.review_team");
        f.service.submitManagerReview(ready.getId(), new ManagerReviewRequest(4, null));

        verify(f.cycles, times(2)).findLockedByIdAndTenantId(cycle.getId(), f.tenantId);
        verify(f.cycles, never()).findByIdAndTenantId(cycle.getId(), f.tenantId);
    }

    // ── summary

    @Test
    @DisplayName("The summary counts every state, the reviews with no manager, and averages the ratings")
    void summary() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview a = f.selfReviewed(cycle, UUID.randomUUID(), manager);
        a.submitManagerReview(5, null, Instant.now(), "m");
        PerformanceReview b = f.selfReviewed(cycle, UUID.randomUUID(), manager);
        b.submitManagerReview(4, null, Instant.now(), "m");
        PerformanceReview c = f.review(cycle, UUID.randomUUID(), null);
        PerformanceReview d = f.selfReviewed(cycle, UUID.randomUUID(), null);
        when(f.reviews.findByTenantIdAndCycleId(f.tenantId, cycle.getId())).thenReturn(List.of(a, b, c, d));

        CycleSummaryResponse s = f.service.getCycleSummary(cycle.getId());

        assertThat(s.totalReviews()).isEqualTo(4);
        assertThat(s.completedReviews()).isEqualTo(2);
        assertThat(s.pendingSelfReviews()).isEqualTo(1);
        assertThat(s.pendingManagerReviews()).isEqualTo(1);
        assertThat(s.unassignedReviews()).isEqualTo(2);
        assertThat(s.completionPercent()).isEqualTo(50);
        assertThat(s.averageRating()).isEqualByComparingTo(new BigDecimal("4.50"));
    }

    @Test
    @DisplayName("A summary with no rating has no average")
    void summaryWithoutRatings() {
        PerformanceCycle cycle = f.activeCycle();
        when(f.reviews.findByTenantIdAndCycleId(f.tenantId, cycle.getId())).thenReturn(List.of());
        CycleSummaryResponse s = f.service.getCycleSummary(cycle.getId());
        assertThat(s.averageRating()).isNull();
        assertThat(s.completionPercent()).isZero();
    }

    // ── helpers

    @SuppressWarnings("unchecked")
    private List<PerformanceReview> savedReviews() {
        ArgumentCaptor<List<PerformanceReview>> saved = ArgumentCaptor.forClass(List.class);
        verify(f.reviews).saveAll(saved.capture());
        return saved.getValue();
    }

    private static UUID managerOf(List<PerformanceReview> made, UUID employeeId) {
        return made.stream()
                .filter(r -> r.getEmployeeId().equals(employeeId))
                .findFirst()
                .orElseThrow()
                .getManagerId();
    }
}
