package com.infinevo.payroll.payrun;

import com.infinevo.core.payinput.PayInputKind;
import java.math.BigDecimal;

/**
 * One line of a full and final settlement, handed to {@link PayRunService#addSettlementInputs} by the
 * settlement service (W-90.3). Not a request body: no HTTP endpoint takes it.
 *
 * @param kind {@code ONE_TIME_PAYOUT} (taxable earning), {@code EXEMPT_PAYOUT} (earning, not
 *     taxable), {@code REIMBURSEMENT}, {@code AD_HOC_DEDUCTION} (a recovery, taken after tax) or
 *     {@code TAX_DEDUCTION} (the final TDS)
 * @param amount above zero; the kind carries the sign
 * @param sourceRef the caller's own key for this line on this run, written to the ledger as it is
 *     ({@code source_module = payroll}); at most
 *     {@link PayRunService#MAX_SETTLEMENT_SOURCE_REF_LENGTH} characters and unique in the tenant for
 *     ever - a cancelled run's rows keep theirs, so the key must name the run or the attempt
 * @param label the line's name on the payslip ("Leave encashment"), at most
 *     {@link PayRunService#MAX_SETTLEMENT_LABEL_LENGTH} characters; inputs of one kind with the same
 *     label are one line. Ignored for {@code TAX_DEDUCTION}, which is always "Tax deducted at source"
 */
public record PayRunSettlementInput(PayInputKind kind, BigDecimal amount, String sourceRef, String label) {}
