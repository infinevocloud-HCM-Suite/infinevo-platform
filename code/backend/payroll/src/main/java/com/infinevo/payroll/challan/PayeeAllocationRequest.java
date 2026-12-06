package com.infinevo.payroll.challan;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Sets how much of a Form 140 challan covers each payee TDS deduction (W-125.10). Each item replaces that deduction's
 * amounts on this challan; an item of all zeros removes it.
 */
public record PayeeAllocationRequest(List<DeductionAllocationItem> deductionAllocations) {

    public record DeductionAllocationItem(
            UUID deductionId, BigDecimal taxAmount, BigDecimal surchargeAmount, BigDecimal cessAmount) {}
}
