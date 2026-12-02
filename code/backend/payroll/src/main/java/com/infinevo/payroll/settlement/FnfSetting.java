package com.infinevo.payroll.settlement;

import com.infinevo.shared.audit.Audited;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Company settlement setting in schema payroll (W-90): how a day of encashed leave and a day of notice
 * are valued. A tenant with no row uses the two defaults.
 */
@Entity
@Audited
@Table(name = "fnf_setting", schema = "payroll")
public class FnfSetting {

    public static final LeaveDayRate DEFAULT_LEAVE_DAY_RATE = LeaveDayRate.BASIC_DA_30;
    public static final NoticeDayRate DEFAULT_NOTICE_DAY_RATE = NoticeDayRate.GROSS_30;
    private static final String ACTOR_SYSTEM = "system";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_day_rate", nullable = false, length = 20)
    private LeaveDayRate leaveDayRate = DEFAULT_LEAVE_DAY_RATE;

    @Enumerated(EnumType.STRING)
    @Column(name = "notice_day_rate", nullable = false, length = 20)
    private NoticeDayRate noticeDayRate = DEFAULT_NOTICE_DAY_RATE;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = ACTOR_SYSTEM;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = ACTOR_SYSTEM;

    protected FnfSetting() {}

    public FnfSetting(UUID tenantId, String createdBy) {
        this.tenantId = tenantId;
        this.createdBy = (createdBy != null && !createdBy.isBlank()) ? createdBy : ACTOR_SYSTEM;
        this.updatedBy = this.createdBy;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public LeaveDayRate getLeaveDayRate() {
        return leaveDayRate;
    }

    public void setLeaveDayRate(LeaveDayRate leaveDayRate) {
        this.leaveDayRate = leaveDayRate;
    }

    public NoticeDayRate getNoticeDayRate() {
        return noticeDayRate;
    }

    public void setNoticeDayRate(NoticeDayRate noticeDayRate) {
        this.noticeDayRate = noticeDayRate;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = (updatedBy != null && !updatedBy.isBlank()) ? updatedBy : ACTOR_SYSTEM;
    }
}
