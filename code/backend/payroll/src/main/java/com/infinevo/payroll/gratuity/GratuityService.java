package com.infinevo.payroll.gratuity;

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

    GratuitySettingResponse getSetting();

    GratuitySettingResponse saveSetting(GratuitySettingRequest request);
}
