package com.infinevo.core.employee;

import com.infinevo.core.employee.detail.EmployeeEmploymentRequest;
import com.infinevo.core.employee.detail.EmployeeEmploymentResponse;
import com.infinevo.core.employee.detail.EmployeeEmploymentService;
import com.infinevo.core.employee.detail.EmploymentTerms;
import com.infinevo.core.org.Department;
import com.infinevo.core.org.DepartmentRepository;
import com.infinevo.core.org.Designation;
import com.infinevo.core.org.DesignationRepository;
import com.infinevo.core.org.EmploymentType;
import com.infinevo.core.org.EmploymentTypeRepository;
import com.infinevo.core.org.OrgMaster;
import com.infinevo.core.org.OrgMasterRepository;
import com.infinevo.core.org.WorkLocation;
import com.infinevo.core.org.WorkLocationRepository;
import com.infinevo.shared.identity.UserAccount;
import com.infinevo.shared.identity.UserAccountRepository;
import com.infinevo.shared.identity.UserProfileSyncService;
import com.infinevo.shared.impersonation.ActingAs;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Every rule about an employee record lives here (W-13.1) — {@code docs/CONVENTIONS.md} section 3.
 *
 * <p>The tenant is read once per call from {@link TenantContext} and is never a parameter, never a
 * header, never a path variable. {@link TenantContext#require()} throws when none is bound, which is
 * the behaviour wanted: a query with no tenant is either a bug or a cross-tenant read.
 *
 * <p>Validation is hand-written rather than annotation-driven so that it is exercised by a plain
 * JUnit test with no Spring context, and so that it holds for a caller that is not an HTTP request.
 *
 * <p>Uniqueness of {@code employee_number} is checked here <em>and</em> enforced by the index at
 * {@code V010__employee.sql:47}. Both are needed: the check turns the ordinary case into a
 * {@code 409} with a sentence a user can act on, and the index closes the race between two
 * simultaneous creates that the check cannot. The second is caught below and reported the same way,
 * so neither path leaks a constraint-violation stack trace — spec section 9.
 */
@Service
public class EmployeeServiceImpl implements EmployeeService {

    /**
     * The unique index on {@code (tenant_id, employee_number)} — {@code V010__employee.sql:47}.
     * Named here so a constraint violation can be told apart from every other integrity failure.
     * If the index is ever renamed, rename it here too, or duplicates start surfacing as 500s.
     */
    private static final String EMPLOYEE_NUMBER_INDEX = "idx_employee_tenant_employee_number";

    private static final String USER_ACCOUNT_INDEX = "uk_employee_tenant_user_account";

    private static final int MAX_EMPLOYEE_NUMBER = 64;
    private static final int MAX_NAME = 100;
    private static final int MAX_GENDER = 32;
    private static final int MAX_WORK_EMAIL = 255;
    private static final int MAX_MOBILE = 32;
    private static final int MAX_TERMINATION_REASON = 32;
    private static final int MAX_TERMINATION_REMARKS = 1000;

    private final EmployeeRepository employeeRepository;
    private final DepartmentRepository departmentRepository;
    private final DesignationRepository designationRepository;
    private final WorkLocationRepository workLocationRepository;
    private final UserAccountRepository userAccountRepository;
    private final UserProfileSyncService userProfileSyncService;
    private final EmployeeEmploymentService employmentService;

    /** W-125.1: the company's employment types — the default a new employee gets, and the check on a given one. */
    private final EmploymentTypeRepository employmentTypeRepository;

    /** W-84.2: the plan's employee limit, checked on create and on a reactivation from {@code TERMINATED}. */
    private final EmployeeLimitGuard limitGuard;

    /** W-73.6, W-102: carries {@link EmployeeTerminatedEvent} and {@link EmployeeCreatedEvent}; {@code null} only in a unit test built by hand. */
    private final ApplicationEventPublisher publisher;

    public EmployeeServiceImpl(
            EmployeeRepository employeeRepository,
            DepartmentRepository departmentRepository,
            DesignationRepository designationRepository,
            WorkLocationRepository workLocationRepository,
            UserAccountRepository userAccountRepository,
            UserProfileSyncService userProfileSyncService,
            EmployeeEmploymentService employmentService,
            EmploymentTypeRepository employmentTypeRepository,
            EmployeeLimitGuard limitGuard) {
        this(
                employeeRepository,
                departmentRepository,
                designationRepository,
                workLocationRepository,
                userAccountRepository,
                userProfileSyncService,
                employmentService,
                employmentTypeRepository,
                limitGuard,
                null);
    }

    @Autowired
    public EmployeeServiceImpl(
            EmployeeRepository employeeRepository,
            DepartmentRepository departmentRepository,
            DesignationRepository designationRepository,
            WorkLocationRepository workLocationRepository,
            UserAccountRepository userAccountRepository,
            UserProfileSyncService userProfileSyncService,
            EmployeeEmploymentService employmentService,
            EmploymentTypeRepository employmentTypeRepository,
            EmployeeLimitGuard limitGuard,
            @Autowired(required = false) ApplicationEventPublisher publisher) {
        this.employeeRepository = Objects.requireNonNull(employeeRepository, "employeeRepository must not be null");
        this.departmentRepository =
                Objects.requireNonNull(departmentRepository, "departmentRepository must not be null");
        this.designationRepository =
                Objects.requireNonNull(designationRepository, "designationRepository must not be null");
        this.workLocationRepository =
                Objects.requireNonNull(workLocationRepository, "workLocationRepository must not be null");
        this.userAccountRepository =
                Objects.requireNonNull(userAccountRepository, "userAccountRepository must not be null");
        this.userProfileSyncService =
                Objects.requireNonNull(userProfileSyncService, "userProfileSyncService must not be null");
        this.employmentService = Objects.requireNonNull(employmentService, "employmentService must not be null");
        this.employmentTypeRepository =
                Objects.requireNonNull(employmentTypeRepository, "employmentTypeRepository must not be null");
        this.limitGuard = Objects.requireNonNull(limitGuard, "limitGuard must not be null");
        this.publisher = publisher;
    }

    @Override
    @Transactional
    public EmployeeResponse create(EmployeeRequest request) {
        return create(request, true);
    }

    @Override
    @Transactional
    public EmployeeResponse create(EmployeeRequest request, boolean startOnboarding) {
        UUID tenantId = TenantContext.require();
        Fields fields = checkBeforeCreate(tenantId, request);
        UUID employmentTypeId = employmentTypeFor(tenantId, request);

        Employee employee = new Employee(tenantId, currentActor());
        fields.applyTo(employee, currentActor());
        assign(employee, request, tenantId);
        Employee saved = save(employee, fields.employeeNumber());
        writeEmploymentTerms(saved.getId(), request, employmentTypeId);
        if (publisher != null && startOnboarding) {
            // W-102: the new joiner's onboarding checklist, in this transaction.
            publisher.publishEvent(new EmployeeCreatedEvent(tenantId, saved.getId(), currentActor()));
        }
        return EmployeeResponse.from(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public void checkCreate(EmployeeRequest request) {
        checkBeforeCreate(TenantContext.require(), request);
    }

    /**
     * Every check {@link #create} makes before it writes, in the same order (W-114.20): the field rules, the number
     * unused, the work email unused, and room under the plan's employee limit. Writes nothing.
     */
    private Fields checkBeforeCreate(UUID tenantId, EmployeeRequest request) {
        Fields fields = validate(request, null);
        employmentTypeFor(tenantId, request);

        if (employeeRepository.existsByTenantIdAndEmployeeNumber(tenantId, fields.employeeNumber())) {
            throw new DuplicateEmployeeNumberException(fields.employeeNumber());
        }

        if (fields.workEmail() != null
                && employeeRepository.existsByTenantIdAndWorkEmailIgnoreCaseAndDeletedFalse(
                        tenantId, fields.workEmail())) {
            throw new ValidationException(Map.of(
                    "workEmail",
                    "Work email " + fields.workEmail() + " already belongs to an employee in this tenant"));
        }

        // W-84.2: a record created straight as TERMINATED adds nobody to the count, so it is not gated.
        if (fields.status() != EmploymentStatus.TERMINATED) {
            limitGuard.checkRoomFor(1);
        }
        return fields;
    }

    /**
     * W-125.1: the type a new employee gets — the one asked for, checked to be an active type of this
     * tenant, or the company default when none was asked for. Null only when the company has no
     * default, which the seed and the default rules do not allow.
     *
     * <p>Checked here as well as by the Employment section so the refusal is this service's own
     * {@link ValidationException} naming {@code employmentTypeId}, and so {@link #checkCreate} — the
     * AI helper's check before its card — refuses it too.
     */
    private UUID employmentTypeFor(UUID tenantId, EmployeeRequest request) {
        UUID asked = request.employmentTypeId();
        if (asked == null) {
            return employmentTypeRepository
                    .findByTenantIdAndDefaultTypeTrue(tenantId)
                    .map(EmploymentType::getId)
                    .orElse(null);
        }
        Optional<EmploymentType> found = employmentTypeRepository.findByIdAndTenantId(asked, tenantId);
        if (found.isEmpty()) {
            // The same message whether the id does not exist or is another tenant's — see resolve().
            throw new ValidationException(
                    Map.of("employmentTypeId", "No employment type " + asked + " in this tenant"));
        }
        if (!found.get().isActive()) {
            throw new ValidationException(Map.of(
                    "employmentTypeId",
                    "The employment type " + found.get().getCode() + " is inactive and cannot be assigned"));
        }
        return asked;
    }

    /**
     * D-40: the Add Employee form's employment type, probation end and notice period go to the
     * Employment section, in this transaction — so a create that fails there leaves no employee
     * behind, and one that succeeds has its section from the start.
     *
     * <p>W-125.1: the type is never absent now — a create without one gets the company default — so
     * every new employee has an Employment row from the start. Before, nothing was written when all
     * three were absent; that holds now only for a company with no default type.
     */
    private void writeEmploymentTerms(UUID employeeId, EmployeeRequest request, UUID employmentTypeId) {
        if (employmentTypeId == null && request.probationEndDate() == null && request.noticePeriodDays() == null) {
            return;
        }
        employmentService.put(
                employeeId,
                new EmployeeEmploymentRequest(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        employmentTypeId,
                        request.probationEndDate(),
                        request.noticePeriodDays()));
    }

    /**
     * D-40: moving the joining date later must not leave the probation ending before it. The section
     * is read only when the date moves later — earlier can never break the rule, and most updates do
     * not move it at all.
     */
    private void checkProbationStillFollowsJoining(Employee employee, LocalDate newDateOfJoining) {
        if (newDateOfJoining == null
                || employee.getDateOfJoining() == null
                || !newDateOfJoining.isAfter(employee.getDateOfJoining())) {
            return;
        }
        LocalDate probationEnd = employmentService
                .find(employee.getId())
                .map(EmployeeEmploymentResponse::probationEndDate)
                .orElse(null);
        if (probationEnd != null && probationEnd.isBefore(newDateOfJoining)) {
            throw new ValidationException(Map.of(
                    "dateOfJoining",
                    "dateOfJoining cannot be after the probation end date " + probationEnd
                            + "; change the probation end on the Employment section first"));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public EmployeeResponse get(UUID id) {
        return EmployeeResponse.from(require(id));
    }

    @Override
    @Transactional
    public EmployeeResponse update(UUID id, EmployeeRequest request) {
        Employee employee = require(id);
        Fields fields = validate(request, employee.getStatus());
        checkProbationStillFollowsJoining(employee, fields.dateOfJoining());

        if (employeeRepository.existsByTenantIdAndEmployeeNumberAndIdNot(
                employee.getTenantId(), fields.employeeNumber(), employee.getId())) {
            throw new DuplicateEmployeeNumberException(fields.employeeNumber());
        }

        if (fields.workEmail() != null
                && employeeRepository.existsByTenantIdAndWorkEmailIgnoreCaseAndIdNotAndDeletedFalse(
                        employee.getTenantId(), fields.workEmail(), employee.getId())) {
            throw new ValidationException(Map.of(
                    "workEmail",
                    "Work email " + fields.workEmail() + " already belongs to an employee in this tenant"));
        }

        if (employee.getStatus() == EmploymentStatus.TERMINATED && fields.status() != EmploymentStatus.TERMINATED) {
            // W-84.2: a leaver coming back counts again. SUSPENDED already counts, so leaving it is not checked.
            limitGuard.checkRoomFor(1);
        }

        boolean becomesTerminated =
                fields.status() == EmploymentStatus.TERMINATED && employee.getStatus() != EmploymentStatus.TERMINATED;
        fields.applyTo(employee, currentActor());
        assign(employee, request, employee.getTenantId());
        EmployeeResponse saved = EmployeeResponse.from(save(employee, fields.employeeNumber()));
        if (becomesTerminated && publisher != null) {
            // W-73.6: in this transaction, so a listener's write commits or rolls back with the termination.
            publisher.publishEvent(new EmployeeTerminatedEvent(saved.tenantId(), saved.id(), saved.terminationDate()));
        }
        return saved;
    }

    @Override
    @Transactional
    public EmployeeResponse terminate(UUID id, LocalDate terminationDate, String reason, String remarks, String actor) {
        Employee employee = require(id);
        if (employee.getStatus() == EmploymentStatus.TERMINATED) {
            // W-103.3: someone already marked them as left by hand; the record is not touched.
            return EmployeeResponse.from(employee);
        }
        Map<String, String> errors = new java.util.LinkedHashMap<>();
        if (terminationDate == null) {
            errors.put("terminationDate", "terminationDate is required");
        } else if (employee.getDateOfJoining() != null && terminationDate.isBefore(employee.getDateOfJoining())) {
            errors.put("terminationDate", "terminationDate cannot precede dateOfJoining");
        }
        String cleanReason = optional(errors, "terminationReason", reason, MAX_TERMINATION_REASON);
        String cleanRemarks = optional(errors, "terminationRemarks", remarks, MAX_TERMINATION_REMARKS);
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        String who = actor == null || actor.isBlank()
                ? currentActor()
                : (actor.length() > MAX_NAME ? actor.substring(0, MAX_NAME) : actor);
        employee.terminate(terminationDate, cleanReason, cleanRemarks, who);
        EmployeeResponse saved = EmployeeResponse.from(save(employee, employee.getEmployeeNumber()));
        if (publisher != null) {
            // In this transaction, as update does (W-73.6): payroll's listener commits or rolls back with it.
            publisher.publishEvent(new EmployeeTerminatedEvent(saved.tenantId(), saved.id(), saved.terminationDate()));
        }
        return saved;
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        Employee employee = require(id);
        employee.markDeleted(currentActor());
        employeeRepository.save(employee);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> displayNames(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        UUID tenantId = TenantContext.require();
        Map<UUID, String> names = new LinkedHashMap<>();
        for (Employee employee : employeeRepository.findByTenantIdAndIdIn(tenantId, ids)) {
            String name = Stream.of(employee.getFirstName(), employee.getLastName())
                    .filter(part -> part != null && !part.isBlank())
                    .collect(Collectors.joining(" "));
            names.put(employee.getId(), name.isBlank() ? employee.getEmployeeNumber() : name);
        }
        return names;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, EmployeeResponse> findByIdInIncludingDeleted(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        UUID tenantId = TenantContext.require();
        Map<UUID, EmployeeResponse> result = new LinkedHashMap<>();
        for (Employee employee : employeeRepository.findByTenantIdAndIdIn(tenantId, ids)) {
            result.put(employee.getId(), EmployeeResponse.from(employee));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmployeeResponse> listEmployedBetween(LocalDate start, LocalDate end) {
        Objects.requireNonNull(start, "start must not be null");
        Objects.requireNonNull(end, "end must not be null");
        if (start.isAfter(end)) {
            throw new IllegalArgumentException("start " + start + " is after end " + end);
        }
        UUID tenantId = TenantContext.require();
        return employeeRepository
                .findEmployedBetween(tenantId, start, end, EmploymentStatus.ACTIVE, EmploymentStatus.TERMINATED)
                .stream()
                .map(EmployeeResponse::from)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EmployeeResponse> currentEmployee() {
        UUID tenantId = TenantContext.require();
        // D-170: an acting-as session is the target user's session. PermissionService already answers
        // for the target; the employee record must follow, or the approvals inbox, My leave and every
        // other "my" screen show the real login's records with the target's permissions.
        Optional<ActingAs.Impersonation> actingAs = ActingAs.current();
        if (actingAs.isPresent()) {
            UUID targetUserAccountId = actingAs.get().targetUserAccountId();
            if (targetUserAccountId == null) {
                return Optional.empty();
            }
            return employeeRepository
                    .findByTenantIdAndUserAccountIdAndDeletedFalse(tenantId, targetUserAccountId)
                    .map(EmployeeResponse::from);
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return Optional.empty();
        }
        String subject = auth.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : auth.getName();
        if (subject == null || subject.isBlank()) {
            return Optional.empty();
        }
        UUID keycloakUserId;
        try {
            keycloakUserId = UUID.fromString(subject);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        Optional<UserAccount> account = userProfileSyncService.find(tenantId, keycloakUserId);
        if (account.isEmpty()) {
            return Optional.empty();
        }
        return employeeRepository
                .findByTenantIdAndUserAccountIdAndDeletedFalse(
                        tenantId, account.get().getId())
                .map(EmployeeResponse::from);
    }

    @Override
    @Transactional
    public EmployeeResponse linkLogin(UUID id, UUID userAccountId) {
        Employee employee = require(id);
        if (userAccountId == null) {
            employee.setUserAccountId(null);
            return EmployeeResponse.from(save(employee, employee.getEmployeeNumber()));
        }
        UUID tenantId = TenantContext.require();
        boolean userVisible = userAccountRepository
                .findById(userAccountId)
                .filter(account -> tenantId.equals(account.getTenantId()))
                .isPresent();
        if (!userVisible) {
            throw new ValidationException(
                    Map.of("userAccountId", "No user account " + userAccountId + " in this tenant"));
        }
        Optional<Employee> existing =
                employeeRepository.findByTenantIdAndUserAccountIdAndDeletedFalse(tenantId, userAccountId);
        if (existing.isPresent() && !existing.get().getId().equals(id)) {
            throw new DuplicateUserAccountLinkException(userAccountId);
        }
        employee.setUserAccountId(userAccountId);
        return EmployeeResponse.from(save(employee, employee.getEmployeeNumber()));
    }

    /**
     * Resolves and assigns the three org masters — W-14.1, spec section 3 and section 7.
     *
     * <p><strong>This is the only thing stopping a cross-tenant assignment, and it has to be.</strong>
     * The columns carry foreign keys ({@code V014__employee_org_columns.sql}), but PostgreSQL runs
     * referential-integrity checks as the table owner with row security off, and the owner here is
     * {@code migration_user}. So the database will happily accept an employee in tenant A pointing at
     * a department in tenant B: the row exists, the key resolves, and no policy is consulted. Every id
     * is therefore looked up through {@code findByIdAndTenantId} in the bound tenant, and one that
     * does not resolve is a field error rather than a silent null — a request that names a department
     * and gets an employee with none would be the worst of the three outcomes.
     *
     * <p>Inactive masters are refused too, <em>unless the employee already holds that exact one</em>.
     * That is what "deactivating hides a value from new assignments without breaking the employees who
     * hold it" means in practice (spec section 4): the employee can be updated, renamed and
     * terminated while keeping a retired department, and cannot be moved into one.
     */
    private void assign(Employee employee, EmployeeRequest request, UUID tenantId) {
        Map<String, String> errors = new LinkedHashMap<>();
        Department department = resolve(
                departmentRepository,
                request.departmentId(),
                tenantId,
                "departmentId",
                "department",
                employee.getDepartment(),
                errors);
        Designation designation = resolve(
                designationRepository,
                request.designationId(),
                tenantId,
                "designationId",
                "designation",
                employee.getDesignation(),
                errors);
        WorkLocation workLocation = resolve(
                workLocationRepository,
                request.workLocationId(),
                tenantId,
                "workLocationId",
                "work location",
                employee.getWorkLocation(),
                errors);

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        employee.assign(department, designation, workLocation);
    }

    /**
     * One org master, looked up inside the bound tenant.
     *
     * @param current what the employee holds now, so a record that has since been deactivated is not
     *     torn off an employee who legitimately holds it
     * @return the record, or null when the request named none
     */
    private <T extends OrgMaster> T resolve(
            OrgMasterRepository<T> repository,
            UUID id,
            UUID tenantId,
            String field,
            String kind,
            OrgMaster current,
            Map<String, String> errors) {
        if (id == null) {
            return null;
        }
        Optional<T> found = repository.findByIdAndTenantId(id, tenantId);
        if (found.isEmpty()) {
            // Deliberately the same message whether the record does not exist at all or belongs to
            // another tenant. Telling the two apart would let a caller enumerate another tenant's ids.
            errors.put(field, "No " + kind + " " + id + " in this tenant");
            return null;
        }
        T master = found.get();
        if (!master.isActive() && (current == null || !id.equals(current.getId()))) {
            errors.put(field, "The " + kind + " " + master.getCode() + " is inactive and cannot be assigned");
        }
        return master;
    }

    /**
     * The live employee with this id in the bound tenant, or {@link NotFoundException}.
     *
     * <p>The single read path in this class, so "soft-deleted rows are invisible" is one line rather
     * than a predicate each method has to remember. A soft-deleted employee is a {@code 404} and not
     * a {@code 410}: to a caller that never saw it, it does not exist.
     */
    private Employee require(UUID id) {
        UUID tenantId = TenantContext.require();
        return employeeRepository
                .findByIdAndTenantIdAndDeletedFalse(id, tenantId)
                .orElseThrow(() -> new NotFoundException(id));
    }

    /**
     * Flushes now, so the unique index speaks while this method can still translate it.
     *
     * <p>Without the flush the violation surfaces at commit, outside every catch here, and reaches
     * the client as a {@code 500} carrying SQL.
     */
    private Employee save(Employee employee, String employeeNumber) {
        try {
            return employeeRepository.saveAndFlush(employee);
        } catch (DataIntegrityViolationException e) {
            // Only the employee-number index means "duplicate". This catch used to translate every
            // integrity violation into DuplicateEmployeeNumberException, which meant a foreign-key
            // failure on tenant_id — a token naming a tenant with no core.tenant row, which
            // V010__employee.sql:6 makes possible — was reported to the caller as "employee number
            // EMP-0001 is already in use in this tenant". The real cause was swallowed and the
            // message was false. Anything that is not this index is rethrown unchanged.
            if (namesEmployeeNumberIndex(e)) {
                throw new DuplicateEmployeeNumberException(employeeNumber);
            }
            if (namesUserAccountIndex(e)) {
                throw new DuplicateUserAccountLinkException(employee.getUserAccountId());
            }
            throw e;
        }
    }

    /** The unique index from {@code V010__employee.sql:47}, by name, anywhere in the cause chain. */
    private static boolean namesEmployeeNumberIndex(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.contains(EMPLOYEE_NUMBER_INDEX)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /** The unique index from {@code V026__employee_user_account.sql}, by name, anywhere in the cause chain. */
    private static boolean namesUserAccountIndex(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.contains(USER_ACCOUNT_INDEX)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /**
     * The authenticated subject, for {@code created_by} / {@code updated_by}.
     *
     * <p>Falls back to {@code system} rather than failing: a migration or a scheduled job legitimately
     * has no principal, and refusing to write an employee because nobody is logged in would be a
     * strange way to enforce an audit column. Who may call at all is settled by the filter chain long
     * before here.
     */
    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null
                || !auth.isAuthenticated()
                || auth.getName() == null
                || auth.getName().isBlank()) {
            return Employee.ACTOR_SYSTEM;
        }
        String name = auth.getName();
        return name.length() > MAX_NAME ? name.substring(0, MAX_NAME) : name;
    }

    /**
     * Checks one request and returns the cleaned values.
     *
     * @param currentStatus the status the row holds now, or null when creating. A status transition
     *     is only meaningful against something.
     */
    private static Fields validate(EmployeeRequest request, EmploymentStatus currentStatus) {
        if (request == null) {
            throw new ValidationException(Map.of("request", "A request body is required"));
        }
        Map<String, String> errors = new LinkedHashMap<>();

        String employeeNumber = required(errors, "employeeNumber", request.employeeNumber(), MAX_EMPLOYEE_NUMBER);
        String firstName = toTitleCase(required(errors, "firstName", request.firstName(), MAX_NAME));
        String middleName = toTitleCase(optional(errors, "middleName", request.middleName(), MAX_NAME));
        String lastName = toTitleCase(optional(errors, "lastName", request.lastName(), MAX_NAME));
        String gender = optional(errors, "gender", request.gender(), MAX_GENDER);
        if (gender != null) {
            Optional<Gender> parsed = Gender.parse(gender);
            if (parsed.isPresent()) {
                gender = parsed.get().name();
            } else {
                errors.put("gender", "gender must be one of MALE, FEMALE, OTHER, UNDISCLOSED");
            }
        }
        String workEmail = optional(errors, "workEmail", request.workEmail(), MAX_WORK_EMAIL);
        String mobile = optional(errors, "mobile", request.mobile(), MAX_MOBILE);

        if (workEmail != null && !workEmail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            errors.put("workEmail", "workEmail is not an email address");
        }

        LocalDate dateOfJoining = request.dateOfJoining();
        if (dateOfJoining == null) {
            errors.put("dateOfJoining", "dateOfJoining is required");
        }

        // A null status on update means "leave it where it is", so a client that omits the field
        // cannot silently revive a terminated employee. On create there is nothing to leave it at,
        // and ACTIVE is what creating an employee means.
        EmploymentStatus status = request.status() != null
                ? request.status()
                : (currentStatus != null ? currentStatus : EmploymentStatus.ACTIVE);

        if (currentStatus != null && !currentStatus.canTransitionTo(status)) {
            errors.put("status", "An employee cannot go from " + currentStatus + " to " + status);
        }

        LocalDate terminationDate = request.terminationDate();
        if (status.requiresTerminationDate() && terminationDate == null) {
            errors.put("terminationDate", "terminationDate is required when status is " + status);
        }
        if (!status.requiresTerminationDate() && terminationDate != null) {
            errors.put("terminationDate", "terminationDate may only be set when status is TERMINATED");
        }
        if (terminationDate != null && dateOfJoining != null && terminationDate.isBefore(dateOfJoining)) {
            errors.put("terminationDate", "terminationDate cannot precede dateOfJoining");
        }

        // BUG-D4-20. The reason and remarks describe the termination, so they follow the same rule as
        // its date: allowed only while the employee is TERMINATED, and both optional even then - the
        // dialog insists on a reason, but an import or an older client may not have one to give.
        String terminationReason =
                optional(errors, "terminationReason", request.terminationReason(), MAX_TERMINATION_REASON);
        String terminationRemarks =
                optional(errors, "terminationRemarks", request.terminationRemarks(), MAX_TERMINATION_REMARKS);
        if (!status.requiresTerminationDate() && terminationReason != null) {
            errors.put("terminationReason", "terminationReason may only be set when status is TERMINATED");
        }
        if (!status.requiresTerminationDate() && terminationRemarks != null) {
            errors.put("terminationRemarks", "terminationRemarks may only be set when status is TERMINATED");
        }

        // D-40. Create only: on update the three are ignored (EmployeeRequest), so refusing a value
        // that would not be written would be an error about nothing.
        if (currentStatus == null) {
            EmploymentTerms.check(errors, dateOfJoining, request.probationEndDate(), request.noticePeriodDays());
        }

        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        return new Fields(
                employeeNumber,
                firstName,
                middleName,
                lastName,
                gender,
                dateOfJoining,
                terminationDate,
                terminationReason,
                terminationRemarks,
                status,
                workEmail,
                mobile,
                request.portalEnabled() == null || request.portalEnabled());
    }

    private static String required(Map<String, String> errors, String field, String value, int max) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            errors.put(field, field + " is required");
            return null;
        }
        return lengthChecked(errors, field, trimmed, max);
    }

    private static String optional(Map<String, String> errors, String field, String value, int max) {
        String trimmed = trimToNull(value);
        return trimmed == null ? null : lengthChecked(errors, field, trimmed, max);
    }

    private static String lengthChecked(Map<String, String> errors, String field, String value, int max) {
        if (value.length() > max) {
            errors.put(field, field + " must be at most " + max + " characters");
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * BUG-D4-17. Capitalises a name typed in all lower case ("asha rao" becomes "Asha Rao") and
     * leaves anything else exactly as typed. A word that already holds a capital letter was cased on
     * purpose - "McDonald", "D'Souza", "A.K.", "HR" - and rewriting it to "Mcdonald", "D'souza",
     * "A.k." or "Hr" on every save would be the defect, not the fix. One capital anywhere in the value
     * means the whole value was cased by hand and is kept.
     */
    static String toTitleCase(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.chars().anyMatch(Character::isUpperCase)) {
            return trimmed;
        }
        StringBuilder sb = new StringBuilder(trimmed.length());
        boolean startOfWord = true;
        for (char c : trimmed.toCharArray()) {
            sb.append(startOfWord ? Character.toTitleCase(c) : c);
            startOfWord = Character.isWhitespace(c);
        }
        return sb.toString();
    }

    /** The validated, cleaned request. Exists so {@link #validate} returns values rather than mutating. */
    private record Fields(
            String employeeNumber,
            String firstName,
            String middleName,
            String lastName,
            String gender,
            LocalDate dateOfJoining,
            LocalDate terminationDate,
            String terminationReason,
            String terminationRemarks,
            EmploymentStatus status,
            String workEmail,
            String mobile,
            boolean portalEnabled) {

        void applyTo(Employee employee, String actor) {
            employee.apply(
                    employeeNumber,
                    firstName,
                    middleName,
                    lastName,
                    gender,
                    dateOfJoining,
                    terminationDate,
                    terminationReason,
                    terminationRemarks,
                    status,
                    workEmail,
                    mobile,
                    portalEnabled,
                    actor);
        }
    }
}
