package com.infinevo.hrms.exit;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** One clearance item on an exit, with who ticked it named (D-79). */
public record ClearanceResponse(
        UUID id,
        String code,
        String title,
        boolean managerMayTick,
        int sortOrder,
        ClearanceStatus status,
        String note,
        String doneByName,
        Instant doneAt) {

    static ClearanceResponse from(ExitClearance row, Map<String, String> actorNames) {
        return new ClearanceResponse(
                row.getId(),
                row.getCode(),
                row.getTitle(),
                row.isManagerMayTick(),
                row.getSortOrder(),
                row.getStatus(),
                row.getNote(),
                row.getDoneBy() == null ? null : actorNames.get(row.getDoneBy()),
                row.getDoneAt());
    }
}
