package com.infinevo.payroll.reimbursement;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.infinevo.core.payinput.PayInputPostingState;
import com.infinevo.payroll.component.Reimbursement;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * API response representing an employee reimbursement claim (W-35.1).
 */
public record ReimbursementClaimResponse(
        @JsonProperty("id") UUID id,
        @JsonProperty("employee_id") UUID employeeId,
        @JsonProperty("employee_name") String employeeName,
        @JsonProperty("reimbursement_id") UUID reimbursementId,
        @JsonProperty("component_code") String componentCode,
        @JsonProperty("component_name") String componentName,
        @JsonProperty("max_limit") BigDecimal maxLimit,
        @JsonProperty("requested_amount") BigDecimal requestedAmount,
        @JsonProperty("approved_amount") BigDecimal approvedAmount,
        @JsonProperty("bill_date") LocalDate billDate,
        @JsonProperty("description") String description,
        @JsonProperty("document_id") UUID documentId,
        @JsonProperty("status") ClaimStatus status,
        @JsonProperty("remarks") String remarks,
        @JsonProperty("approval_instance_id") UUID approvalInstanceId,
        @JsonProperty("pay_input_id") UUID payInputId,
        @JsonProperty("posted_period") String postedPeriod,
        @JsonProperty("approved_by") UUID approvedBy,
        @JsonProperty("approved_by_name") String approvedByName,
        @JsonProperty("approved_at") Instant approvedAt,
        @JsonProperty("created_at") Instant createdAt,
        @JsonProperty("updated_at") Instant updatedAt,
        @JsonProperty("will_post_to") String willPostTo,
        @JsonProperty("will_post_state") PayInputPostingState willPostState) {

    public static ReimbursementClaimResponse from(
            ReimbursementClaim claim,
            String employeeName,
            String componentCode,
            String componentName,
            BigDecimal maxLimit) {
        return from(claim, employeeName, componentCode, componentName, maxLimit, null);
    }

    /** With the approver's display name too (D-79); {@code approved_by} is the deciding step's assignee. */
    public static ReimbursementClaimResponse from(
            ReimbursementClaim claim,
            String employeeName,
            String componentCode,
            String componentName,
            BigDecimal maxLimit,
            String approvedByName) {
        return from(claim, employeeName, componentCode, componentName, maxLimit, approvedByName, null, null);
    }

    /** With the approver's display name and projected posting period/state for pending claims (W-114.33). */
    public static ReimbursementClaimResponse from(
            ReimbursementClaim claim,
            String employeeName,
            String componentCode,
            String componentName,
            BigDecimal maxLimit,
            String approvedByName,
            String willPostTo,
            PayInputPostingState willPostState) {
        return new ReimbursementClaimResponse(
                claim.getId(),
                claim.getEmployeeId(),
                employeeName,
                claim.getReimbursementId(),
                componentCode,
                componentName,
                maxLimit,
                claim.getRequestedAmount(),
                claim.getApprovedAmount(),
                claim.getBillDate(),
                claim.getDescription(),
                claim.getDocumentId(),
                claim.getStatus(),
                claim.getRemarks(),
                claim.getApprovalInstanceId(),
                claim.getPayInputId(),
                claim.getPostedPeriod(),
                claim.getApprovedBy(),
                approvedByName,
                claim.getApprovedAt(),
                claim.getCreatedAt(),
                claim.getUpdatedAt(),
                willPostTo,
                willPostState);
    }

    /** {@code employeeName} comes from {@code EmployeeService.displayNames} (W-47.4 §4); null when unresolved. */
    public static ReimbursementClaimResponse from(
            ReimbursementClaim claim, Reimbursement component, String employeeName) {
        return from(claim, component, employeeName, null);
    }

    /**
     * With the employee's and the approver's display names, both from {@code EmployeeService.displayNames}
     * (W-47.4 §4, D-79); null when unresolved.
     */
    public static ReimbursementClaimResponse from(
            ReimbursementClaim claim, Reimbursement component, String employeeName, String approvedByName) {
        return from(claim, component, employeeName, approvedByName, null, null);
    }

    public static ReimbursementClaimResponse from(
            ReimbursementClaim claim,
            Reimbursement component,
            String employeeName,
            String approvedByName,
            String willPostTo,
            PayInputPostingState willPostState) {
        String code = component != null ? component.getCode() : null;
        String name = component != null ? component.getName() : null;
        BigDecimal maxLimit = component != null ? component.getMaxLimit() : null;
        return from(claim, employeeName, code, name, maxLimit, approvedByName, willPostTo, willPostState);
    }
}
