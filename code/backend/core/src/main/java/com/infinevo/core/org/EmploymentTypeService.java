package com.infinevo.core.org;

import java.io.Serial;
import java.util.UUID;

/**
 * The employment type use cases (W-125.1, spec section 4): the four every org master has, plus moving
 * the company's default, and the failure the default rules raise.
 */
public interface EmploymentTypeService extends OrgMasterService<EmploymentTypeRequest, EmploymentTypeResponse> {

    /**
     * Makes this type the company default and clears the previous default, in one transaction. The
     * type must be active. Making the current default the default again changes nothing.
     */
    EmploymentTypeResponse makeDefault(UUID id);

    /**
     * A default rule was broken (spec section 2 row 3): a second default, a default made inactive,
     * the default unset or deleted, or an inactive type made the default. Maps to {@code 409}.
     */
    class DefaultTypeException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public DefaultTypeException(String message) {
            super(message);
        }
    }
}
