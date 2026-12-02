package com.infinevo.hrms.exit;

/** Ticks ({@code DONE}), waives ({@code WAIVED}, with the reason as note) or reopens ({@code PENDING}) one item. */
public record ClearanceUpdateRequest(ClearanceStatus status, String note) {}
