package com.infinevo.payroll.reimbursement;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.core.payinput.PayInputPostingState;

/**
 * Which pay run an approved claim would be paid in (W-114.33), for the approver's decide dialog.
 * Carries no amount, so an approver without {@code payroll.reimbursement_claim.read} may see it.
 */
public record ClaimPostingResponse(
        @JsonProperty("will_post_to") String willPostTo,
        @JsonProperty("will_post_state") PayInputPostingState willPostState) {}
