package com.infinevo.payroll.gratuity;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.payroll.component.Earning;
import com.infinevo.payroll.component.EarningRepository;
import com.infinevo.payroll.salary.EmployeeSalaryService;
import com.infinevo.payroll.salary.SalaryComponentItemResponse;
import com.infinevo.payroll.salary.SalaryVersionResponse;
import com.infinevo.payroll.taxcalc.EarningKinds;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link GratuityService} (W-91).
 */
@Service
@Transactional
public class GratuityServiceImpl implements GratuityService {

    private static final Logger log = LoggerFactory.getLogger(GratuityServiceImpl.class);
    private static final int MAX_ACTOR_LEN = 100;
    private static final Set<String> DA_CODES = Set.of("DA", "DEARNESS ALLOWANCE");

    private final GratuitySettlementRepository settlementRepository;
    private final GratuitySettingRepository settingRepository;
    private final EarningRepository earningRepository;
    private final EmployeeService employeeService;
    private final EmployeeSalaryService employeeSalaryService;

    public GratuityServiceImpl(
            GratuitySettlementRepository settlementRepository,
            GratuitySettingRepository settingRepository,
            EarningRepository earningRepository,
            EmployeeService employeeService,
            EmployeeSalaryService employeeSalaryService) {
        this.earningRepository = Objects.requireNonNull(earningRepository, "earningRepository must not be null");
        this.settlementRepository =
                Objects.requireNonNull(settlementRepository, "settlementRepository must not be null");
        this.settingRepository = Objects.requireNonNull(settingRepository, "settingRepository must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.employeeSalaryService =
                Objects.requireNonNull(employeeSalaryService, "employeeSalaryService must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public GratuityEstimateResponse estimateGratuity(GratuityEstimateRequest request) {
        if (request == null) {
            throw new GratuityValidationException("Request body must not be null", Map.of("request", "required"));
        }
        ComputedGratuity computed = computeForEmployee(request.employeeId(), request.exitDate(), request.reason());
        GratuityCalculator.Result result = computed.result();
        return new GratuityEstimateResponse(
                computed.employee().id(),
                computed.employee().dateOfJoining(),
                request.exitDate(),
                request.reason(),
                result.eligible(),
                result.exemptFrom5YrRule(),
                result.completedYears(),
                result.wageBase(),
                result.lastDrawnBasic(),
                result.lastDrawnDa(),
                result.monthlyGross(),
                result.gratuityWage(),
                result.calculatedAmount(),
                result.statutoryCeiling(),
                result.grossGratuityPayable(),
                result.taxExemptAmount(),
                result.taxableAmount());
    }

    @Override
    public GratuitySettlementResponse createSettlement(GratuitySettlementCreateRequest request) {
        if (request == null) {
            throw new GratuityValidationException("Request body must not be null", Map.of("request", "required"));
        }
        UUID tenantId = TenantContext.require();
        ComputedGratuity computed = computeForEmployee(request.employeeId(), request.exitDate(), request.reason());
        GratuityCalculator.Result result = computed.result();

        if (!result.eligible() || result.grossGratuityPayable().signum() <= 0) {
            throw new GratuityValidationException(
                    "No gratuity is payable for this employee",
                    Map.of("employeeId", "the employee does not qualify for gratuity on " + request.exitDate()));
        }
        if (settlementRepository.existsByTenantIdAndEmployeeIdAndStatusNot(
                tenantId, request.employeeId(), GratuitySettlementStatus.CANCELLED)) {
            throw new GratuityConflictException(
                    "A gratuity record already exists for this employee. Cancel it before making a new one.");
        }

        String actor = currentActor();
        GratuitySettlement entity = new GratuitySettlement();
        entity.setTenantId(tenantId);
        entity.setEmployeeId(request.employeeId());
        entity.setJoiningDate(computed.employee().dateOfJoining());
        entity.setExitDate(request.exitDate());
        entity.setReason(request.reason());
        entity.setCompletedYears(result.completedYears());
        entity.setExemptFrom5YrRule(result.exemptFrom5YrRule());
        entity.setWageBase(result.wageBase());
        entity.setLastDrawnBasic(result.lastDrawnBasic());
        entity.setLastDrawnDa(result.lastDrawnDa());
        entity.setMonthlyGross(result.monthlyGross());
        entity.setGratuityWage(result.gratuityWage());
        entity.setCalculatedAmount(result.calculatedAmount());
        entity.setStatutoryCeiling(result.statutoryCeiling());
        entity.setGrossGratuityPayable(result.grossGratuityPayable());
        entity.setTaxExemptAmount(result.taxExemptAmount());
        entity.setTaxableAmount(result.taxableAmount());
        entity.setStatus(GratuitySettlementStatus.DRAFT);
        entity.setCreatedBy(actor);
        entity.setUpdatedBy(actor);

        GratuitySettlement saved;
        try {
            saved = settlementRepository.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            // Two requests at once: the unique index let only one through.
            throw new GratuityConflictException(
                    "A gratuity record already exists for this employee. Cancel it before making a new one.");
        }
        log.info(
                "Gratuity record created: tenant {}, employee {}, record {}, actor {}",
                tenantId,
                saved.getEmployeeId(),
                saved.getId(),
                actor);
        return toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public GratuitySettlementResponse getSettlement(UUID id) {
        return toResponse(require(id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<GratuitySettlementResponse> listForEmployee(UUID employeeId) {
        UUID tenantId = TenantContext.require();
        if (employeeId == null) {
            throw new GratuityValidationException("Invalid gratuity request", Map.of("employeeId", "must not be null"));
        }
        return settlementRepository.findByTenantIdAndEmployeeIdOrderByCreatedAtDesc(tenantId, employeeId).stream()
                .map(GratuityServiceImpl::toResponse)
                .toList();
    }

    @Override
    public GratuitySettlementResponse cancelSettlement(UUID id) {
        GratuitySettlement entity = require(id);
        if (entity.getStatus() != GratuitySettlementStatus.DRAFT) {
            throw new GratuityConflictException("Only a draft gratuity record can be cancelled; this one is "
                    + entity.getStatus().name().toLowerCase(Locale.ROOT));
        }
        String actor = currentActor();
        entity.setStatus(GratuitySettlementStatus.CANCELLED);
        entity.setUpdatedBy(actor);
        GratuitySettlement saved = settlementRepository.saveAndFlush(entity);
        log.info(
                "Gratuity record cancelled: tenant {}, employee {}, record {}, actor {}",
                saved.getTenantId(),
                saved.getEmployeeId(),
                saved.getId(),
                actor);
        return toResponse(saved);
    }

    @Override
    public GratuitySettlementResponse markPaid(UUID id) {
        return markPaid(id, null);
    }

    @Override
    public GratuitySettlementResponse markPaid(UUID id, BigDecimal paidAmount) {
        GratuitySettlement entity = require(id);
        if (entity.getStatus() == GratuitySettlementStatus.PAID) {
            return toResponse(entity);
        }
        if (entity.getStatus() == GratuitySettlementStatus.CANCELLED) {
            throw new GratuityConflictException("A cancelled gratuity record cannot be marked paid");
        }
        if (paidAmount != null && paidAmount.signum() < 0) {
            throw new GratuityValidationException("Invalid paid amount", Map.of("paidAmount", "must not be negative"));
        }
        entity.setPaidAmount(paidAmount == null ? null : paidAmount.setScale(2, RoundingMode.HALF_UP));
        return toResponse(moveTo(entity, GratuitySettlementStatus.PAID));
    }

    @Override
    public GratuitySettlementResponse cancelForSettlement(UUID id) {
        GratuitySettlement entity = require(id);
        if (entity.getStatus() == GratuitySettlementStatus.CANCELLED) {
            return toResponse(entity);
        }
        if (entity.getStatus() == GratuitySettlementStatus.PAID) {
            throw new GratuityConflictException("A paid gratuity record cannot be cancelled");
        }
        return toResponse(moveTo(entity, GratuitySettlementStatus.CANCELLED));
    }

    private GratuitySettlement moveTo(GratuitySettlement entity, GratuitySettlementStatus status) {
        String actor = currentActor();
        GratuitySettlementStatus before = entity.getStatus();
        entity.setStatus(status);
        entity.setUpdatedBy(actor);
        GratuitySettlement saved = settlementRepository.saveAndFlush(entity);
        log.info(
                "Gratuity record {} -> {} by its full and final settlement: tenant {}, employee {}, record {}, actor {}",
                before,
                status,
                saved.getTenantId(),
                saved.getEmployeeId(),
                saved.getId(),
                actor);
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public GratuitySettingResponse getSetting() {
        return new GratuitySettingResponse(wageBaseOf(TenantContext.require()));
    }

    @Override
    public GratuitySettingResponse saveSetting(GratuitySettingRequest request) {
        UUID tenantId = TenantContext.require();
        if (request == null || request.wageBase() == null) {
            throw new GratuityValidationException(
                    "Invalid gratuity setting", Map.of("wageBase", "must be BASIC_DA or BASIC_DA_MIN_HALF_GROSS"));
        }
        String actor = currentActor();
        GratuitySetting setting =
                settingRepository.findByTenantId(tenantId).orElseGet(() -> new GratuitySetting(tenantId, actor));
        setting.setWageBase(request.wageBase());
        setting.setUpdatedBy(actor);
        GratuitySetting saved;
        try {
            saved = settingRepository.saveAndFlush(setting);
        } catch (DataIntegrityViolationException e) {
            // Two first saves at once: the unique index let only one through.
            throw new GratuityConflictException("The gratuity setting was saved by someone else just now. Try again.");
        }
        log.info("Gratuity setting saved: tenant {}, wage base {}, actor {}", tenantId, saved.getWageBase(), actor);
        return new GratuitySettingResponse(saved.getWageBase());
    }

    private GratuitySettlement require(UUID id) {
        UUID tenantId = TenantContext.require();
        return settlementRepository
                .findByIdAndTenantId(id, tenantId)
                .orElseThrow(() -> new GratuityNotFoundException("Gratuity record not found: " + id));
    }

    private GratuityWageBase wageBaseOf(UUID tenantId) {
        return settingRepository
                .findByTenantId(tenantId)
                .map(GratuitySetting::getWageBase)
                .orElse(GratuitySetting.DEFAULT_WAGE_BASE);
    }

    private ComputedGratuity computeForEmployee(UUID employeeId, LocalDate exitDate, GratuityReason reason) {
        UUID tenantId = TenantContext.require();
        validateInputs(employeeId, exitDate, reason);

        EmployeeResponse employee = employeeService.get(employeeId);
        LocalDate joiningDate = employee.dateOfJoining();
        if (joiningDate == null) {
            throw new GratuityValidationException(
                    "The employee has no joining date",
                    Map.of("employeeId", "set the employee's date of joining before working out gratuity"));
        }
        if (exitDate.isBefore(joiningDate)) {
            throw new GratuityValidationException(
                    "Exit date must not be before joining date",
                    Map.of("exitDate", "must be on or after employee joiningDate (" + joiningDate + ")"));
        }

        SalaryVersionResponse salary = employeeSalaryService.getAsOf(employeeId, exitDate);
        List<SalaryComponentItemResponse> earnings = salary.earnings() == null ? List.of() : salary.earnings();

        Map<UUID, Earning> definitions = new HashMap<>();
        for (Earning earning : earningRepository.findAllByTenantIdAndDeletedFalse(tenantId)) {
            definitions.put(earning.getId(), earning);
        }

        BigDecimal basic = BigDecimal.ZERO;
        BigDecimal da = BigDecimal.ZERO;
        BigDecimal gross = BigDecimal.ZERO;
        for (SalaryComponentItemResponse item : earnings) {
            if (!item.enabled() || item.monthlyAmount() == null) {
                continue;
            }
            Earning definition = definitions.get(item.componentId());
            // A bonus or other pay that is not paid every month is not part of the monthly gross.
            if (definition != null && definition.isVariable()) {
                continue;
            }
            String earningType = definition != null ? definition.getEarningType() : null;
            gross = gross.add(item.monthlyAmount());
            // The same test the tax engine uses: component code or earning type (EarningKinds, D-37).
            if (EarningKinds.isBasic(item.componentCode(), earningType)) {
                basic = basic.add(item.monthlyAmount());
            } else if (isDearnessAllowance(item.componentCode(), earningType)
                    || isDearnessAllowance(null, item.componentName())) {
                da = da.add(item.monthlyAmount());
            }
        }

        GratuityCalculator.Result result =
                GratuityCalculator.calculate(joiningDate, exitDate, reason, wageBaseOf(tenantId), basic, da, gross);
        return new ComputedGratuity(employee, result);
    }

    private static void validateInputs(UUID employeeId, LocalDate exitDate, GratuityReason reason) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (employeeId == null) {
            errors.put("employeeId", "must not be null");
        }
        if (exitDate == null) {
            errors.put("exitDate", "must not be null");
        }
        if (reason == null) {
            errors.put("reason", "must not be null");
        }
        if (!errors.isEmpty()) {
            throw new GratuityValidationException("Invalid gratuity request", errors);
        }
    }

    private static boolean isDearnessAllowance(String code, String name) {
        return matchesDa(code) || matchesDa(name);
    }

    private static boolean matchesDa(String value) {
        return value != null && DA_CODES.contains(value.trim().toUpperCase(Locale.ROOT));
    }

    private static GratuitySettlementResponse toResponse(GratuitySettlement entity) {
        return new GratuitySettlementResponse(
                entity.getId(),
                entity.getEmployeeId(),
                entity.getJoiningDate(),
                entity.getExitDate(),
                entity.getReason(),
                entity.getCompletedYears(),
                entity.isExemptFrom5YrRule(),
                entity.getWageBase(),
                entity.getLastDrawnBasic(),
                entity.getLastDrawnDa(),
                entity.getMonthlyGross(),
                entity.getGratuityWage(),
                entity.getCalculatedAmount(),
                entity.getStatutoryCeiling(),
                entity.getGrossGratuityPayable(),
                entity.getTaxExemptAmount(),
                entity.getTaxableAmount(),
                entity.getStatus(),
                entity.getCreatedAt(),
                entity.getCreatedBy(),
                entity.getUpdatedAt(),
                entity.getUpdatedBy(),
                entity.getPaidAmount());
    }

    private static String currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null || auth.getName().isBlank()) {
            return "system";
        }
        String name = auth.getName();
        return name.length() <= MAX_ACTOR_LEN ? name : name.substring(0, MAX_ACTOR_LEN);
    }

    private record ComputedGratuity(EmployeeResponse employee, GratuityCalculator.Result result) {}
}
