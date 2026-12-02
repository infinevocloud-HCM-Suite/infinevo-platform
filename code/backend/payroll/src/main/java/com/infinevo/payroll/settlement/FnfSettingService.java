package com.infinevo.payroll.settlement;

import com.infinevo.shared.tenant.TenantContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and saves the company settlement setting (W-90).
 */
@Service
@Transactional
public class FnfSettingService {

    private static final Logger log = LoggerFactory.getLogger(FnfSettingService.class);

    private final FnfSettingRepository repository;

    public FnfSettingService(FnfSettingRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Transactional(readOnly = true)
    public FnfSettingValues get() {
        UUID tenantId = TenantContext.require();
        return repository
                .findByTenantId(tenantId)
                .map(s -> new FnfSettingValues(s.getLeaveDayRate(), s.getNoticeDayRate()))
                .orElseGet(() ->
                        new FnfSettingValues(FnfSetting.DEFAULT_LEAVE_DAY_RATE, FnfSetting.DEFAULT_NOTICE_DAY_RATE));
    }

    public FnfSettingValues save(FnfSettingValues request) {
        UUID tenantId = TenantContext.require();
        Map<String, String> errors = new LinkedHashMap<>();
        if (request == null || request.leaveDayRate() == null) {
            errors.put("leaveDayRate", "must be BASIC_DA_30, BASIC_DA_26 or GROSS_30");
        }
        if (request == null || request.noticeDayRate() == null) {
            errors.put("noticeDayRate", "must be GROSS_30 or BASIC_30");
        }
        if (!errors.isEmpty()) {
            throw new SettlementValidationException("Invalid settlement setting", errors);
        }
        String actor = SettlementActor.current();
        FnfSetting setting = repository.findByTenantId(tenantId).orElseGet(() -> new FnfSetting(tenantId, actor));
        setting.setLeaveDayRate(request.leaveDayRate());
        setting.setNoticeDayRate(request.noticeDayRate());
        setting.setUpdatedBy(actor);
        FnfSetting saved;
        try {
            saved = repository.saveAndFlush(setting);
        } catch (DataIntegrityViolationException e) {
            // Two first saves at once: the unique index let only one through.
            throw new SettlementConflictException(
                    "The settlement setting was saved by someone else just now. Try again.");
        }
        log.info(
                "Settlement setting saved: tenant {}, leave day rate {}, notice day rate {}, actor {}",
                tenantId,
                saved.getLeaveDayRate(),
                saved.getNoticeDayRate(),
                actor);
        return new FnfSettingValues(saved.getLeaveDayRate(), saved.getNoticeDayRate());
    }
}
