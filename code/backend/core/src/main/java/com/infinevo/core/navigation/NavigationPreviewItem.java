package com.infinevo.core.navigation;

/**
 * A single screen unlocked by a candidate action set in {@code GET /api/v1/navigation/preview} (W-126.2).
 *
 * @param label plain screen name from {@code help/screens.json}
 * @param path frontend route path (e.g. {@code /payroll/runs})
 */
public record NavigationPreviewItem(String label, String path) {}
