package com.infinevo.payroll.payee;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.detail.EmployeeBank;
import com.infinevo.core.employee.detail.EmployeeBankRepository;
import com.infinevo.core.employee.detail.EmployeeIdentificationResponse;
import com.infinevo.core.employee.detail.EmployeeIdentificationService;
import com.infinevo.payroll.tds.PanCheck;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * The name, number, PAN and bank of each payee (W-125.6 §4). An outside payee's come from its own row. A linked
 * payee's come from the employee's records, never copied: name and number from {@code core.employee}, PAN from
 * {@link EmployeeIdentificationService#find} (as {@code Form24QAnnexure1ServiceImpl.java:193-197}) and bank from
 * {@link EmployeeBankRepository} (as {@code payrun/bankfile/BankFileServiceImpl.java:130-135}).
 */
@Component
public class PayeeView {

    /**
     * One payee's resolved identity.
     *
     * @param pan the PAN in force, upper case; null when missing or malformed
     * @param bank null when no bank details are held
     */
    public record Party(String name, String employeeNumber, String pan, PanStatus panStatus, PayeeBankResponse bank) {}

    private final EmployeeRepository employees;
    private final EmployeeIdentificationService identifications;
    private final EmployeeBankRepository banks;

    public PayeeView(
            EmployeeRepository employees, EmployeeIdentificationService identifications, EmployeeBankRepository banks) {
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.identifications = Objects.requireNonNull(identifications, "identifications must not be null");
        this.banks = Objects.requireNonNull(banks, "banks must not be null");
    }

    /** One payee. */
    public Party resolve(UUID tenantId, Payee payee) {
        return resolve(tenantId, List.of(payee)).get(payee.getId());
    }

    /** Every payee given, by payee id. Two queries for the linked employees and their banks, one PAN read each. */
    public Map<UUID, Party> resolve(UUID tenantId, List<Payee> payees) {
        Set<UUID> employeeIds = payees.stream()
                .filter(p -> p.getPayeeType() == PayeeType.LINKED)
                .map(Payee::getEmployeeId)
                .collect(Collectors.toSet());
        Map<UUID, Employee> people = employeeIds.isEmpty()
                ? Map.of()
                : employees.findByTenantIdAndIdIn(tenantId, employeeIds).stream()
                        .collect(Collectors.toMap(Employee::getId, Function.identity(), (a, b) -> a));
        Map<UUID, EmployeeBank> bankOf = employeeIds.isEmpty()
                ? Map.of()
                : banks.findByTenantIdAndEmployeeIdIn(tenantId, employeeIds).stream()
                        .collect(Collectors.toMap(b -> b.getEmployee().getId(), Function.identity(), (a, b) -> a));
        Map<UUID, String> panOf = new HashMap<>();
        for (UUID id : employeeIds) {
            panOf.put(
                    id,
                    identifications
                            .find(id)
                            .map(EmployeeIdentificationResponse::panNumber)
                            .map(PanCheck::normalised)
                            .orElse(null));
        }
        Map<UUID, Party> out = new HashMap<>();
        for (Payee p : payees) {
            if (p.getPayeeType() == PayeeType.LINKED) {
                Employee e = people.get(p.getEmployeeId());
                String pan = panOf.get(p.getEmployeeId());
                out.put(
                        p.getId(),
                        new Party(
                                e == null ? null : name(e),
                                e == null ? null : e.getEmployeeNumber(),
                                pan,
                                panStatus(pan, p.isPanInoperative()),
                                bank(bankOf.get(p.getEmployeeId()))));
            } else {
                String pan = PanCheck.normalised(p.getPan());
                out.put(
                        p.getId(),
                        new Party(p.getLegalName(), null, pan, panStatus(pan, p.isPanInoperative()), bank(p)));
            }
        }
        return out;
    }

    /** VALID, MISSING or INOPERATIVE (W-125.6 §2 row 6). */
    static PanStatus panStatus(String pan, boolean inoperative) {
        if (PanCheck.normalised(pan) == null) {
            return PanStatus.MISSING;
        }
        return inoperative ? PanStatus.INOPERATIVE : PanStatus.VALID;
    }

    static String name(Employee e) {
        List<String> parts = new ArrayList<>();
        for (String s : new String[] {e.getFirstName(), e.getLastName()}) {
            if (s != null && !s.isBlank()) {
                parts.add(s.trim());
            }
        }
        return String.join(" ", parts);
    }

    private static PayeeBankResponse bank(EmployeeBank b) {
        if (b == null) {
            return null;
        }
        return new PayeeBankResponse(
                PayeeBankResponse.FROM_EMPLOYEE,
                b.getPaymentMode() == null ? null : b.getPaymentMode().name(),
                b.getAccountHolderName(),
                b.getBankName(),
                b.getIfscCode(),
                PayeeBankResponse.mask(b.getBankAccountNumber()),
                b.getBankAccountType() == null ? null : b.getBankAccountType().name(),
                b.getTransferType() == null ? null : b.getTransferType().name());
    }

    private static PayeeBankResponse bank(Payee p) {
        if (p.getPaymentMode() == null
                && p.getBankAccountNumber() == null
                && p.getIfscCode() == null
                && p.getBankName() == null) {
            return null;
        }
        return new PayeeBankResponse(
                PayeeBankResponse.FROM_PAYEE,
                p.getPaymentMode() == null ? null : p.getPaymentMode().name(),
                p.getAccountHolderName(),
                p.getBankName(),
                p.getIfscCode(),
                PayeeBankResponse.mask(p.getBankAccountNumber()),
                p.getBankAccountType() == null ? null : p.getBankAccountType().name(),
                p.getTransferType() == null ? null : p.getTransferType().name());
    }
}
