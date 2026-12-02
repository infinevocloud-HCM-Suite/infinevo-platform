package com.infinevo.payroll.settlement;

/**
 * The company settlement setting, as read and as saved (W-90). A company that never saved one reads as
 * the two defaults.
 */
public record FnfSettingValues(LeaveDayRate leaveDayRate, NoticeDayRate noticeDayRate) {}
