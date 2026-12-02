package com.infinevo.hrms.exit;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Exit settings screen's API (W-103.2): the letters' signatory and the clearance checklist. */
@RestController
@RequestMapping(ExitSettingController.BASE)
@RequiresModule(PlatformModule.HRMS)
@RequiresAction("hrms.exit.manage")
public class ExitSettingController extends ExitControllerSupport {

    static final String BASE = "/api/v1/hrms/exit-settings";

    private final ExitSettingService settingService;

    public ExitSettingController(ExitSettingService settingService) {
        this.settingService = Objects.requireNonNull(settingService, "settingService must not be null");
    }

    @GetMapping
    @RequiresAction("hrms.exit.manage")
    public ExitSettingResponse get() {
        return settingService.get();
    }

    @PutMapping
    @RequiresAction("hrms.exit.manage")
    public ExitSettingResponse put(@RequestBody ExitSettingRequest request) {
        return settingService.put(request);
    }

    @GetMapping("/items")
    @RequiresAction("hrms.exit.manage")
    public List<ChecklistItemResponse> items() {
        return settingService.items();
    }

    @PostMapping("/items")
    @RequiresAction("hrms.exit.manage")
    public ResponseEntity<ChecklistItemResponse> create(@RequestBody ChecklistItemRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(settingService.create(request));
    }

    @PutMapping("/items/{id}")
    @RequiresAction("hrms.exit.manage")
    public ChecklistItemResponse update(@PathVariable("id") UUID id, @RequestBody ChecklistItemRequest request) {
        return settingService.update(id, request);
    }
}
