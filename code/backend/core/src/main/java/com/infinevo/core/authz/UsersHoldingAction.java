package com.infinevo.core.authz;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Read port for cross-module lookup of users or employees holding any of a set of permissions (W-126.4).
 *
 * <p>Modules outside {@code core} (such as {@code hrms} and {@code payroll}) query this port rather than
 * touching {@code core.user_role} or {@code core.role_action}, and never branch on role codes.
 */
public interface UsersHoldingAction {

    /**
     * Active user account IDs in {@code tenantId} holding at least one action in {@code actions} via a
     * non-archived role.
     */
    List<UUID> userAccountIds(UUID tenantId, Collection<String> actions);

    /**
     * Live, non-terminated employee IDs linked to active user accounts in {@code tenantId} holding at least
     * one action in {@code actions} via a non-archived role.
     */
    List<UUID> employeeIds(UUID tenantId, Collection<String> actions);
}
