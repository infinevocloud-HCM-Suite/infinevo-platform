package com.infinevo.core.employee;

import com.infinevo.core.authz.UsersHoldingAction;
import com.infinevo.core.org.EmploymentNature;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Paginated, filtered, free-text search over a tenant's employees (W-13.3, spec section 4).
 */
@Service
public class EmployeeQueryService {

    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS = Set.of(
            "id", "firstName", "lastName", "employeeNumber", "dateOfJoining", "status", "workEmail", "createdAt");

    private final EmployeeRepository repository;
    private final PermissionService permissionService;
    private final UsersHoldingAction usersHoldingAction;

    public EmployeeQueryService(EmployeeRepository repository, PermissionService permissionService) {
        this(repository, permissionService, (UsersHoldingAction) null);
    }

    @Autowired
    public EmployeeQueryService(
            EmployeeRepository repository,
            PermissionService permissionService,
            ObjectProvider<UsersHoldingAction> usersHoldingAction) {
        this(repository, permissionService, usersHoldingAction.getIfAvailable());
    }

    public EmployeeQueryService(
            EmployeeRepository repository, PermissionService permissionService, UsersHoldingAction usersHoldingAction) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.permissionService = Objects.requireNonNull(permissionService, "permissionService must not be null");
        this.usersHoldingAction = usersHoldingAction;
    }

    /**
     * Lists and searches employees in the bound tenant.
     *
     * @param q            free-text prefix, matched against first name, last name, employee
     *                     number and work email; {@code null} or blank means no text filter
     * @param status       employment status filter; {@code null} means all statuses
     * @param includeDeleted if true, includes soft-deleted rows — requires
     *                       {@code core.employee.delete}
     * @param pageable     page, size and sort from the request; size is clamped
     * @return a page of summaries, never another tenant's rows
     */
    @Transactional(readOnly = true)
    public Page<EmployeeSummaryResponse> search(
            String q, EmploymentStatus status, boolean includeDeleted, Pageable pageable) {
        return search(q, status, includeDeleted, null, pageable);
    }

    /**
     * Lists and searches employees in the bound tenant, optionally restricting to employees linked to an active
     * user holding at least one action in {@code holdsAnyAction} (W-126.4).
     */
    @Transactional(readOnly = true)
    public Page<EmployeeSummaryResponse> search(
            String q,
            EmploymentStatus status,
            boolean includeDeleted,
            Collection<String> holdsAnyAction,
            Pageable pageable) {
        return search(q, status, includeDeleted, holdsAnyAction, null, pageable);
    }

    /**
     * Lists and searches employees in the bound tenant, optionally restricting to employees linked to an active
     * user holding at least one action in {@code holdsAnyAction} (W-126.4) and/or having {@code employmentNature}.
     */
    @Transactional(readOnly = true)
    public Page<EmployeeSummaryResponse> search(
            String q,
            EmploymentStatus status,
            boolean includeDeleted,
            Collection<String> holdsAnyAction,
            EmploymentNature employmentNature,
            Pageable pageable) {

        UUID tenantId = TenantContext.require();

        if (includeDeleted) {
            permissionService.require("core.employee.delete");
        }

        Pageable clamped = clamp(pageable);
        String safeQ = (q != null && !q.trim().isEmpty())
                ? q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                : null;

        if (holdsAnyAction != null && !holdsAnyAction.isEmpty() && usersHoldingAction != null) {
            List<UUID> accountIds = usersHoldingAction.userAccountIds(tenantId, holdsAnyAction);
            if (accountIds.isEmpty()) {
                return Page.empty(clamped);
            }
            return repository
                    .searchByUserAccountIds(tenantId, safeQ, status, includeDeleted, accountIds, clamped)
                    .map(EmployeeSummaryResponse::from);
        }

        Page<Employee> page = employmentNature != null
                ? repository.searchByEmploymentNature(
                        tenantId, safeQ, status, includeDeleted, employmentNature, clamped)
                : repository.search(tenantId, safeQ, status, includeDeleted, clamped);
        return page.map(EmployeeSummaryResponse::from);
    }

    /**
     * Whether the caller may search employees as the list and every employee picker do
     * ({@code GET /v1/employees} needs {@code core.employee.read}). W-114.29: the helper's HR steps find a person by
     * name or number only when this holds, so a step never looks up someone the screen would not show.
     */
    public boolean canSearch() {
        return permissionService.holds(SEARCH_ACTION);
    }

    /** The action {@link #canSearch} checks. */
    public static final String SEARCH_ACTION = "core.employee.read";

    /** At most this many rows from {@link #joinedBetween} and {@link #leftBetween}; the page carries the total. */
    public static final int MAX_DATED_ROWS = 50;

    /** How {@link #headcountBy} groups. */
    public enum HeadcountGroup {
        DEPARTMENT,
        LOCATION
    }

    /** W-114.19: live employees who joined in {@code [start, end]}, earliest first, at most 50. */
    @Transactional(readOnly = true)
    public Page<Employee> joinedBetween(LocalDate start, LocalDate end) {
        return repository.findJoinedBetween(TenantContext.require(), start, end, PageRequest.of(0, MAX_DATED_ROWS));
    }

    /** W-114.19: live employees whose last working date is in {@code [start, end]}, earliest first, at most 50. */
    @Transactional(readOnly = true)
    public Page<Employee> leftBetween(LocalDate start, LocalDate end) {
        return repository.findLeftBetween(TenantContext.require(), start, end, PageRequest.of(0, MAX_DATED_ROWS));
    }

    /** D-174: everyone {@link #joinedBetween} covers (not only its first 50), counted per department. */
    @Transactional(readOnly = true)
    public List<EmployeeRepository.GroupCount> joinedByDepartment(LocalDate start, LocalDate end) {
        return repository.countJoinedBetweenByDepartment(TenantContext.require(), start, end);
    }

    /** D-174: everyone {@link #leftBetween} covers (not only its first 50), counted per department. */
    @Transactional(readOnly = true)
    public List<EmployeeRepository.GroupCount> leftByDepartment(LocalDate start, LocalDate end) {
        return repository.countLeftBetweenByDepartment(TenantContext.require(), start, end);
    }

    /** W-114.19: the employees the limit guard counts - live and not terminated. */
    @Transactional(readOnly = true)
    public long headcount() {
        return repository.countByTenantIdAndDeletedFalseAndStatusNot(
                TenantContext.require(), EmploymentStatus.TERMINATED);
    }

    /** W-114.19: {@link #headcount()}'s employees per department or work location; the counts add up to it. */
    @Transactional(readOnly = true)
    public List<EmployeeRepository.GroupCount> headcountBy(HeadcountGroup group) {
        UUID tenantId = TenantContext.require();
        return group == HeadcountGroup.LOCATION
                ? repository.countByWorkLocation(tenantId, EmploymentStatus.TERMINATED)
                : repository.countByDepartment(tenantId, EmploymentStatus.TERMINATED);
    }

    /**
     * Clamps the page size to [{@code 1}, {@link #MAX_PAGE_SIZE}], validates sort fields, and applies
     * deterministic tie-breaking ({@code id ASC}).
     */
    private static Pageable clamp(Pageable pageable) {
        int size = Math.min(Math.max(pageable.getPageSize(), 1), MAX_PAGE_SIZE);
        Sort sort = pageable.getSort();

        if (sort.isSorted()) {
            for (Sort.Order order : sort) {
                if (!ALLOWED_SORT_FIELDS.contains(order.getProperty())) {
                    throw new IllegalArgumentException("Invalid sort field: " + order.getProperty());
                }
            }
            if (sort.getOrderFor("id") == null) {
                sort = sort.and(Sort.by("id").ascending());
            }
        } else {
            sort = Sort.by("employeeNumber").ascending().and(Sort.by("id").ascending());
        }

        return PageRequest.of(pageable.getPageNumber(), size, sort);
    }
}
