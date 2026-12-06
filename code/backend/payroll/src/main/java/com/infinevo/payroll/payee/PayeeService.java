package com.infinevo.payroll.payee;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Payees: consultants, contractors and directors paid outside the pay run, and their lower-deduction certificates
 * (W-125.6 §2, §4). Every call reads the bound tenant ({@code TenantContext}).
 */
public interface PayeeService {

    /** The tenant's payees, filtered, by name. */
    List<PayeeResponse> list(PayeeFilter filter);

    /** @throws PayeeNotFoundException for no such payee in the bound tenant */
    PayeeResponse get(UUID payeeId);

    /**
     * Adds a payee.
     *
     * @throws PayeeValidationException for a missing or malformed field, a linked person whose type is not a
     *     non-employee or non-executive director, a contractor kind that does not fit the constitution, director fees
     *     for anyone but a non-executive director or an outside individual, or an own rate below the suggestion with no
     *     reason
     * @throws PayeeConflictException when the employee already has an open payee
     */
    PayeeResponse create(PayeeRequest request);

    /**
     * The checks of {@link #create} without saving (the AI helper's proposal).
     *
     * @return the warnings the saved payee would show; empty when none
     */
    List<String> check(PayeeRequest request);

    /**
     * Replaces a payee's details. Type and employee cannot change; see {@link PayeeRequest} for the bank number.
     *
     * @throws PayeeNotFoundException, PayeeValidationException as {@link #create}
     */
    PayeeResponse update(UUID payeeId, PayeeRequest request);

    /**
     * Closes a payee from {@code closedOn}, which may be in the future: bills dated up to it stay allowed. On a closed
     * payee, moves the date.
     */
    PayeeResponse close(UUID payeeId, LocalDate closedOn);

    /**
     * Opens a closed payee again and clears {@code closed_on} (W-125.13 uses it when a planned conversion is
     * cancelled).
     *
     * @throws PayeeConflictException when the payee is open, or its employee has another open payee
     */
    PayeeResponse reopen(UUID payeeId);

    /** A payee's certificates, retired ones included, newest period first. */
    List<PayeeCertificateResponse> certificates(UUID payeeId);

    /** @throws PayeeValidationException for a bad value or a period overlapping another certificate of the kind */
    PayeeCertificateResponse addCertificate(UUID payeeId, PayeeCertificateRequest request);

    /**
     * Edits a certificate no bill has used.
     *
     * @throws PayeeConflictException for a retired or used certificate
     */
    PayeeCertificateResponse updateCertificate(UUID payeeId, UUID certificateId, PayeeCertificateRequest request);

    /** Retires a certificate: kept, never applied again. @throws PayeeConflictException when already retired */
    PayeeCertificateResponse retireCertificate(UUID payeeId, UUID certificateId);

    // ── for W-125.7 (bills)

    /**
     * A payee's PAN in force, PAN status, constitution, linked employee, default kind, own rate and fee rate.
     *
     * @throws PayeeNotFoundException for no such payee in the bound tenant
     */
    PayeeTdsProfile tdsProfile(UUID payeeId);

    /**
     * The certificate of {@code kindCode} in force for the payee on {@code onDate}: not retired, and the date within its
     * period. Overlaps are refused, so there is at most one.
     */
    Optional<PayeeCertificateResponse> certificateInForce(UUID payeeId, String kindCode, LocalDate onDate);
}
