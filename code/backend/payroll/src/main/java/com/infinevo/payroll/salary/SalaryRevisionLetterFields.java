package com.infinevo.payroll.salary;

import com.infinevo.core.letter.LetterErrors;
import com.infinevo.core.letter.LetterField;
import com.infinevo.core.letter.LetterFieldProvider;
import com.infinevo.core.letter.LetterTable;
import com.infinevo.core.letter.LetterType;
import com.infinevo.core.letter.LetterValues;
import com.infinevo.payroll.statutory.lines.SalaryStatutoryItemResponse;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Month;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The fields of the salary revision letter (W-124.4): one salary version and the one before it. The subject is the
 * version id. Reading it needs {@code payroll.salary.read}, as the Salary tab does.
 *
 * <p>The salary table lists every line in CTC with its monthly and yearly amount and a CTC total that is the
 * version's own figure; lines outside CTC follow the total. A variable line paid in set months shows its yearly
 * amount and no monthly one; its months are in the variable pay table.
 */
@Component
public class SalaryRevisionLetterFields implements LetterFieldProvider {

    static final String SALARY_READ = "payroll.salary.read";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);
    private static final String DASH = "—";

    private final EmployeeSalaryService salaries;
    private final CtcStructureRepository structures;
    private final PermissionService permissions;

    public SalaryRevisionLetterFields(
            EmployeeSalaryService salaries, CtcStructureRepository structures, PermissionService permissions) {
        this.salaries = Objects.requireNonNull(salaries, "salaries must not be null");
        this.structures = Objects.requireNonNull(structures, "structures must not be null");
        this.permissions = Objects.requireNonNull(permissions, "permissions must not be null");
    }

    @Override
    public LetterType type() {
        return LetterType.SALARY_REVISION;
    }

    @Override
    public List<LetterField> fields() {
        return List.of(
                LetterField.text("effective_date", "Effective date", "1 April 2026"),
                LetterField.text("old_ctc", "Previous CTC (yearly)", "₹ 5,80,000"),
                LetterField.text("new_ctc", "New CTC (yearly)", "₹ 6,50,000"),
                LetterField.text("new_monthly_ctc", "New CTC (monthly)", "₹ 54,167"),
                LetterField.text("ctc_change", "Change in CTC", "₹ 70,000"),
                LetterField.text("ctc_change_percent", "Change in CTC (%)", "12.07%"),
                LetterField.text(
                        "variable_pay_note", "Variable pay note", "Bonus: up to ₹ 80,000, based on performance."),
                LetterField.table("salary_table", "Salary table", "Each component, monthly and yearly, with the CTC"),
                LetterField.table("variable_pay_table", "Variable pay table", "Each variable component by month"));
    }

    @Override
    public LetterValues sample() {
        Map<String, String> text = new HashMap<>();
        for (LetterField field : fields()) {
            if (!field.table()) {
                text.put(field.name(), field.sample());
            }
        }
        LetterTable salary = new LetterTable(
                List.of("Component", "Monthly", "Yearly"),
                List.of(
                        LetterTable.Row.of("Basic", "₹ 25,000", "₹ 3,00,000"),
                        LetterTable.Row.of("House rent allowance", "₹ 12,500", "₹ 1,50,000"),
                        LetterTable.Row.of("Special allowance", "₹ 10,417", "₹ 1,25,000"),
                        LetterTable.Row.of("Bonus (paid in January and July)", DASH, "₹ 50,000"),
                        LetterTable.Row.of("EPF (employer)", "₹ 2,083", "₹ 25,000"),
                        LetterTable.Row.total("Total CTC", "₹ 54,167", "₹ 6,50,000")));
        LetterTable variable = new LetterTable(
                List.of("Component", "Month", "Amount"),
                List.of(
                        LetterTable.Row.of("Bonus", "January", "₹ 25,000"),
                        LetterTable.Row.of("Bonus", "July", "₹ 25,000")));
        return new LetterValues(
                null, "Salary revision", text, Map.of("salary_table", salary, "variable_pay_table", variable));
    }

    @Override
    public LetterValues values(UUID versionId) {
        permissions.require(SALARY_READ);
        CtcStructure structure = structures
                .findByIdAndTenantId(versionId, TenantContext.require())
                .orElseThrow(() -> new LetterErrors.NotFound("No salary version " + versionId));
        UUID employeeId = structure.getEmployeeId();
        List<SalaryVersionResponse> versions = salaries.listVersions(employeeId);
        SalaryVersionResponse version = versions.stream()
                .filter(v -> v.id().equals(versionId))
                .findFirst()
                .orElseThrow(() -> new LetterErrors.NotFound("No salary version " + versionId));
        if (version.cancelled()) {
            throw new LetterErrors.Conflict("This salary version is cancelled");
        }
        SalaryVersionResponse previous = versions.stream()
                .filter(v -> !v.cancelled() && v.effectiveFrom().isBefore(version.effectiveFrom()))
                .findFirst()
                .orElse(null);

        Map<String, String> text = new HashMap<>();
        text.put("effective_date", DATE.format(version.effectiveFrom()));
        text.put("new_ctc", money(version.annualCtc()));
        text.put("new_monthly_ctc", money(version.monthlyCtc()));
        if (previous == null) {
            text.put("old_ctc", DASH);
            text.put("ctc_change", DASH);
            text.put("ctc_change_percent", DASH);
        } else {
            BigDecimal change = version.annualCtc().subtract(previous.annualCtc());
            text.put("old_ctc", money(previous.annualCtc()));
            text.put("ctc_change", money(change));
            text.put("ctc_change_percent", percent(change, previous.annualCtc()));
        }
        text.put("variable_pay_note", variableNote(version));

        return new LetterValues(
                employeeId,
                "Salary revision " + version.effectiveFrom(),
                text,
                Map.of("salary_table", salaryTable(version), "variable_pay_table", variableTable(version)));
    }

    // ── tables

    static LetterTable salaryTable(SalaryVersionResponse v) {
        List<LetterTable.Row> inCtc = new ArrayList<>();
        List<LetterTable.Row> outside = new ArrayList<>();
        for (SalaryComponentItemResponse item : components(v)) {
            boolean variable = !item.payouts().isEmpty();
            String name = variable
                    ? item.componentName() + " (paid in " + months(item.payouts()) + ")"
                    : item.componentName();
            String monthly = variable ? DASH : money(item.monthlyAmount());
            if (item.includedInCtc()) {
                inCtc.add(LetterTable.Row.of(name, monthly, money(item.annualAmount())));
            } else {
                outside.add(LetterTable.Row.of(name + " - outside CTC", monthly, money(item.annualAmount())));
            }
        }
        for (SalaryStatutoryItemResponse s :
                v.statutory() == null ? List.<SalaryStatutoryItemResponse>of() : v.statutory()) {
            if (s.includedInCtc()
                    && s.annualAmount() != null
                    && s.annualAmount().signum() != 0) {
                String share = s.share() == null ? "" : " (" + s.share().name().toLowerCase(Locale.ROOT) + ")";
                inCtc.add(LetterTable.Row.of(
                        s.componentCode() + share, money(s.monthlyAmount()), money(s.annualAmount())));
            }
        }
        List<LetterTable.Row> rows = new ArrayList<>(inCtc);
        rows.add(LetterTable.Row.total("Total CTC", money(v.monthlyCtc()), money(v.annualCtc())));
        rows.addAll(outside);
        return new LetterTable(List.of("Component", "Monthly", "Yearly"), rows);
    }

    static LetterTable variableTable(SalaryVersionResponse v) {
        List<LetterTable.Row> rows = new ArrayList<>();
        for (SalaryComponentItemResponse item : components(v)) {
            for (PayoutMonth payout : item.payouts()) {
                rows.add(LetterTable.Row.of(item.componentName(), monthName(payout.month()), money(payout.amount())));
            }
        }
        if (rows.isEmpty()) {
            rows.add(LetterTable.Row.of("No variable pay", DASH, DASH));
        }
        return new LetterTable(List.of("Component", "Month", "Amount"), rows);
    }

    static String variableNote(SalaryVersionResponse v) {
        List<String> notes = new ArrayList<>();
        for (SalaryComponentItemResponse item : components(v)) {
            if (item.upToAmount() != null) {
                notes.add(item.componentName() + ": up to " + money(item.upToAmount()) + ", based on performance.");
            }
        }
        return String.join(" ", notes);
    }

    private static List<SalaryComponentItemResponse> components(SalaryVersionResponse v) {
        return Stream.of(v.earnings(), v.benefits(), v.reimbursements())
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .filter(SalaryComponentItemResponse::enabled)
                .toList();
    }

    private static String months(List<PayoutMonth> payouts) {
        List<String> names = payouts.stream().map(p -> monthName(p.month())).toList();
        if (names.size() == 1) {
            return names.get(0);
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    private static String monthName(int month) {
        return Month.of(month).getDisplayName(TextStyle.FULL, Locale.ENGLISH);
    }

    /** ₹ with Indian grouping: whole rupees when the amount is whole, else paise. */
    static String money(BigDecimal amount) {
        if (amount == null) {
            return DASH;
        }
        BigDecimal value = amount.stripTrailingZeros().scale() <= 0
                ? amount.setScale(0, RoundingMode.HALF_UP)
                : amount.setScale(2, RoundingMode.HALF_UP);
        boolean negative = value.signum() < 0;
        String plain = value.abs().toPlainString();
        String whole = plain.contains(".") ? plain.substring(0, plain.indexOf('.')) : plain;
        String fraction = plain.contains(".") ? plain.substring(plain.indexOf('.')) : "";
        StringBuilder grouped = new StringBuilder();
        int n = whole.length();
        for (int i = 0; i < n; i++) {
            grouped.append(whole.charAt(i));
            int left = n - 1 - i;
            if (left > 0 && (left == 3 || (left > 3 && (left - 3) % 2 == 0))) {
                grouped.append(',');
            }
        }
        return (negative ? "- " : "") + "₹ " + grouped + fraction;
    }

    static String percent(BigDecimal change, BigDecimal base) {
        if (base == null || base.signum() == 0) {
            return DASH;
        }
        BigDecimal pct = change.multiply(BigDecimal.valueOf(100)).divide(base, 2, RoundingMode.HALF_UP);
        return pct.stripTrailingZeros().toPlainString() + "%";
    }
}
