package com.infinevo.payroll.challan;

import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerSource;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Form 140 challans against the payee TDS deduction ledger (W-125.10 §2 row 4): the deductions a challan can cover, the
 * allocation itself, and the read W-125.11's Form 131 uses. Reads and writes the bound tenant.
 */
public interface PayeeAllocationService {

    /**
     * Whether a ledger row is reported in Form 140: a bill's row (not an {@code OPENING} entry) that no catch-up has
     * replaced (W-125.7 §2 row 5; a superseded below-threshold row is reported through its catch-up row).
     */
    static boolean reportable(PayeeTdsLedgerRow row) {
        return row.source() == PayeeTdsLedgerSource.BILL && row.supersededBy() == null;
    }

    /** Every reportable deduction with TDS in the challan's quarter, and how much is still uncovered. */
    List<PayeeAllocationCandidate> candidates(UUID challanId);

    /**
     * Sets this Form 140 challan's share of each listed deduction. No deduction is covered beyond its TDS (all challans
     * together) and no challan beyond its tax + surcharge + cess; re-allocating replaces, all zeros removes. Saves in
     * one Form 140 quarter run one at a time; refused while the quarter's Form 140 is marked filed, and for a Form 138
     * challan.
     */
    TdsChallanResponse allocate(UUID challanId, PayeeAllocationRequest request);

    /** This challan's allocations, one per deduction. */
    List<PayeeDeductionChallan> allocations(UUID challanId);

    /**
     * For W-125.11: the Form 140 challans covering each of these deductions (BSR code, date, serial, amount covered).
     * A deduction no challan covers is absent from the map.
     */
    Map<UUID, List<PayeeDeductionChallan>> challansByDeduction(Collection<UUID> deductionIds);

    /** For W-125.11: the quarter's filed Form 140 return (token number and date), if it is marked filed. */
    Optional<TdsReturnResponse> filedReturn(String financialYear, String quarter);
}
