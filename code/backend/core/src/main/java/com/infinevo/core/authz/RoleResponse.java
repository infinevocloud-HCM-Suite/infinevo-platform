package com.infinevo.core.authz;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * One role and the action codes it holds, as the API returns it (W-11.1, W-126.1).
 *
 * @param system true for protected roles ({@code platform-admin}, {@code tenant-admin}, {@code employee})
 * @param actionCodes sorted, so two reads of the same role compare equal
 * @param archivedAt non-null when the role has been archived (hidden from active lists and assignment)
 * @param userCount number of users currently holding this role
 */
public record RoleResponse(
        UUID id,
        UUID tenantId,
        String code,
        String name,
        boolean system,
        List<String> actionCodes,
        Instant archivedAt,
        long userCount,
        Instant createdAt,
        Instant updatedAt) {

    @JsonProperty("protected")
    public boolean isProtected() {
        return system;
    }

    public static RoleResponse from(Role role, Collection<String> actionCodes) {
        return from(role, actionCodes, 0L);
    }

    public static RoleResponse from(Role role, Collection<String> actionCodes, long userCount) {
        return new RoleResponse(
                role.getId(),
                role.getTenantId(),
                role.getCode(),
                role.getName(),
                role.isSystem(),
                actionCodes.stream().sorted().toList(),
                role.getArchivedAt(),
                userCount,
                role.getCreatedAt(),
                role.getUpdatedAt());
    }
}
