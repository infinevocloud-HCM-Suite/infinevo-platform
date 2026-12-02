package com.infinevo.hrms.exit;

/**
 * One item of the company's clearance list (W-103.2). {@code active} false switches it off; an item is never
 * deleted. Left out, {@code active} is true and {@code managerMayTick} false.
 */
public record ChecklistItemRequest(
        String title, String description, Boolean managerMayTick, Boolean active, Integer sortOrder) {}
