package com.infinevo.core.org;

import com.infinevo.shared.tenant.TenantContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The employment type service (W-125.1) — the designation service's shape
 * ({@link DesignationServiceImpl}) with the rules only this master has:
 *
 * <ul>
 *   <li>the code is fixed once created (name, nature and active can change);
 *   <li>one default per company, and it is active: the default cannot be made inactive, unset or
 *       deleted, and a second default is refused rather than moved — {@link #makeDefault} moves it;
 *   <li>a type an employment record holds cannot be deleted ({@code 409}, as every master).
 * </ul>
 *
 * <p>The default rules are checked here <em>and</em> by the partial unique index
 * {@code uk_employment_type_tenant_default} in {@code V304__employment_type_master.sql}: the check
 * gives a sentence, the index holds when two requests race. {@link #translateIntegrityViolation}
 * makes the second read like the first — the filing-address pattern of {@link WorkLocationServiceImpl}.
 */
@Service
public class EmploymentTypeServiceImpl
        extends AbstractOrgMasterServiceImpl<EmploymentType, EmploymentTypeRequest, EmploymentTypeResponse>
        implements EmploymentTypeService {

    /** The unique index from {@code V304__employment_type_master.sql}. */
    static final String CODE_INDEX = "uk_employment_type_tenant_code";

    /** The partial unique index that caps a company at one default — {@code V304__employment_type_master.sql}. */
    static final String DEFAULT_INDEX = "uk_employment_type_tenant_default";

    private final EmploymentTypeRepository repository;

    public EmploymentTypeServiceImpl(EmploymentTypeRepository repository) {
        super(repository);
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    protected String kind() {
        return "employment type";
    }

    @Override
    protected String uniqueCodeIndexName() {
        return CODE_INDEX;
    }

    @Override
    protected EmploymentType newEntity(UUID tenantId, String actor) {
        return new EmploymentType(tenantId, actor);
    }

    @Override
    protected EmploymentTypeResponse toResponse(EmploymentType entity) {
        long holders = entity.getId() == null ? 0 : repository.countHolders(entity.getTenantId(), entity.getId());
        return EmploymentTypeResponse.from(entity, holders);
    }

    /** Employment records in this company holding the type — deleted employees' records included. */
    @Override
    protected long countAssigned(UUID tenantId, UUID id) {
        return repository.countHolders(tenantId, id);
    }

    /**
     * The code-is-fixed and default rules, before the entity is touched (see
     * {@link AbstractOrgMasterServiceImpl#checkTenantInvariants} for why before).
     */
    @Override
    protected void checkTenantInvariants(EmploymentTypeRequest request, UUID id, UUID tenantId) {
        boolean currentlyDefault = false;
        boolean currentlyActive = true;
        if (id != null) {
            EmploymentType current =
                    repository.findByIdAndTenantId(id, tenantId).orElseThrow(() -> new NotFoundException(kind(), id));
            String code = trimToNull(request.code());
            if (code != null && !code.equals(current.getCode())) {
                throw new ValidationException(Map.of(
                        "code",
                        "The code of an employment type cannot be changed once created (it is " + current.getCode()
                                + "). Change the name instead."));
            }
            currentlyDefault = current.isDefaultType();
            currentlyActive = current.isActive();
            if (currentlyDefault && Boolean.FALSE.equals(request.defaultType())) {
                throw new DefaultTypeException("Employment type " + current.getCode()
                        + " is the company default. Make another type the default instead; a company always"
                        + " has one.");
            }
            if (currentlyDefault && Boolean.FALSE.equals(request.active())) {
                throw new DefaultTypeException("Employment type " + current.getCode()
                        + " is the company default and cannot be made inactive. Make another type the default"
                        + " first.");
            }
        }
        if (!Boolean.TRUE.equals(request.defaultType()) || currentlyDefault) {
            return;
        }
        boolean willBeActive = request.active() != null ? request.active() : currentlyActive;
        if (!willBeActive) {
            throw new DefaultTypeException("An inactive employment type cannot be the company default.");
        }
        repository
                .findByTenantIdAndDefaultTypeTrue(tenantId)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw secondDefault(other.getCode());
                });
    }

    @Override
    protected void applyExtra(EmploymentType entity, EmploymentTypeRequest request) {
        if (request.nature() != null) {
            entity.applyNature(request.nature());
        }
        if (Boolean.TRUE.equals(request.defaultType())) {
            entity.markDefault(true);
        }
    }

    /** The partial unique index, when two requests race past {@link #checkTenantInvariants}. */
    @Override
    protected RuntimeException translateIntegrityViolation(DataIntegrityViolationException e) {
        if (namesIndex(e, DEFAULT_INDEX)) {
            return secondDefault(null);
        }
        return e;
    }

    @Override
    @Transactional(readOnly = true)
    public List<EmploymentTypeResponse> list(boolean activeOnly) {
        UUID tenantId = TenantContext.require();
        List<EmploymentType> rows = activeOnly
                ? repository.findByTenantIdAndActiveTrueOrderByCodeAsc(tenantId)
                : repository.findByTenantIdOrderByCodeAsc(tenantId);
        // One count query for the whole list, not one per row.
        Map<UUID, Long> holders = new HashMap<>();
        for (Object[] row : repository.countHoldersByType(tenantId)) {
            holders.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        return rows.stream()
                .map(t -> EmploymentTypeResponse.from(t, holders.getOrDefault(t.getId(), 0L)))
                .toList();
    }

    /**
     * Locks the row before the shared update reads it, so the read below sees any {@link #makeDefault}
     * that committed first and the whole-row write cannot put back a stale default flag.
     */
    @Override
    @Transactional
    public EmploymentTypeResponse update(UUID id, EmploymentTypeRequest request) {
        UUID tenantId = TenantContext.require();
        lock(id, tenantId);
        return super.update(id, request);
    }

    @Override
    @Transactional
    public void delete(UUID id) {
        UUID tenantId = TenantContext.require();
        EmploymentType entity = lock(id, tenantId);
        if (entity.isDefaultType()) {
            throw new DefaultTypeException("Employment type " + entity.getCode()
                    + " is the company default and cannot be deleted. Make another type the default first.");
        }
        super.delete(id);
    }

    @Override
    @Transactional
    public EmploymentTypeResponse makeDefault(UUID id) {
        UUID tenantId = TenantContext.require();
        EmploymentType target = lock(id, tenantId);
        if (target.isDefaultType()) {
            return toResponse(target);
        }
        if (!target.isActive()) {
            throw new DefaultTypeException("Employment type " + target.getCode()
                    + " is inactive. Make it active before making it the company default.");
        }
        String actor = currentActor();
        try {
            // Cleared and flushed first: the partial unique index is checked per statement, so the new
            // default cannot be written while the old one still holds the flag.
            for (EmploymentType previous : repository.lockDefaults(tenantId)) {
                previous.markDefault(false);
                previous.apply(previous.getCode(), previous.getName(), previous.isActive(), actor);
                repository.saveAndFlush(previous);
            }
            target.markDefault(true);
            target.apply(target.getCode(), target.getName(), target.isActive(), actor);
            return toResponse(repository.saveAndFlush(target));
        } catch (DataIntegrityViolationException e) {
            throw translateIntegrityViolation(e);
        }
    }

    private static DefaultTypeException secondDefault(String existingCode) {
        return new DefaultTypeException((existingCode == null
                        ? "This company already has a default employment type."
                        : "Employment type " + existingCode + " is already the company default.")
                + " A company has one default: use Make default on the type you want, which moves it.");
    }

    /** This company's type, row-locked for the rest of the transaction, or {@link NotFoundException}. */
    private EmploymentType lock(UUID id, UUID tenantId) {
        return repository.lockByIdAndTenantId(id, tenantId).orElseThrow(() -> new NotFoundException(kind(), id));
    }
}
