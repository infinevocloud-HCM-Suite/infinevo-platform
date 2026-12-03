package com.infinevo.hrms.performance;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Self-reviews, team reviews and ratings (W-106.1 §4). The action guards say who may call; the service checks whose
 * review it is: only one's own self-review, only the assigned manager or HR rates, and nobody rates their own.
 */
@RestController
@RequestMapping(PerformanceReviewController.BASE)
@RequiresModule(PlatformModule.HRMS)
public class PerformanceReviewController extends PerformanceControllerSupport {

    static final String BASE = "/api/v1/performance/reviews";

    private final PerformanceReviewService service;

    public PerformanceReviewController(PerformanceReviewService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping("/my")
    @RequiresAction("hrms.performance.read_own")
    public List<PerformanceReviewResponse> mine() {
        return service.getMyReviews();
    }

    @PatchMapping("/{id}/self-submit")
    @RequiresAction("hrms.performance.update_own")
    public PerformanceReviewResponse selfSubmit(
            @PathVariable("id") UUID id, @RequestBody(required = false) SelfReviewRequest request) {
        return service.submitSelfReview(id, request);
    }

    @GetMapping("/team")
    @RequiresAction("hrms.performance.review_team")
    public List<PerformanceReviewResponse> team() {
        return service.getTeamReviews();
    }

    @PatchMapping("/{id}/manager-submit")
    @RequiresAction("hrms.performance.review_team")
    public PerformanceReviewResponse managerSubmit(
            @PathVariable("id") UUID id, @RequestBody(required = false) ManagerReviewRequest request) {
        return service.submitManagerReview(id, request);
    }

    /** Sets or changes the rater of a review that is not completed, in a cycle that is not closed. */
    @PatchMapping("/{id}/manager")
    @RequiresAction("hrms.performance.manage")
    public PerformanceReviewResponse assignManager(
            @PathVariable("id") UUID id, @RequestBody(required = false) ReassignManagerRequest request) {
        return service.reassignManager(id, request);
    }
}
