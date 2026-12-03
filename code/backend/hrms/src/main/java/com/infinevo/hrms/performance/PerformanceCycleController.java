package com.infinevo.hrms.performance;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** HR's review cycles (W-106.1 §4): every endpoint needs {@code hrms.performance.manage}. */
@RestController
@RequestMapping(PerformanceCycleController.BASE)
@RequiresModule(PlatformModule.HRMS)
public class PerformanceCycleController extends PerformanceControllerSupport {

    static final String BASE = "/api/v1/performance/cycles";
    static final String MANAGE = "hrms.performance.manage";

    private final PerformanceReviewService service;

    public PerformanceCycleController(PerformanceReviewService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping
    @RequiresAction(MANAGE)
    public List<PerformanceCycleResponse> list() {
        return service.listCycles();
    }

    @PostMapping
    @RequiresAction(MANAGE)
    public ResponseEntity<PerformanceCycleResponse> create(@RequestBody(required = false) CreateCycleRequest request) {
        PerformanceCycleResponse created = service.createCycle(request);
        return ResponseEntity.created(URI.create(BASE + "/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    @RequiresAction(MANAGE)
    public PerformanceCycleResponse get(@PathVariable("id") UUID id) {
        return service.getCycle(id);
    }

    /** Changes the deadlines of a DRAFT or ACTIVE cycle; 409 once CLOSED. */
    @PatchMapping("/{id}")
    @RequiresAction(MANAGE)
    public PerformanceCycleResponse updateDeadlines(
            @PathVariable("id") UUID id, @RequestBody(required = false) UpdateCycleDeadlinesRequest request) {
        return service.updateCycleDeadlines(id, request);
    }

    @PostMapping("/{id}/activate")
    @RequiresAction(MANAGE)
    public PerformanceCycleResponse activate(@PathVariable("id") UUID id) {
        return service.activateCycle(id);
    }

    @PostMapping("/{id}/close")
    @RequiresAction(MANAGE)
    public PerformanceCycleResponse close(@PathVariable("id") UUID id) {
        return service.closeCycle(id);
    }

    @GetMapping("/{id}/summary")
    @RequiresAction(MANAGE)
    public CycleSummaryResponse summary(@PathVariable("id") UUID id) {
        return service.getCycleSummary(id);
    }

    @GetMapping("/{id}/reviews")
    @RequiresAction(MANAGE)
    public List<PerformanceReviewResponse> reviews(@PathVariable("id") UUID id) {
        return service.getCycleReviews(id);
    }
}
