package com.infinevo.core.org;

/**
 * What a client may say about an employment type on create and on update (W-125.1, spec section 4).
 *
 * <p>No tenant, no id and no audit field — see {@link OrgMasterRequest}.
 *
 * @param code fixed once created: an update that sends a different code is refused
 * @param nature null means {@link EmploymentNature#EMPLOYEE} on create and "leave it" on update
 * @param defaultType null means "leave it". {@code true} on a type when the company already has another
 *     default is <strong>refused</strong>, not moved — {@code POST /api/v1/employment-types/{id}/default}
 *     moves it in one step the caller can see. {@code false} on the current default is refused too: a
 *     company always has one
 */
public record EmploymentTypeRequest(
        String code, String name, EmploymentNature nature, Boolean defaultType, Boolean active)
        implements OrgMasterRequest {

    /** Code, name, nature and active — the form's four fields. */
    public EmploymentTypeRequest(String code, String name, EmploymentNature nature, Boolean active) {
        this(code, name, nature, null, active);
    }
}
