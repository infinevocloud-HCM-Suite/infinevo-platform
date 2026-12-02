package com.infinevo.core.employee;

import java.io.Serial;
import java.util.Map;
import java.util.UUID;

/**
 * The employee record use cases (W-13.1, spec section 4).
 *
 * <p>No method takes a tenant. Every one reads it from {@code TenantContext}, which the binding
 * filter set from the verified token — spec section 3. A tenant parameter here would reappear as a
 * path variable or a header on the controller, and the isolation would then be a convention rather
 * than a boundary.
 *
 * <p>All logic lives in {@link EmployeeServiceImpl}; this interface carries the contract and the
 * three failures a caller can act on — {@code docs/CONVENTIONS.md} section 3.
 */
public interface EmployeeService {

    /**
     * Runs every check {@link #create(EmployeeRequest)} makes before it writes, and writes nothing (W-114.20): the
     * AI helper's preview, so a request the screen would refuse is refused before a card is shown.
     *
     * @throws ValidationException, DuplicateEmployeeNumberException or EmployeeLimitReachedException as create does
     */
    default void checkCreate(EmployeeRequest request) {
        throw new UnsupportedOperationException("checkCreate");
    }

    /** Creates an employee in the bound tenant, with their onboarding checklist (W-102). */
    EmployeeResponse create(EmployeeRequest request);

    /**
     * Creates an employee in the bound tenant. {@code startOnboarding} false is for bulk import, which loads
     * people already at work: they get no checklist (W-102 spec section 2); HR can still assign one by hand.
     */
    default EmployeeResponse create(EmployeeRequest request, boolean startOnboarding) {
        return create(request);
    }

    /** The employee with this id in the bound tenant. Soft-deleted rows are not found. */
    EmployeeResponse get(UUID id);

    /** Replaces the mutable fields of an employee in the bound tenant. */
    EmployeeResponse update(UUID id, EmployeeRequest request);

    /**
     * Soft-deletes an employee in the bound tenant: the row stays and stops being readable.
     *
     * <p>Idempotent from the caller's point of view only in the sense that a second call raises
     * {@link NotFoundException} — the employee is already gone as far as every read path is
     * concerned.
     */
    void delete(UUID id);

    /** The caller's own employee row in the bound tenant, if linked and live (W-13.4). */
    java.util.Optional<EmployeeResponse> currentEmployee();

    /**
     * Display names for these employees in the bound tenant, keyed by id: first and last name, or
     * the employee number when there is no name. An id outside the tenant is simply absent.
     *
     * <p>Not guarded by {@code core.employee.read}, deliberately: it exists so a record that already
     * points at an employee - an approval step assigned to the caller - can say who that is. It
     * returns a name and nothing else, and only for the ids the caller's own record carries.
     */
    default java.util.Map<UUID, String> displayNames(java.util.Collection<UUID> ids) {
        return java.util.Map.of();
    }

    /**
     * Marks an employee {@code TERMINATED} on {@code terminationDate} (W-103.3): the exit process's "Mark as left".
     * Sets the status, the termination date, reason and remarks in one write and publishes
     * {@link EmployeeTerminatedEvent} in the caller's transaction, as {@link #update} does on the same transition.
     * An employee already {@code TERMINATED} is returned untouched and nothing is published.
     *
     * @param actor who to stamp on the row; {@code null} or blank uses the signed-in user
     * @throws NotFoundException no live employee with this id in the bound tenant
     * @throws ValidationException no date, a date before joining, or a reason or remarks too long
     */
    default EmployeeResponse terminate(
            UUID id, java.time.LocalDate terminationDate, String reason, String remarks, String actor) {
        throw new UnsupportedOperationException("terminate");
    }

    /** Sets or clears the user account link for an employee in the bound tenant (W-13.4). */
    EmployeeResponse linkLogin(UUID id, UUID userAccountId);

    /**
     * Retrieves employees by IDs in the bound tenant, including soft-deleted employees.
     * Used for historical reports (such as statutory filings) to retrieve employee details
     * for records generated before deletion.
     */
    default java.util.Map<UUID, EmployeeResponse> findByIdInIncludingDeleted(java.util.Collection<UUID> ids) {
        return java.util.Map.of();
    }

    /**
     * Everyone employed on any day of {@code [start, end]} in the bound tenant — the batch a pay run
     * considers (W-29.1 §3): not soft-deleted, joined on or before {@code end}, and either
     * {@code ACTIVE} or {@code TERMINATED} on or after {@code start}. A {@code SUSPENDED} employee is
     * not returned. Ordered by employee number, complete, never paged: one statement.
     */
    java.util.List<EmployeeResponse> listEmployedBetween(java.time.LocalDate start, java.time.LocalDate end);

    /** No such employee in the bound tenant, or it has been soft-deleted. Maps to {@code 404}. */
    class NotFoundException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public NotFoundException(UUID id) {
            super("No employee " + id + " in this tenant");
        }

        public NotFoundException(String message) {
            super(message);
        }
    }

    /**
     * The request cannot be applied. Maps to {@code 400} with per-field detail.
     *
     * <p>Thrown by the service rather than by a bean-validation annotation on the DTO, so the rules
     * are unit-testable with no Spring context and hold for any caller, not only an HTTP one.
     */
    class ValidationException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final transient Map<String, String> fieldErrors;

        public ValidationException(Map<String, String> fieldErrors) {
            super("The request was not valid: " + fieldErrors);
            this.fieldErrors = Map.copyOf(fieldErrors);
        }

        public Map<String, String> fieldErrors() {
            return fieldErrors;
        }
    }

    /**
     * This tenant already uses this employee number. Maps to {@code 409}.
     *
     * <p>Named as a conflict rather than surfacing a constraint-violation stack trace, and scoped to
     * the tenant: the index is {@code (tenant_id, employee_number)}, so the same number in another
     * tenant is legal and must never produce this — spec section 9.
     */
    class DuplicateEmployeeNumberException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public DuplicateEmployeeNumberException(String employeeNumber) {
            super("Employee number " + employeeNumber + " is already in use in this tenant");
        }
    }

    /**
     * W-84.2: the action would take the tenant past its plan's employee limit. Maps to {@code 409} with code
     * {@code EMPLOYEE_LIMIT_REACHED}; the message is shown to the user as it stands.
     */
    class EmployeeLimitReachedException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final int limit;
        private final long used;

        public EmployeeLimitReachedException(int limit, long used) {
            super("Your plan allows " + limit + " employees and " + used
                    + " are in use. Contact Infinevo to raise the limit.");
            this.limit = limit;
            this.used = used;
        }

        public int limit() {
            return limit;
        }

        public long used() {
            return used;
        }
    }

    /** This tenant already has an employee linked to this user account. Maps to {@code 409}. */
    class DuplicateUserAccountLinkException extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        public DuplicateUserAccountLinkException(UUID userAccountId) {
            super("User account " + userAccountId + " is already linked to another employee in this tenant");
        }
    }
}
