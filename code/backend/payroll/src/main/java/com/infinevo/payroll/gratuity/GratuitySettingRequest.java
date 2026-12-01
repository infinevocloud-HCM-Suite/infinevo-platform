package com.infinevo.payroll.gratuity;

/**
 * Request and response body of the company gratuity setting (W-91).
 */
public record GratuitySettingRequest(GratuityWageBase wageBase) {}
