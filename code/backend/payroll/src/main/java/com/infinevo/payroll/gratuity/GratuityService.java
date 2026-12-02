package com.infinevo.payroll.gratuity;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Service interface for gratuity estimation, the settlement record and the company setting (W-91).
 */
public interface GratuityService {

    GratuityEstimateResponse estimateGratuity(GratuityEstimateRequest request);

    GratuitySettlementResponse createSettlement(GratuitySettlementCreateRequest request);

    GratuitySettlementResponse getSettlement(UUID id);

    /** Every gratuity record of one employee, newest first, cancelled ones included. */
    List<GratuitySettlementResponse> listForEmployee(UUID employeeId);

    /** Cancels a DRAFT record so a corrected one can be made. Any other status is a conflict. */
    GratuitySettlementResponse cancelSettlement(UUID id);

    /**
     * W-90.3: the pay run of the full and final settlement was paid. {@code DRAFT} or {@code APPROVED}
     * becomes {@code PAID}; a record already {@code PAID} is returned as it is. A cancelled record is a
     * conflict.
     */
    GratuitySettlementResponse markPaid(UUID id);

    /**
     * As {@link #markPaid(UUID)}, and keeps {@code paidAmount} - the gratuity line of the settlement as
     * HR left it - on the record. A record already {@code PAID} keeps the amount it has.
     *
     * @throws GratuityValidationException for an amount below zero
     */
    GratuitySettlementResponse markPaid(UUID id, BigDecimal paidAmount);

    /**
     * W-90.3: the pay run of the full and final settlement that made this record was cancelled.
     * {@code DRAFT} or {@code APPROVED} becomes {@code CANCELLED}; a record already {@code CANCELLED} is
     * returned as it is. A paid record is a conflict.
     */
    GratuitySettlementResponse cancelForSettlement(UUID id);

    GratuitySettingResponse getSetting();

    GratuitySettingResponse saveSetting(GratuitySettingRequest request);
}
