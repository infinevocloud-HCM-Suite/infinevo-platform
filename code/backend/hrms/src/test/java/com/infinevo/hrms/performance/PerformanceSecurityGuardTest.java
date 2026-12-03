package com.infinevo.hrms.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;

/**
 * W-106.1 §2 and §4: who may do what. Every endpoint needs HRMS and its action; the service then checks whose review
 * it is - only one's own self-review, only the assigned manager or HR rates, nobody rates their own (HR included), and
 * the employee does not see the manager's rating before the review is completed.
 */
class PerformanceSecurityGuardTest {

    private PerformanceFixture f;
    private final UUID employee = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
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

    @Test
    @DisplayName("Every endpoint needs HRMS and carries its action, as the spec's API table says")
    void everyEndpointIsGuarded() {
        for (Class<?> c : List.of(PerformanceCycleController.class, PerformanceReviewController.class)) {
            assertThat(c.getAnnotation(RequiresModule.class).value()).isEqualTo(PlatformModule.HRMS);
        }
        for (Method m : PerformanceCycleController.class.getDeclaredMethods()) {
            if (isEndpoint(m)) {
                assertThat(m.getAnnotation(RequiresAction.class).value())
                        .as(m.getName())
                        .isEqualTo("hrms.performance.manage");
            }
        }
        assertThat(action("mine")).isEqualTo("hrms.performance.read_own");
        assertThat(action("selfSubmit")).isEqualTo("hrms.performance.update_own");
        assertThat(action("team")).isEqualTo("hrms.performance.review_team");
        assertThat(action("managerSubmit")).isEqualTo("hrms.performance.review_team");
        assertThat(action("assignManager")).isEqualTo("hrms.performance.manage");
    }

    @Test
    @DisplayName("Only the review's own employee submits its self-review")
    void ownSelfReviewOnly() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.review(cycle, employee, manager);
        f.actAs(peer, "hrms.performance.update_own");
        assertThatThrownBy(() -> f.service.submitSelfReview(review.getId(), new SelfReviewRequest(5, null)))
                .isInstanceOf(AccessDeniedException.class);
        f.actAs(manager, "hrms.performance.update_own", "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitSelfReview(review.getId(), new SelfReviewRequest(5, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(review.getStatus()).isEqualTo(PerformanceReviewStatus.PENDING_SELF_REVIEW);
    }

    @Test
    @DisplayName("Only the assigned manager rates: a peer or another manager is refused")
    void assignedManagerOnly() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.selfReviewed(cycle, employee, manager);
        f.actAs(peer, "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(5, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(review.getStatus()).isEqualTo(PerformanceReviewStatus.PENDING_MANAGER_REVIEW);
    }

    @Test
    @DisplayName("HR rates a review with no manager")
    void hrRatesUnassigned() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.selfReviewed(cycle, employee, null);
        f.actAs(hr, "hrms.performance.manage", "hrms.performance.review_team");
        assertThat(f.service
                        .submitManagerReview(review.getId(), new ManagerReviewRequest(3, "Meets"))
                        .status())
                .isEqualTo(PerformanceReviewStatus.COMPLETED);
    }

    @Test
    @DisplayName("Nobody rates their own review: not the manager role, not HR, whatever actions they hold")
    void nobodyRatesOwnReview() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview hrOwn = f.selfReviewed(cycle, hr, null);
        f.actAs(hr, "hrms.performance.manage", "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitManagerReview(hrOwn.getId(), new ManagerReviewRequest(5, null)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Nobody may rate their own review");

        PerformanceReview managerOwn = f.selfReviewed(cycle, manager, UUID.randomUUID());
        f.actAs(manager, "hrms.performance.review_team");
        assertThatThrownBy(() -> f.service.submitManagerReview(managerOwn.getId(), new ManagerReviewRequest(5, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(hrOwn.getManagerRating()).isNull();
        assertThat(managerOwn.getManagerRating()).isNull();
    }

    @Test
    @DisplayName("The employee does not see the manager's rating before COMPLETED; then sees rating and comments")
    void ratingHiddenUntilCompleted() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview review = f.selfReviewed(cycle, employee, manager);
        // A rating set on the row while the review is not completed must still not leak to the employee.
        org.springframework.test.util.ReflectionTestUtils.setField(review, "managerRating", 2);
        org.springframework.test.util.ReflectionTestUtils.setField(review, "managerComments", "draft words");
        when(f.reviews.findByTenantIdAndEmployeeIdOrderByCreatedAtDesc(f.tenantId, employee))
                .thenReturn(List.of(review));
        f.actAs(employee, "hrms.performance.read_own");
        PerformanceReviewResponse before = f.service.getMyReviews().get(0);
        assertThat(before.managerRating()).isNull();
        assertThat(before.managerComments()).isNull();

        org.springframework.test.util.ReflectionTestUtils.setField(review, "managerRating", null);
        f.actAs(manager, "hrms.performance.review_team");
        f.service.submitManagerReview(review.getId(), new ManagerReviewRequest(4, "Exceeds"));
        f.actAs(employee, "hrms.performance.read_own");
        PerformanceReviewResponse after = f.service.getMyReviews().get(0);
        assertThat(after.managerRating()).isEqualTo(4);
        assertThat(after.managerComments()).isEqualTo("Exceeds");
    }

    @Test
    @DisplayName("The manager sees the self-review once it is in, and canRate says what the server will accept")
    void managerSeesSelfReviewAndCanRate() {
        PerformanceCycle cycle = f.activeCycle();
        PerformanceReview waiting = f.review(cycle, peer, manager);
        PerformanceReview ready = f.selfReviewed(cycle, employee, manager);
        when(f.reviews.findByTenantIdAndManagerIdOrderByCreatedAtDesc(f.tenantId, manager))
                .thenReturn(List.of(waiting, ready));
        f.actAs(manager, "hrms.performance.review_team");

        List<PerformanceReviewResponse> team = f.service.getTeamReviews();

        assertThat(team.get(0).canRate()).isFalse();
        assertThat(team.get(0).selfRating()).isNull();
        assertThat(team.get(1).canRate()).isTrue();
        assertThat(team.get(1).selfRating()).isEqualTo(4);
        assertThat(team.get(1).selfComments()).isEqualTo("Good year");
    }

    private static boolean isEndpoint(Method m) {
        return m.isAnnotationPresent(GetMapping.class)
                || m.isAnnotationPresent(PostMapping.class)
                || m.isAnnotationPresent(PatchMapping.class);
    }

    private static String action(String method) {
        return Arrays.stream(PerformanceReviewController.class.getDeclaredMethods())
                .filter(m -> m.getName().equals(method))
                .findFirst()
                .orElseThrow()
                .getAnnotation(RequiresAction.class)
                .value();
    }
}
