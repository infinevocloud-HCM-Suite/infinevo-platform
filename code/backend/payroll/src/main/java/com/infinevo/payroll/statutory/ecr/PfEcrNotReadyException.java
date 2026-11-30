package com.infinevo.payroll.statutory.ecr;

import java.io.Serial;

/**
 * The ECR upload file cannot be made yet, because the EPFO portal would reject it (W-87): a PF member has no
 * valid 12-digit UAN. The audit Excel and CSV are not refused.
 */
public class PfEcrNotReadyException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public PfEcrNotReadyException(String message) {
        super(message);
    }
}
