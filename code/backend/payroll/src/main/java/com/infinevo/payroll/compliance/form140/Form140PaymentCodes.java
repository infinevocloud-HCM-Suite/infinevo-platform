package com.infinevo.payroll.compliance.form140;

import java.util.Map;

/**
 * W-125.5's payment kinds against Form 140 (W-125.10 §4). The 4-digit Form 140 payment codes that replace 194J / 194C
 * are not confirmed (spec open question 1; two published lists disagree), so every code is empty and the portal file is
 * not made. The old 1961-Act section is kept for the statement CSV, for reference only.
 */
public final class Form140PaymentCodes {

    /** Kind code to Form 140 payment code: every value empty until Protean's list is confirmed. */
    static final Map<String, String> PAYMENT_CODE = Map.of(
            "PROFESSIONAL_FEES", "",
            "TECHNICAL_FEES", "",
            "CONTRACTOR_INDIVIDUAL", "",
            "CONTRACTOR_OTHER", "",
            "DIRECTOR_FEES", "");

    /** Kind code to the old section it was deducted under before the Income-tax Act 2025 ({@code V305} comments). */
    static final Map<String, String> OLD_SECTION = Map.of(
            "PROFESSIONAL_FEES", "194J(b)",
            "TECHNICAL_FEES", "194J(a)",
            "CONTRACTOR_INDIVIDUAL", "194C",
            "CONTRACTOR_OTHER", "194C",
            "DIRECTOR_FEES", "194J(ba)");

    private Form140PaymentCodes() {}

    /** The Form 140 payment code; empty while unconfirmed, and for a kind not known here. */
    public static String paymentCode(String kindCode) {
        return kindCode == null ? "" : PAYMENT_CODE.getOrDefault(kindCode, "");
    }

    /** The old section for reference, e.g. {@code 194J(b)}; empty for a kind not known here. */
    public static String oldSection(String kindCode) {
        return kindCode == null ? "" : OLD_SECTION.getOrDefault(kindCode, "");
    }
}
