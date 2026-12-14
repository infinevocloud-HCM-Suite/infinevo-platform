package com.infinevo.core.authz;

/**
 * {@code POST /api/v1/roles/{id}/clone} (W-126.1) — clones any role's actions into a new editable role.
 *
 * @param name display name of the new role; its code is derived as a unique slug within the tenant
 */
public record RoleCloneRequest(String name) {}
