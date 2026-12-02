package com.infinevo.hrms.exit;

import com.infinevo.shared.tenant.TenantContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The exit settings (W-103.2): the letters' signatory and the company's clearance list. The rows are seeded for
 * every tenant by {@code V290}; a tenant without its settings row gets one on first save.
 */
@Service
public class ExitSettingService {

    private final ExitSettingRepository settings;
    private final ExitChecklistItemRepository items;

    public ExitSettingService(ExitSettingRepository settings, ExitChecklistItemRepository items) {
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        this.items = Objects.requireNonNull(items, "items must not be null");
    }

    @Transactional(readOnly = true)
    public ExitSettingResponse get() {
        UUID tenantId = TenantContext.require();
        return settings.findByTenantId(tenantId)
                .map(ExitSettingResponse::from)
                .orElse(new ExitSettingResponse(null, ExitSetting.DEFAULT_TITLE));
    }

    @Transactional
    public ExitSettingResponse put(ExitSettingRequest request) {
        UUID tenantId = TenantContext.require();
        Map<String, String> errors = new LinkedHashMap<>();
        String name = ExitRules.text(
                errors, "signatoryName", request == null ? null : request.signatoryName(), ExitSetting.MAX_LEN);
        String title = ExitRules.text(
                errors, "signatoryTitle", request == null ? null : request.signatoryTitle(), ExitSetting.MAX_LEN);
        if (!errors.isEmpty()) {
            throw new ExitValidationException(errors);
        }
        String actor = ExitActor.current();
        ExitSetting setting = settings.findByTenantId(tenantId).orElseGet(() -> new ExitSetting(tenantId, actor));
        setting.apply(name, title == null ? ExitSetting.DEFAULT_TITLE : title, actor);
        return ExitSettingResponse.from(settings.saveAndFlush(setting));
    }

    @Transactional(readOnly = true)
    public List<ChecklistItemResponse> items() {
        return items.findByTenantIdOrderBySortOrderAscTitleAsc(TenantContext.require()).stream()
                .map(ChecklistItemResponse::from)
                .toList();
    }

    @Transactional
    public ChecklistItemResponse create(ChecklistItemRequest request) {
        UUID tenantId = TenantContext.require();
        String actor = ExitActor.current();
        ExitChecklistItem item = new ExitChecklistItem(tenantId, actor);
        apply(item, request, true, actor);
        return ChecklistItemResponse.from(items.saveAndFlush(item));
    }

    @Transactional
    public ChecklistItemResponse update(UUID id, ChecklistItemRequest request) {
        UUID tenantId = TenantContext.require();
        ExitChecklistItem item = items.findByTenantIdAndId(tenantId, id)
                .orElseThrow(() -> new ExitNotFoundException("No checklist item " + id + " in this tenant"));
        apply(item, request, false, ExitActor.current());
        return ChecklistItemResponse.from(items.saveAndFlush(item));
    }

    /** On create a field left out takes its default; on update it keeps its value. */
    private static void apply(ExitChecklistItem item, ChecklistItemRequest request, boolean creating, String actor) {
        if (request == null) {
            throw new ExitValidationException("request", "A request body is required");
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String title = request.title() != null
                ? ExitRules.text(errors, "title", request.title(), ExitChecklistItem.MAX_TITLE)
                : (creating ? null : item.getTitle());
        if (title == null) {
            errors.put("title", "title is required");
        }
        String description = request.description() != null
                ? ExitRules.text(errors, "description", request.description(), ExitChecklistItem.MAX_DESCRIPTION)
                : (creating ? null : item.getDescription());
        Integer sortOrder = request.sortOrder() != null ? request.sortOrder() : (creating ? 0 : item.getSortOrder());
        if (sortOrder < 0 || sortOrder > 10_000) {
            errors.put("sortOrder", "sortOrder must be between 0 and 10000");
        }
        if (!errors.isEmpty()) {
            throw new ExitValidationException(errors);
        }
        boolean managerMayTick =
                request.managerMayTick() != null ? request.managerMayTick() : (!creating && item.isManagerMayTick());
        boolean active = request.active() != null ? request.active() : (creating || item.isActive());
        item.apply(title, description, managerMayTick, active, sortOrder, actor);
    }
}
