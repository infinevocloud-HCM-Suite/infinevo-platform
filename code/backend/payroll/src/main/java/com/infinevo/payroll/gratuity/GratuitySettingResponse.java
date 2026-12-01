package com.infinevo.payroll.gratuity;

/**
 * The company gratuity setting (W-91). A company that never saved one reads as the default.
 */
public record GratuitySettingResponse(GratuityWageBase wageBase) {}
