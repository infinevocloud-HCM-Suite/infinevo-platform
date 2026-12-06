package com.infinevo.payroll.compliance.form140;

/** The Form 140 quarterly statement for consultant and contractor TDS (W-125.10). Reads the bound tenant. */
public interface Form140StatementService {

    /**
     * The statement of a quarter.
     *
     * @param financialYear "2026-2027"; years before 2026-27 filed 26Q and are refused
     * @param quarter Q1..Q4
     * @throws Form140ValidationException for a bad or pre-2026-27 year or quarter
     */
    Form140PreviewResponse preview(String financialYear, String quarter);

    /**
     * The statement as {@code CSV}. {@code TXT}, the portal file, is refused with the problems list until Protean
     * publishes the Form 140 layout.
     */
    byte[] export(String financialYear, String quarter, String format);
}
