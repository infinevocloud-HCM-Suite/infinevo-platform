package com.infinevo.payroll.payee;

/**
 * The legal form of a payee (W-125.6 §2 row 2, {@code ck_payee_constitution}). A linked payee is always
 * {@link #INDIVIDUAL}. The fourth letter of a PAN names the holder's status; {@link #panLetters()} is what each
 * constitution expects there.
 */
public enum PayeeConstitution {
    INDIVIDUAL("an individual", "P"),
    HUF("a Hindu undivided family", "H"),
    FIRM("a firm or LLP", "F"),
    COMPANY("a company", "C"),
    // AOP, BOI, trust, local authority, artificial juridical person, government.
    OTHER("another body (trust, AOP, BOI, local authority, government)", "ABTLJG");

    private final String words;
    private final String panLetters;

    PayeeConstitution(String words, String panLetters) {
        this.words = words;
        this.panLetters = panLetters;
    }

    public String words() {
        return words;
    }

    /** The PAN fourth letters this constitution expects. */
    public String panLetters() {
        return panLetters;
    }

    /** True for an individual or HUF: the contractor kind {@code CONTRACTOR_INDIVIDUAL} (W-125.6 §2 row 3). */
    public boolean individualOrHuf() {
        return this == INDIVIDUAL || this == HUF;
    }
}
