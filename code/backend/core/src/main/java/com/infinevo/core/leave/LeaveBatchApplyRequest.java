package com.infinevo.core.leave;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Request payload for an employee applying for multiple leave rows in one atomic submission (W-119).
 */
public record LeaveBatchApplyRequest(
        List<LeaveApplyRequest> rows, @JsonProperty(defaultValue = "true") Boolean submit) {

    public boolean shouldSubmit() {
        return submit == null || submit;
    }
}
