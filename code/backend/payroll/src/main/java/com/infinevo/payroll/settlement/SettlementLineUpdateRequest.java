package com.infinevo.payroll.settlement;

import java.math.BigDecimal;

/**
 * A change HR makes to one settlement line (W-90.3): switch it on or off, change its amount, or both.
 * A field left out keeps its value.
 *
 * @param reason required when the line is switched off or its amount differs from the drafted amount
 */
public record SettlementLineUpdateRequest(Boolean included, BigDecimal amount, String reason) {}
