package com.infinevo.payroll.payrun;

import com.infinevo.core.payinput.PayInputKind;
import com.infinevo.core.payinput.PayInputResponse;
import com.infinevo.shared.money.Money;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * The lines of a full and final settlement (W-90.3): the pay inputs tagged with a
 * {@code FINAL_SETTLEMENT} run, one line per label. Nothing on any other run.
 *
 * <p>The label is the input's {@code note}, and it is the line's name on the payslip - "Leave
 * encashment", "Gratuity (tax-free part)", "Notice recovery". Inputs of one kind with the same label
 * are one line; a reversal nets against the input it reverses, whatever its own note says.
 *
 * <table>
 *   <tr><th>Input</th><th>Line</th></tr>
 *   <tr><td>labelled</td><td>the kind's side and tax flag ({@link PayInputLineContributor#mappingOf}),
 *       code {@code <KIND>:<LABEL_AS_CODE>}, name the label</td></tr>
 *   <tr><td>no label</td><td>code {@code <KIND>:SETTLEMENT}, the kind's usual name</td></tr>
 *   <tr><td>TAX_DEDUCTION</td><td>always the one TDS line - source {@code TAX}, code {@code TDS} - its label ignored</td></tr>
 * </table>
 *
 * <p>The code carries the kind so that two labels never collide on the line table's unique index
 * ({@code uk_employee_payrun_line_tenant_row_source_code}), nor with the month-level line of the same
 * kind that {@link PayInputLineContributor} writes when the run carries the held salary.
 *
 * <p>{@code @Order(450)}: after the statutory lines (400), so professional tax on a held salary is
 * worked out on the month's salary alone, exactly as the regular run would have - the settlement's
 * earnings are not in its gross. Before {@code TAX} (500), which writes nothing on a settlement run.
 */
@Component
@Order(450)
public class SettlementInputLineContributor implements PayLineContributor {

    static final String UNLABELLED = "SETTLEMENT";

    /** {@code component_code} is VARCHAR(64): the longest kind (16), a colon, the label, {@code _REVERSAL} (9). */
    static final int MAX_LABEL_CODE_LENGTH = 38;

    /** {@code component_name} is VARCHAR(120), less {@code " reversal"}. */
    static final int MAX_NAME_LENGTH = 111;

    private record Key(PayInputKind kind, String labelCode) {}

    private static final class Group {
        private final String name;
        private Money net = Money.ZERO;

        private Group(String name) {
            this.name = name;
        }
    }

    @Override
    public List<PayLine> contribute(PayRunEmployeeContext ctx) {
        Objects.requireNonNull(ctx, "ctx must not be null");
        if (ctx.runType() != PayRunType.FINAL_SETTLEMENT) {
            return List.of();
        }
        List<PayInputResponse> tagged = ctx.payInputs().stream()
                .filter(row -> row.runRef() != null && row.amount() != null)
                .sorted(Comparator.comparing(
                                PayInputResponse::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(row -> String.valueOf(row.id())))
                .toList();
        Map<UUID, PayInputResponse> byId = new HashMap<>();
        for (PayInputResponse row : tagged) {
            byId.put(row.id(), row);
        }

        Map<Key, Group> groups = new LinkedHashMap<>();
        for (PayInputResponse row : tagged) {
            PayInputLineContributor.Mapping mapping = PayInputLineContributor.mappingOf(row.kind());
            if (mapping == null) {
                continue;
            }
            // A reversal's own note is the reason it was reversed; it belongs with the row it reverses.
            PayInputResponse original = row.reversesId() == null ? row : byId.get(row.reversesId());
            String label = original == null || row.kind() == PayInputKind.TAX_DEDUCTION ? null : clean(original.note());
            Key key = new Key(row.kind(), label == null ? UNLABELLED : labelCode(label));
            Group group = groups.computeIfAbsent(key, k -> new Group(label == null ? mapping.name() : name(label)));
            Money amount = Money.of(row.amount());
            group.net = row.reversesId() == null ? group.net.add(amount) : group.net.subtract(amount);
        }

        List<PayLine> lines = new ArrayList<>(groups.size());
        for (Map.Entry<Key, Group> entry : groups.entrySet()) {
            PayInputKind kind = entry.getKey().kind();
            PayInputLineContributor.Mapping mapping = PayInputLineContributor.mappingOf(kind);
            boolean tds = kind == PayInputKind.TAX_DEDUCTION;
            String code =
                    tds ? mapping.code() : kind.name() + ":" + entry.getKey().labelCode();
            PayLine line = PayInputLineContributor.lineOf(
                    mapping, entry.getValue().net, code, entry.getValue().name, tds ? kind.name() : code);
            if (line != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static String clean(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    private static String name(String label) {
        return label.length() > MAX_NAME_LENGTH
                ? label.substring(0, MAX_NAME_LENGTH).stripTrailing()
                : label;
    }

    /** "Gratuity (tax-free part)" becomes {@code GRATUITY_TAX_FREE_PART}: upper case, every other run of characters one underscore. */
    static String labelCode(String label) {
        String code =
                label.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (code.length() > MAX_LABEL_CODE_LENGTH) {
            code = code.substring(0, MAX_LABEL_CODE_LENGTH).replaceAll("_+$", "");
        }
        return code.isEmpty() ? UNLABELLED : code;
    }
}
