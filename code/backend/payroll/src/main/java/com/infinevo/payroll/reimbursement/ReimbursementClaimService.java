package com.infinevo.payroll.reimbursement;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/**
 * Service contract for reimbursement claim workflows (W-35.1).
 */
public interface ReimbursementClaimService {

    ReimbursementClaimResponse submit(ReimbursementClaimRequest request);

    List<ReimbursementClaimResponse> listOwn();

    ReimbursementClaimResponse getOwn(UUID id);

    ReimbursementClaimResponse updateOwn(UUID id, ReimbursementClaimRequest request);

    void deleteOwn(UUID id);

    Page<ReimbursementClaimResponse> list(
            UUID employeeId, ClaimStatus status, LocalDate from, LocalDate to, Pageable pageable);

    ReimbursementClaimResponse get(UUID id);

    /**
     * The pay run month a claim would be paid in (W-114.33), for a caller who may decide the claim's
     * open approval step. Empty fields when the claim is no longer waiting.
     */
    ClaimPostingResponse postingForApprover(UUID id);

    /**
     * The components the caller may claim against (W-47.4 §4): the bound tenant's active, undeleted
     * {@code payroll.reimbursement} rows — the filter {@link #submit} validates against. A login linked to no
     * employee is refused, as every other {@code /me} claim call is.
     */
    List<ClaimableComponentResponse> claimableComponents();
}
