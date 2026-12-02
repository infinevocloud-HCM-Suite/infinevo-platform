package com.infinevo.hrms.exit;

import java.util.UUID;

/** One item of the company's clearance list (W-103.2). */
public record ChecklistItemResponse(
        UUID id, String code, String title, String description, boolean managerMayTick, boolean active, int sortOrder) {

    static ChecklistItemResponse from(ExitChecklistItem item) {
        return new ChecklistItemResponse(
                item.getId(),
                item.getCode(),
                item.getTitle(),
                item.getDescription(),
                item.isManagerMayTick(),
                item.isActive(),
                item.getSortOrder());
    }
}
