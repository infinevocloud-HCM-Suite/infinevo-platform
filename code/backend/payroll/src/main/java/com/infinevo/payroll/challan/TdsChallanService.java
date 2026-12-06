package com.infinevo.payroll.challan;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * TDS challans: record, allocate to pay run TDS, mark filed (W-89.1). Every list, filing and reopening is per form
 * (W-125.10); the overloads without a form mean Form 138, as before.
 */
public interface TdsChallanService {

    TdsChallanResponse create(TdsChallanRequest request);

    TdsChallanResponse update(UUID id, TdsChallanRequest request);

    Optional<TdsChallanResponse> findById(UUID id);

    /** One form's challans of a year, or of a quarter when {@code quarter} is given. */
    List<TdsChallanResponse> list(TdsForm form, String financialYear, String quarter);

    default List<TdsChallanResponse> list(String financialYear, String quarter) {
        return list(TdsForm.F138, financialYear, quarter);
    }

    void delete(UUID id);

    TdsChallanResponse allocate(UUID challanId, ChallanAllocationRequest request);

    List<TdsChallanAllocationResponse> listAllocations(UUID challanId);

    /**
     * Everyone with TDS on a paid run of the challan's quarter, and how much is still uncovered. Refused for a Form 140
     * challan (its candidates are payee deductions, {@link PayeeAllocationService#candidates}).
     */
    List<AllocationCandidate> candidates(UUID challanId);

    /** Marks one form's return of a quarter filed, with its token number; that form's challans lock. */
    TdsReturnResponse markFiled(TdsForm form, String financialYear, String quarter, TdsReturnRequest request);

    default TdsReturnResponse markFiled(String financialYear, String quarter, TdsReturnRequest request) {
        return markFiled(TdsForm.F138, financialYear, quarter, request);
    }

    /** Unmarks one form's filed quarter, for a correction. */
    void reopen(TdsForm form, String financialYear, String quarter);

    default void reopen(String financialYear, String quarter) {
        reopen(TdsForm.F138, financialYear, quarter);
    }

    /** One form's filed quarters of a year. */
    List<TdsReturnResponse> returns(TdsForm form, String financialYear);

    default List<TdsReturnResponse> returns(String financialYear) {
        return returns(TdsForm.F138, financialYear);
    }
}
