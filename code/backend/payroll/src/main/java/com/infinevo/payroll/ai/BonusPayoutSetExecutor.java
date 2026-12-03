package com.infinevo.payroll.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.infinevo.core.ai.AiActionField;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.action.AiActionDescription;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.payroll.salary.BonusPayoutService;
import com.infinevo.payroll.salary.SalaryConflictException;
import com.infinevo.payroll.salary.SalaryNotFoundException;
import com.infinevo.payroll.salary.SalaryValidationException;
import com.infinevo.shared.entitlement.PlatformModule;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Sets what one payout month of an employee's variable pay pays, as the AI helper proposed (W-124.5). Confirm calls
 * {@link BonusPayoutService#setPayAmount}, what Change on the Variable pay card calls
 * ({@code PUT .../salary/bonus-payouts/{componentId}/{YYYY-MM}}), so the screen's checks run again: a month that is
 * past, or that an approved or paid run holds, ends {@code FAILED} with the reason.
 *
 * <p>Only that month changes: no salary version is made, CTC keeps the plan, later years pay the plan. It takes the
 * bonus payout service only - no pay run service - and touches no pay run (founder 2026-12-03, W-124.5;
 * {@code NoPayRunActionTest} lists it).
 */
@Component
public class BonusPayoutSetExecutor implements AiActionExecutor {

    public static final String ACTION_CODE = "payroll.bonus_payout.set";
    static final String MANAGE = "payroll.salary.manage";

    static final String EMPLOYEE_ID = "employeeId";
    static final String COMPONENT_ID = "componentId";
    static final String PERIOD = "period";
    static final String AMOUNT = "amount";

    static final String AFTER = "Only this month changes. No new salary version is made; CTC keeps the plan and later"
            + " years pay the plan. The pay run for the month pays the new amount.";

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final BonusPayoutService bonuses;
    private final EmployeeService employees;

    public BonusPayoutSetExecutor(BonusPayoutService bonuses, EmployeeService employees) {
        this.bonuses = Objects.requireNonNull(bonuses, "bonuses must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
    }

    @Override
    public String actionCode() {
        return ACTION_CODE;
    }

    @Override
    public String requiredAction() {
        return MANAGE;
    }

    @Override
    public PlatformModule requiredModule() {
        return PlatformModule.PAYROLL;
    }

    /** Payroll work on another person: the caller need not be an employee. */
    @Override
    public boolean requiresEmployeeProfile() {
        return false;
    }

    @Override
    public AiActionDescription describe(AiToolContext ctx, JsonNode payload) {
        UUID employeeId = uuid(payload, EMPLOYEE_ID);
        UUID componentId = uuid(payload, COMPONENT_ID);
        YearMonth period = YearMonth.parse(payload.path(PERIOD).asText());
        BigDecimal amount = amount(payload);
        List<AiActionField> fields = new ArrayList<>();
        fields.add(new AiActionField("Employee", label(employeeId)));
        BonusPayoutService.Line line = null;
        BonusPayoutService.Month month = null;
        try {
            BonusPayoutService.YearView view =
                    bonuses.year(employeeId, BonusPayoutService.financialYearOf(period.atDay(1)));
            line = view.lines().stream()
                    .filter(l -> componentId.equals(l.componentId()))
                    .findFirst()
                    .orElse(null);
            month = line == null
                    ? null
                    : line.months().stream()
                            .filter(m -> m.period().equals(period.toString()))
                            .findFirst()
                            .orElse(null);
        } catch (RuntimeException e) {
            fields.add(new AiActionField("Check", "Could not be read: " + reason(e)));
        }
        String component = line == null ? "Variable pay" : line.componentName();
        String when = SalaryAiToolProvider.monthLabel(period);
        fields.add(new AiActionField("Component", component));
        fields.add(new AiActionField("Month", when));
        if (month != null) {
            fields.add(new AiActionField("Planned", SettlementStartExecutor.money(month.planned())));
            fields.add(new AiActionField("Pays now", SettlementStartExecutor.money(month.toPay())));
            if (!month.editable()) {
                fields.add(new AiActionField("Check", SalaryAiToolProvider.cannotChange(component, month)));
            }
        }
        String will = amount == null
                ? "The planned amount" + (month == null ? "" : ", " + SettlementStartExecutor.money(month.planned()))
                : SettlementStartExecutor.money(amount);
        fields.add(new AiActionField("Will pay", will));
        fields.add(new AiActionField("What happens", AFTER));
        return new AiActionDescription(
                (amount == null
                                ? "Set " + component + " for " + when + " back to the plan"
                                : "Pay " + SettlementStartExecutor.money(amount) + " " + component + " in " + when)
                        + " for " + label(employeeId),
                fields);
    }

    @Override
    public JsonNode execute(AiToolContext ctx, JsonNode payload) {
        UUID employeeId = uuid(payload, EMPLOYEE_ID);
        try {
            bonuses.setPayAmount(
                    employeeId,
                    uuid(payload, COMPONENT_ID),
                    payload.path(PERIOD).asText(),
                    amount(payload));
        } catch (SalaryValidationException | SalaryConflictException | SalaryNotFoundException e) {
            throw new IllegalStateException(reason(e));
        }
        ObjectNode result = NODES.objectNode();
        result.put("employeeId", employeeId.toString());
        result.put(PERIOD, payload.path(PERIOD).asText());
        return result;
    }

    static ObjectNode payload(UUID employeeId, UUID componentId, YearMonth period, BigDecimal amount) {
        ObjectNode p = NODES.objectNode();
        p.put(EMPLOYEE_ID, employeeId.toString());
        p.put(COMPONENT_ID, componentId.toString());
        p.put(PERIOD, period.toString());
        if (amount != null) {
            p.put(AMOUNT, amount.toPlainString());
        }
        return p;
    }

    private static BigDecimal amount(JsonNode p) {
        return p.hasNonNull(AMOUNT) ? new BigDecimal(p.path(AMOUNT).asText()) : null;
    }

    private static UUID uuid(JsonNode p, String name) {
        return UUID.fromString(p.path(name).asText());
    }

    /** "Asha Rao (E-001)", or the number alone when the name is missing. */
    private String label(UUID employeeId) {
        try {
            EmployeeResponse e = employees.get(employeeId);
            String name = Stream.of(e.firstName(), e.middleName(), e.lastName())
                    .filter(p -> p != null && !p.isBlank())
                    .map(String::trim)
                    .collect(Collectors.joining(" "));
            String number = e.employeeNumber();
            return number == null || number.isBlank() ? name : name + " (" + number + ")";
        } catch (RuntimeException e) {
            return "the employee";
        }
    }

    static String reason(RuntimeException e) {
        if (e instanceof SalaryValidationException v && !v.getFieldErrors().isEmpty()) {
            return String.join("; ", v.getFieldErrors().values());
        }
        return e.getMessage();
    }
}
