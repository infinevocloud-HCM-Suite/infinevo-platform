package com.infinevo.payroll.challan;

import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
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
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production {@link PayeeAllocationService} (W-125.10). The allocation rules are salary's
 * ({@link TdsChallanServiceImpl#allocate}, {@code W-89-1-tds-challans.md} §0 "Allocation"), with a ledger row in place
 * of an employee on a pay run.
 */
@Service
@Transactional
public class PayeeAllocationServiceImpl implements PayeeAllocationService {

    private final TdsChallanRepository challanRepository;
    private final TdsChallanPayeeAllocationRepository allocationRepository;
    private final TdsReturnRepository returnRepository;
    private final PayeeTdsLedgerQuery ledger;
    private final TdsChallanService challanService;

    public PayeeAllocationServiceImpl(
            TdsChallanRepository challanRepository,
            TdsChallanPayeeAllocationRepository allocationRepository,
            TdsReturnRepository returnRepository,
            PayeeTdsLedgerQuery ledger,
            TdsChallanService challanService) {
        this.challanRepository = Objects.requireNonNull(challanRepository, "challanRepository must not be null");
        this.allocationRepository =
                Objects.requireNonNull(allocationRepository, "allocationRepository must not be null");
        this.returnRepository = Objects.requireNonNull(returnRepository, "returnRepository must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.challanService = Objects.requireNonNull(challanService, "challanService must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<PayeeAllocationCandidate> candidates(UUID challanId) {
        UUID tenantId = TenantContext.require();
        TdsChallan challan = challanRepository
                .findByTenantIdAndId(tenantId, challanId)
                .orElseThrow(() -> new TdsChallanNotFoundException("TDS challan not found: " + challanId));
        requireForm140(challan);
        List<PayeeTdsLedgerRow> rows = deductions(challan);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<TdsChallanPayeeAllocation>> byDeduction =
                allocationRepository
                        .findByTenantIdAndDeductionIdIn(
                                tenantId,
                                rows.stream().map(PayeeTdsLedgerRow::id).toList())
                        .stream()
                        .collect(Collectors.groupingBy(TdsChallanPayeeAllocation::getDeductionId));
        List<PayeeAllocationCandidate> out = new ArrayList<>();
        for (PayeeTdsLedgerRow r : rows) {
            BigDecimal here = BigDecimal.ZERO;
            BigDecimal elsewhere = BigDecimal.ZERO;
            for (TdsChallanPayeeAllocation a : byDeduction.getOrDefault(r.id(), List.of())) {
                if (a.getChallanId().equals(challanId)) {
                    here = here.add(a.total());
                } else {
                    elsewhere = elsewhere.add(a.total());
                }
            }
            out.add(new PayeeAllocationCandidate(
                    r.id(),
                    r.taxedBillId(),
                    r.invoiceNumber(),
                    r.payeeId(),
                    r.payeeName(),
                    r.kindCode(),
                    r.kindName(),
                    r.deductionDate(),
                    r.amount(),
                    r.tdsAmount(),
                    elsewhere,
                    here,
                    r.tdsAmount().subtract(elsewhere).subtract(here).max(BigDecimal.ZERO)));
        }
        out.sort(Comparator.comparing(PayeeAllocationCandidate::deductionDate)
                .thenComparing(PayeeAllocationCandidate::payeeName, Comparator.nullsLast(String::compareTo)));
        return out;
    }

    @Override
    public TdsChallanResponse allocate(UUID challanId, PayeeAllocationRequest request) {
        UUID tenantId = TenantContext.require();
        List<PayeeAllocationRequest.DeductionAllocationItem> items =
                request == null || request.deductionAllocations() == null ? List.of() : request.deductionAllocations();
        if (items.isEmpty()) {
            throw new TdsChallanValidationException("Give at least one deduction's amounts");
        }
        // As salary: every Form 140 challan of the quarter locked in id order first, so two saves in one quarter
        // (same deduction, different challans) wait for each other, and marking the quarter filed waits for both.
        TdsChallanRepository.QuarterKey key = challanRepository
                .findQuarterKey(tenantId, challanId)
                .orElseThrow(() -> new TdsChallanNotFoundException("TDS challan not found: " + challanId));
        if (key.getForm() != TdsForm.F140) {
            throw new TdsChallanValidationException(
                    "This is a Form 138 challan: allocate it to employees' TDS on pay runs, not to payee deductions");
        }
        TdsChallan challan =
                challanRepository.lockQuarter(tenantId, TdsForm.F140, key.getFinancialYear(), key.getQuarter()).stream()
                        .filter(c -> c.getId().equals(challanId))
                        .findFirst()
                        .orElseThrow(() -> new TdsChallanValidationException(
                                "This challan was changed by someone else just now; open it again and retry"));
        requireForm140(challan);
        if (returnRepository.existsByTenantIdAndFormAndFinancialYearAndQuarter(
                tenantId, TdsForm.F140, challan.getFinancialYear(), challan.getQuarter())) {
            throw new TdsChallanValidationException("The Form 140 " + challan.getFinancialYear() + " "
                    + challan.getQuarter()
                    + " return is marked filed, so this challan cannot be reallocated; reopen the quarter first");
        }

        Map<UUID, PayeeTdsLedgerRow> deductions =
                deductions(challan).stream().collect(Collectors.toMap(PayeeTdsLedgerRow::id, Function.identity()));
        Set<UUID> seen = new HashSet<>();
        for (PayeeAllocationRequest.DeductionAllocationItem item : items) {
            if (item == null || item.deductionId() == null) {
                throw new TdsChallanValidationException("Every allocation needs a deduction");
            }
            if (!seen.add(item.deductionId())) {
                throw new TdsChallanValidationException("A deduction is listed twice");
            }
        }
        List<TdsChallanPayeeAllocation> existing =
                new ArrayList<>(allocationRepository.findByTenantIdAndDeductionIdIn(tenantId, seen));
        String actor = TdsChallanServiceImpl.currentActor();
        for (PayeeAllocationRequest.DeductionAllocationItem item : items) {
            BigDecimal tax = TdsChallanServiceImpl.amount(item.taxAmount(), "Tax");
            BigDecimal surcharge = TdsChallanServiceImpl.amount(item.surchargeAmount(), "Surcharge");
            BigDecimal cess = TdsChallanServiceImpl.amount(item.cessAmount(), "Cess");
            BigDecimal wanted = tax.add(surcharge).add(cess);
            Optional<TdsChallanPayeeAllocation> mine = existing.stream()
                    .filter(a -> a.getChallanId().equals(challanId)
                            && a.getDeductionId().equals(item.deductionId()))
                    .findFirst();
            PayeeTdsLedgerRow row = deductions.get(item.deductionId());
            if (row == null) {
                // A deduction since cancelled may still be removed from the challan; nothing else outside the quarter.
                if (wanted.signum() == 0 && mine.isPresent()) {
                    allocationRepository.delete(mine.get());
                    existing.remove(mine.get());
                    continue;
                }
                throw new TdsChallanValidationException("Deduction " + item.deductionId()
                        + " is not a payee TDS deduction of " + challan.getFinancialYear() + " "
                        + challan.getQuarter());
            }
            BigDecimal elsewhere = existing.stream()
                    .filter(a -> a.getDeductionId().equals(item.deductionId()))
                    .filter(a -> !a.getChallanId().equals(challanId))
                    .map(TdsChallanPayeeAllocation::total)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal deducted = row.tdsAmount();
            if (elsewhere.add(wanted).compareTo(deducted) > 0) {
                throw new TdsChallanValidationException(label(row) + ": " + wanted.toPlainString()
                        + " is more than the "
                        + deducted.subtract(elsewhere).max(BigDecimal.ZERO).toPlainString()
                        + " of TDS on this deduction not covered by other challans");
            }
            if (wanted.signum() == 0) {
                mine.ifPresent(a -> {
                    allocationRepository.delete(a);
                    existing.remove(a);
                });
                continue;
            }
            TdsChallanPayeeAllocation a = mine.orElseGet(() -> {
                TdsChallanPayeeAllocation created =
                        new TdsChallanPayeeAllocation(tenantId, challanId, item.deductionId(), actor);
                existing.add(created);
                return created;
            });
            a.setAmounts(tax, surcharge, cess, actor);
            allocationRepository.save(a);
        }
        allocationRepository.flush();

        BigDecimal allocated = allocationRepository.findByTenantIdAndChallanId(tenantId, challanId).stream()
                .map(TdsChallanPayeeAllocation::total)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (allocated.compareTo(challan.allocatable()) > 0) {
            throw new TdsChallanValidationException("These amounts would allocate " + allocated.toPlainString()
                    + ", more than the challan's " + challan.allocatable().toPlainString()
                    + " of tax, surcharge and cess");
        }
        return challanService
                .findById(challanId)
                .orElseThrow(() -> new TdsChallanNotFoundException("TDS challan not found: " + challanId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PayeeDeductionChallan> allocations(UUID challanId) {
        UUID tenantId = TenantContext.require();
        TdsChallan challan = challanRepository
                .findByTenantIdAndId(tenantId, challanId)
                .orElseThrow(() -> new TdsChallanNotFoundException("TDS challan not found: " + challanId));
        return allocationRepository.findByTenantIdAndChallanId(tenantId, challanId).stream()
                .map(a -> share(a, challan))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<PayeeDeductionChallan>> challansByDeduction(Collection<UUID> deductionIds) {
        UUID tenantId = TenantContext.require();
        if (deductionIds == null || deductionIds.isEmpty()) {
            return Map.of();
        }
        List<TdsChallanPayeeAllocation> rows =
                allocationRepository.findByTenantIdAndDeductionIdIn(tenantId, Set.copyOf(deductionIds));
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<UUID, TdsChallan> challans = new HashMap<>();
        for (UUID id :
                rows.stream().map(TdsChallanPayeeAllocation::getChallanId).collect(Collectors.toSet())) {
            challanRepository.findByTenantIdAndId(tenantId, id).ifPresent(c -> challans.put(id, c));
        }
        Map<UUID, List<PayeeDeductionChallan>> out = new LinkedHashMap<>();
        rows.stream()
                .filter(a -> challans.containsKey(a.getChallanId()))
                .map(a -> share(a, challans.get(a.getChallanId())))
                .sorted(Comparator.comparing(PayeeDeductionChallan::tenderDate)
                        .thenComparing(PayeeDeductionChallan::challanSerialNo))
                .forEach(s -> out.computeIfAbsent(s.deductionId(), k -> new ArrayList<>())
                        .add(s));
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TdsReturnResponse> filedReturn(String financialYear, String quarter) {
        UUID tenantId = TenantContext.require();
        TdsQuarter q;
        try {
            q = TdsQuarter.parse(financialYear, quarter);
        } catch (IllegalArgumentException e) {
            throw new TdsChallanValidationException(e.getMessage());
        }
        return returnRepository
                .findByTenantIdAndFormAndFinancialYearAndQuarter(
                        tenantId, TdsForm.F140, q.financialYear().label(), q.quarter())
                .map(TdsReturnResponse::from);
    }

    /** The reportable deductions with TDS in the challan's quarter. */
    private List<PayeeTdsLedgerRow> deductions(TdsChallan challan) {
        return ledger.rows(challan.getFinancialYear(), challan.getQuarter()).stream()
                .filter(PayeeAllocationService::reportable)
                .filter(r -> r.tdsAmount() != null && r.tdsAmount().signum() > 0)
                .toList();
    }

    private static void requireForm140(TdsChallan challan) {
        if (challan.getForm() != TdsForm.F140) {
            throw new TdsChallanValidationException(
                    "This is a Form 138 challan: allocate it to employees' TDS on pay runs, not to payee deductions");
        }
    }

    private static PayeeDeductionChallan share(TdsChallanPayeeAllocation a, TdsChallan c) {
        return new PayeeDeductionChallan(
                a.getDeductionId(),
                c.getId(),
                c.getFinancialYear(),
                c.getQuarter(),
                c.getBsrCode(),
                c.getTenderDate(),
                c.getChallanSerialNo(),
                c.getMinorHead(),
                a.getAllocatedTax(),
                a.getAllocatedSurcharge(),
                a.getAllocatedCess(),
                a.total());
    }

    private static String label(PayeeTdsLedgerRow row) {
        String who = row.payeeName() == null ? "Payee" : row.payeeName();
        String bill = row.invoiceNumber() == null ? "" : " (bill " + row.invoiceNumber() + ")";
        return who + bill + " on " + row.deductionDate();
    }
}
