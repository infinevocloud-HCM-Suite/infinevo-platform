package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LeavePolicyDocumentThresholdTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID leaveTypeId = UUID.randomUUID();

    private LeaveTypeRepository leaveTypeRepository;
    private LeavePolicyRepository leavePolicyRepository;
    private LeaveTypeService service;

    @BeforeEach
    void setUp() {
        leaveTypeRepository = mock(LeaveTypeRepository.class);
        leavePolicyRepository = mock(LeavePolicyRepository.class);
        LeavePolicyEligibilityRepository eligibilityRepository = mock(LeavePolicyEligibilityRepository.class);

        when(leavePolicyRepository.save(any(LeavePolicy.class))).thenAnswer(inv -> {
            LeavePolicy saved = inv.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(UUID.randomUUID());
            }
            return saved;
        });

        service = new LeaveTypeServiceImpl(leaveTypeRepository, leavePolicyRepository, eligibilityRepository);
    }

    private static LeavePolicyRequest request(boolean requiresDoc, BigDecimal afterDays) {
        return new LeavePolicyRequest(
                BigDecimal.valueOf(12),
                false,
                null,
                null,
                true,
                ResetFrequency.YEARLY,
                false,
                null,
                null,
                requiresDoc,
                afterDays,
                null,
                null,
                false,
                false,
                ExceedBalanceMode.NO_LIMIT,
                null,
                false,
                null,
                null,
                null,
                List.of());
    }

    @Test
    @DisplayName("Sick Leave policy persists documentRequiredAfterDays threshold")
    void sickLeavePolicyPersistsThreshold() {
        LeaveType sl = new LeaveType(
                tenantId, "SL", "Sick Leave", true, LeaveUnit.DAYS, true, LocalDate.of(2025, 1, 1), null, true);
        sl.setId(leaveTypeId);
        when(leaveTypeRepository.findByTenantIdAndId(tenantId, leaveTypeId)).thenReturn(Optional.of(sl));

        LeavePolicyResponse response =
                service.configurePolicy(tenantId, leaveTypeId, request(true, BigDecimal.valueOf(2)));

        assertThat(response.requiresDocument()).isTrue();
        assertThat(response.documentRequiredAfterDays()).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("Non-Sick Leave policy refuses documentRequiredAfterDays threshold")
    void nonSickLeavePolicyRefusesThreshold() {
        LeaveType cl = new LeaveType(
                tenantId, "CL", "Casual Leave", true, LeaveUnit.DAYS, true, LocalDate.of(2025, 1, 1), null, true);
        cl.setId(leaveTypeId);
        when(leaveTypeRepository.findByTenantIdAndId(tenantId, leaveTypeId)).thenReturn(Optional.of(cl));

        assertThatThrownBy(() -> service.configurePolicy(tenantId, leaveTypeId, request(true, BigDecimal.valueOf(2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Sick Leave");
    }

    @Test
    @DisplayName("isDocumentRequiredForDays evaluates strictly greater than threshold")
    void documentRequiredForDaysBoundary() {
        LeavePolicy policy = new LeavePolicy();
        policy.setRequiresDocument(true);
        policy.setDocumentRequiredAfterDays(new BigDecimal("2.00"));

        assertThat(policy.isDocumentRequiredForDays(new BigDecimal("1.00"))).isFalse();
        assertThat(policy.isDocumentRequiredForDays(new BigDecimal("2.00"))).isFalse();
        assertThat(policy.isDocumentRequiredForDays(new BigDecimal("2.50"))).isTrue();
        assertThat(policy.isDocumentRequiredForDays(new BigDecimal("3.00"))).isTrue();

        policy.setDocumentRequiredAfterDays(null);
        assertThat(policy.isDocumentRequiredForDays(new BigDecimal("1.00"))).isTrue();

        policy.setRequiresDocument(false);
        assertThat(policy.isDocumentRequiredForDays(new BigDecimal("5.00"))).isFalse();
    }
}
