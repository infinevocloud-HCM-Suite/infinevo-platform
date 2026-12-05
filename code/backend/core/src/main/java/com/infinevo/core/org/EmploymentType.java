package com.infinevo.core.org;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * One employment type in one company (W-125.1) — {@code core.employment_type},
 * {@code migration/src/main/resources/db/migration/core/V304__employment_type_master.sql}.
 *
 * <p>The fourth org master, and like {@link WorkLocation} it adds to the common shape: a system
 * {@link EmploymentNature} and the company's default flag. Every company is seeded with eight
 * (PERMANENT the default) by the migration and by a trigger on {@code core.tenant}.
 *
 * <p><strong>The code is fixed once created.</strong> Seeded codes are what W-125.14 seeds statutory
 * defaults by, so a rename of PERMANENT to something else must not change what it is. The name, the
 * nature and the active flag can change — {@link EmploymentTypeServiceImpl}.
 *
 * <p><strong>One default per company, and it is active.</strong> The partial unique index on
 * {@code (tenant_id) WHERE is_default} is the backstop; the service refuses first, with a sentence.
 */
@Entity
@Table(
        name = "employment_type",
        schema = "core",
        indexes = {
            @Index(name = "uk_employment_type_tenant_code", columnList = "tenant_id, code", unique = true),
            @Index(name = "idx_employment_type_tenant_is_active", columnList = "tenant_id, is_active")
        })
public class EmploymentType extends OrgMaster {

    @Enumerated(EnumType.STRING)
    @Column(name = "nature", nullable = false, length = 24)
    private EmploymentNature nature = EmploymentNature.EMPLOYEE;

    @Column(name = "is_default", nullable = false)
    private boolean defaultType = false;

    protected EmploymentType() {}

    EmploymentType(UUID tenantId, String actor) {
        super(tenantId, actor);
    }

    public EmploymentNature getNature() {
        return nature;
    }

    public boolean isDefaultType() {
        return defaultType;
    }

    /** Called only by {@link EmploymentTypeServiceImpl}, after its rules have run. */
    void applyNature(EmploymentNature nature) {
        this.nature = nature;
    }

    /** Called only by {@link EmploymentTypeServiceImpl}, after its rules have run. */
    void markDefault(boolean defaultType) {
        this.defaultType = defaultType;
    }
}
