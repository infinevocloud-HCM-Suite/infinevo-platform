package com.infinevo.hrms.exit;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exits for HR, the tenant admin and the leaver's manager (W-103 §9). No request carries a status, an approver or a
 * "who": each action sets them on the server.
 */
@RestController
@RequestMapping(ExitController.BASE)
@RequiresModule(PlatformModule.HRMS)
public class ExitController extends ExitControllerSupport {

    static final String BASE = "/api/v1/hrms/exits";

    private final ExitService exitService;
    private final ExitClearanceService clearanceService;
    private final ExitLetterService letterService;

    public ExitController(
            ExitService exitService, ExitClearanceService clearanceService, ExitLetterService letterService) {
        this.exitService = Objects.requireNonNull(exitService, "exitService must not be null");
        this.clearanceService = Objects.requireNonNull(clearanceService, "clearanceService must not be null");
        this.letterService = Objects.requireNonNull(letterService, "letterService must not be null");
    }

    /** Every exit, or a manager's own direct reports. {@code due=true} lists who is due to be marked as left. */
    @GetMapping
    @RequiresAction(value = "hrms.exit.read", anyOf = "hrms.exit.approve")
    public List<ExitListItem> list(
            @RequestParam(name = "status", required = false) ExitStatus status,
            @RequestParam(name = "open", defaultValue = "false") boolean open,
            @RequestParam(name = "due", defaultValue = "false") boolean due) {
        return exitService.list(status, open, due);
    }

    @GetMapping("/{id}")
    @RequiresAction(value = "hrms.exit.read", anyOf = "hrms.exit.approve")
    public ExitResponse get(@PathVariable("id") UUID id) {
        return exitService.get(id);
    }

    @PostMapping
    @RequiresAction("hrms.exit.manage")
    public ResponseEntity<ExitResponse> record(@RequestBody ExitRecordRequest request) {
        ExitResponse created = exitService.record(request);
        return ResponseEntity.created(URI.create(BASE + "/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    @RequiresAction("hrms.exit.manage")
    public ExitResponse update(@PathVariable("id") UUID id, @RequestBody ExitUpdateRequest request) {
        return exitService.update(id, request);
    }

    @PostMapping("/{id}/agree")
    @RequiresAction("hrms.exit.approve")
    public ExitResponse agree(@PathVariable("id") UUID id, @RequestBody(required = false) ExitAgreeRequest request) {
        return exitService.agree(id, request);
    }

    @PostMapping("/{id}/confirm")
    @RequiresAction("hrms.exit.manage")
    public ExitResponse confirm(
            @PathVariable("id") UUID id, @RequestBody(required = false) ExitConfirmRequest request) {
        return exitService.confirm(id, request);
    }

    @PostMapping("/{id}/cancel")
    @RequiresAction("hrms.exit.manage")
    public ExitResponse cancel(@PathVariable("id") UUID id, @RequestBody(required = false) ExitCancelRequest request) {
        return exitService.cancel(id, request);
    }

    /** W-103.3: from the day after the last working day; the employee becomes TERMINATED. */
    @PostMapping("/{id}/mark-left")
    @RequiresAction("hrms.exit.manage")
    public ExitResponse markLeft(@PathVariable("id") UUID id) {
        return exitService.markLeft(id);
    }

    @PutMapping("/{id}/clearance/{itemId}")
    @RequiresAction(value = "hrms.exit.manage", anyOf = "hrms.exit.approve")
    public ExitResponse updateClearance(
            @PathVariable("id") UUID id,
            @PathVariable("itemId") UUID itemId,
            @RequestBody ClearanceUpdateRequest request) {
        return clearanceService.update(id, itemId, request);
    }

    /** W-103.5: the experience or the relieving letter; 409 with the reason until its rule allows. */
    @GetMapping("/{id}/letters/{kind}")
    @RequiresAction("hrms.exit.manage")
    public ExitLetterResponse letter(@PathVariable("id") UUID id, @PathVariable("kind") String kind) {
        return letterService.letter(id, kind);
    }
}
