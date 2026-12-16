package com.infinevo.payroll.payrun;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Compares a pay run line by line against either its previous compute (snapshot or latest cancelled
 * computed run of the same month) or the last PAID regular run before this month (W-114.36).
 */
@Service
public class PayRunComparisonService {

    public enum CompareWith {
        PREVIOUS_COMPUTE,
        LAST_PAID
    }

    static final int MAX_ROWS = 200;

    private final PayRunRepository payRunRepository;
    private final EmployeePayRunRepository employeePayRunRepository;
    private final EmployeePayRunLineRepository lineRepository;
    private final PayRunLineSnapshotRepository snapshotRepository;
    private final EmployeeService employeeService;

    public PayRunComparisonService(
            PayRunRepository payRunRepository,
            EmployeePayRunRepository employeePayRunRepository,
            EmployeePayRunLineRepository lineRepository,
            PayRunLineSnapshotRepository snapshotRepository,
            EmployeeService employeeService) {
        this.payRunRepository = Objects.requireNonNull(payRunRepository, "payRunRepository must not be null");
        this.employeePayRunRepository =
                Objects.requireNonNull(employeePayRunRepository, "employeePayRunRepository must not be null");
        this.lineRepository = Objects.requireNonNull(lineRepository, "lineRepository must not be null");
        this.snapshotRepository = Objects.requireNonNull(snapshotRepository, "snapshotRepository must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
    }

    @Transactional(readOnly = true)
    public PayRunComparisonResponse compare(UUID payRunId, CompareWith with) {
        UUID tenantId = TenantContext.require();
        PayRun run = payRunRepository
                .findByIdAndTenantId(payRunId, tenantId)
                .orElseThrow(() -> new PayRunNotFoundException(payRunId));

        List<EmployeePayRun> nowRows = employeePayRunRepository.findByTenantIdAndPayrunId(tenantId, payRunId);
        List<EmployeePayRunLine> nowLines = lineRepository.findByTenantIdAndPayrunId(tenantId, payRunId);

        if (with == CompareWith.LAST_PAID) {
            PayRun baseline = payRunRepository
                    .findFirstByTenantIdAndRunTypeAndStatusAndPeriodLessThanOrderByPeriodDesc(
                            tenantId,
                            PayRunType.REGULAR,
                            PayRunStatus.PAID,
                            run.getPeriod().toString())
                    .orElseThrow(() -> new PayRunNothingToCompareException("nothing to compare"));
            List<EmployeePayRun> baseRows =
                    employeePayRunRepository.findByTenantIdAndPayrunId(tenantId, baseline.getId());
            List<EmployeePayRunLine> baseLines = lineRepository.findByTenantIdAndPayrunId(tenantId, baseline.getId());
            return buildFromRuns(
                    with,
                    baseline.getPeriod().toString(),
                    baseline.getTotalNetPay(),
                    run.getTotalNetPay(),
                    includedNet(baseRows),
                    toLineEntries(baseRows, baseLines),
                    includedNet(nowRows),
                    toLineEntries(nowRows, nowLines));
        }

        // PREVIOUS_COMPUTE: snapshot of this run first, then latest cancelled computed run of same period
        List<PayRunLineSnapshot> snaps = snapshotRepository.findByTenantIdAndPayrunId(tenantId, payRunId);
        if (!snaps.isEmpty()) {
            // Only the last compute's snapshot: an employee skipped since keeps an older one.
            int lastAttempt = snaps.stream()
                    .mapToInt(PayRunLineSnapshot::getComputeAttempt)
                    .max()
                    .getAsInt();
            snaps = snaps.stream()
                    .filter(s -> s.getComputeAttempt() == lastAttempt)
                    .toList();
            Map<UUID, BigDecimal> baseIncluded = new LinkedHashMap<>();
            for (PayRunLineSnapshot s : snaps) {
                baseIncluded.merge(s.getEmployeeId(), signedAmount(s.getLineKind(), s.getAmount()), BigDecimal::add);
            }
            List<LineEntry> baseEntries = snaps.stream()
                    .map(s -> new LineEntry(
                            s.getEmployeeId(),
                            s.getLineKind().name(),
                            s.getComponentCode(),
                            s.getComponentName(),
                            s.getAmount()))
                    .toList();
            BigDecimal netBefore = snaps.stream()
                    .map(s -> signedAmount(s.getLineKind(), s.getAmount()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            return buildFromRuns(
                    with,
                    run.getPeriod().toString(),
                    netBefore,
                    run.getTotalNetPay(),
                    baseIncluded,
                    baseEntries,
                    includedNet(nowRows),
                    toLineEntries(nowRows, nowLines));
        }

        Optional<PayRun> cancelled = payRunRepository
                .findFirstByTenantIdAndPeriodAndRunTypeAndStatusAndComputedAtIsNotNullOrderByCreatedAtDesc(
                        tenantId, run.getPeriod().toString(), PayRunType.REGULAR, PayRunStatus.CANCELLED)
                .filter(c -> !c.getId().equals(payRunId));
        if (cancelled.isEmpty()) {
            throw new PayRunNothingToCompareException("nothing to compare");
        }
        PayRun baseRun = cancelled.get();
        List<EmployeePayRun> baseRows = employeePayRunRepository.findByTenantIdAndPayrunId(tenantId, baseRun.getId());
        List<EmployeePayRunLine> baseLines = lineRepository.findByTenantIdAndPayrunId(tenantId, baseRun.getId());
        return buildFromRuns(
                with,
                baseRun.getPeriod().toString(),
                baseRun.getTotalNetPay(),
                run.getTotalNetPay(),
                includedNet(baseRows),
                toLineEntries(baseRows, baseLines),
                includedNet(nowRows),
                toLineEntries(nowRows, nowLines));
    }

    private PayRunComparisonResponse buildFromRuns(
            CompareWith with,
            String baselinePeriod,
            BigDecimal netBefore,
            BigDecimal netNow,
            Map<UUID, BigDecimal> baseIncluded,
            List<LineEntry> baseLines,
            Map<UUID, BigDecimal> nowIncluded,
            List<LineEntry> nowLines) {

        Set<UUID> empIds = new HashSet<>();
        empIds.addAll(baseIncluded.keySet());
        empIds.addAll(nowIncluded.keySet());
        baseLines.forEach(l -> empIds.add(l.employeeId()));
        nowLines.forEach(l -> empIds.add(l.employeeId()));
        Map<UUID, EmployeeResponse> emps =
                empIds.isEmpty() ? Map.of() : employeeService.findByIdInIncludingDeleted(empIds);

        List<PayRunComparisonResponse.EmployeeRef> added = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> e : nowIncluded.entrySet()) {
            if (!baseIncluded.containsKey(e.getKey())) {
                added.add(empRef(emps.get(e.getKey()), e.getValue()));
            }
        }
        List<PayRunComparisonResponse.EmployeeRef> removed = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> e : baseIncluded.entrySet()) {
            if (!nowIncluded.containsKey(e.getKey())) {
                removed.add(empRef(emps.get(e.getKey()), e.getValue()));
            }
        }

        Map<LineKey, BigDecimal> beforeMap = sumLines(baseLines);
        Map<LineKey, BigDecimal> nowMap = sumLines(nowLines);
        Set<LineKey> allKeys = new HashSet<>();
        allKeys.addAll(beforeMap.keySet());
        allKeys.addAll(nowMap.keySet());

        List<RawDiff> diffs = new ArrayList<>();
        for (LineKey key : allKeys) {
            BigDecimal b = beforeMap.getOrDefault(key, BigDecimal.ZERO);
            BigDecimal n = nowMap.getOrDefault(key, BigDecimal.ZERO);
            if (b.compareTo(n) != 0) {
                diffs.add(new RawDiff(key.employeeId(), key.lineKind(), key.lineName(), b, n));
            }
        }

        // Group identical moves shared by multiple employees (e.g. "17 people: manual deduction, 0 to 120")
        record GroupKey(String lineKind, String lineName, BigDecimal before, BigDecimal now) {}
        Map<GroupKey, List<RawDiff>> grouped = new LinkedHashMap<>();
        for (RawDiff d : diffs) {
            grouped.computeIfAbsent(
                            new GroupKey(d.lineKind(), d.lineName(), d.before(), d.now()), k -> new ArrayList<>())
                    .add(d);
        }

        List<PayRunComparisonResponse.Row> rows = new ArrayList<>();
        for (Map.Entry<GroupKey, List<RawDiff>> e : grouped.entrySet()) {
            GroupKey gk = e.getKey();
            List<RawDiff> members = e.getValue();
            if (members.size() > 1) {
                rows.add(new PayRunComparisonResponse.Row(
                        null,
                        members.size() + " people",
                        gk.lineKind(),
                        gk.lineName(),
                        gk.before(),
                        gk.now(),
                        members.size()));
            } else {
                RawDiff d = members.get(0);
                EmployeeResponse emp = emps.get(d.employeeId());
                rows.add(new PayRunComparisonResponse.Row(
                        empNumber(emp), empName(emp), d.lineKind(), d.lineName(), d.before(), d.now(), 1));
            }
        }

        rows.sort(Comparator.comparing((PayRunComparisonResponse.Row r) ->
                        r.now().subtract(r.before()).abs().multiply(BigDecimal.valueOf(r.groupCount())))
                .reversed());

        int totalCount = rows.size();
        List<PayRunComparisonResponse.Row> capped =
                rows.size() > MAX_ROWS ? List.copyOf(rows.subList(0, MAX_ROWS)) : List.copyOf(rows);

        return new PayRunComparisonResponse(
                with.name(),
                baselinePeriod,
                netBefore != null ? netBefore : BigDecimal.ZERO,
                netNow != null ? netNow : BigDecimal.ZERO,
                totalCount,
                capped,
                List.copyOf(added),
                List.copyOf(removed));
    }

    private static List<LineEntry> toLineEntries(List<EmployeePayRun> rows, List<EmployeePayRunLine> lines) {
        // A skipped row may still hold lines from an earlier compute; they are not paid.
        Map<UUID, UUID> empByRowId = new HashMap<>();
        for (EmployeePayRun r : rows) {
            if (r.getInclusionStatus() != InclusionStatus.INCLUDED) {
                continue;
            }
            empByRowId.put(r.getId(), r.getEmployeeId());
        }
        List<LineEntry> out = new ArrayList<>();
        for (EmployeePayRunLine l : lines) {
            UUID empId = empByRowId.get(l.getEmployeePayrunId());
            if (empId != null) {
                out.add(new LineEntry(
                        empId, l.getLineKind().name(), l.getComponentCode(), l.getComponentName(), l.getAmount()));
            }
        }
        return out;
    }

    private static Map<UUID, BigDecimal> includedNet(List<EmployeePayRun> rows) {
        Map<UUID, BigDecimal> out = new LinkedHashMap<>();
        for (EmployeePayRun r : rows) {
            if (r.getInclusionStatus() == InclusionStatus.INCLUDED && r.getEmployeeId() != null) {
                out.put(r.getEmployeeId(), r.getNetPay());
            }
        }
        return out;
    }

    private static Map<LineKey, BigDecimal> sumLines(List<LineEntry> entries) {
        Map<LineKey, BigDecimal> map = new LinkedHashMap<>();
        for (LineEntry e : entries) {
            LineKey key = new LineKey(e.employeeId(), e.lineKind(), e.componentCode(), e.componentName());
            map.merge(key, e.amount() != null ? e.amount() : BigDecimal.ZERO, BigDecimal::add);
        }
        return map;
    }

    private static BigDecimal signedAmount(LineKind kind, BigDecimal amount) {
        if (amount == null || kind == LineKind.BENEFIT) {
            return BigDecimal.ZERO;
        }
        return kind == LineKind.DEDUCTION ? amount.negate() : amount;
    }

    private static PayRunComparisonResponse.EmployeeRef empRef(EmployeeResponse emp, BigDecimal net) {
        return new PayRunComparisonResponse.EmployeeRef(
                empNumber(emp), empName(emp), net != null ? net : BigDecimal.ZERO);
    }

    private static String empNumber(EmployeeResponse emp) {
        return emp != null && emp.employeeNumber() != null ? emp.employeeNumber() : "";
    }

    private static String empName(EmployeeResponse emp) {
        if (emp == null) {
            return "";
        }
        String first = emp.firstName() != null ? emp.firstName().trim() : "";
        String last = emp.lastName() != null ? emp.lastName().trim() : "";
        return (first + " " + last).trim();
    }

    private record LineEntry(
            UUID employeeId, String lineKind, String componentCode, String componentName, BigDecimal amount) {}

    private record LineKey(UUID employeeId, String lineKind, String componentCode, String lineName) {}

    private record RawDiff(UUID employeeId, String lineKind, String lineName, BigDecimal before, BigDecimal now) {}
}
