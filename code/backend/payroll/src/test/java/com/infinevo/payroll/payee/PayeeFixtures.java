package com.infinevo.payroll.payee;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.org.EmploymentNature;
import com.infinevo.core.org.EmploymentNatureQuery;
import com.infinevo.payroll.tdsrate.TdsPayeeRateEffective;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsPaymentKind;
import com.infinevo.payroll.tdsrate.TdsPaymentKindRepository;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateSource;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The service with every collaborator mocked, for {@code PayeeServiceTest} and {@code PayeeTdsCertificateTest}. The
 * five W-125.5 kinds with their suggested rates; payees and certificates kept in memory.
 */
final class PayeeFixtures {

    static final UUID TENANT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    static final LocalDate TODAY = LocalDate.of(2026, 6, 15);

    final PayeeRepository payees = mock(PayeeRepository.class);
    final PayeeTdsCertificateRepository certificates = mock(PayeeTdsCertificateRepository.class);
    final PayeeView view = mock(PayeeView.class);
    final EmployeeRepository employees = mock(EmployeeRepository.class);
    final EmploymentNatureQuery natures = mock(EmploymentNatureQuery.class);
    final TdsPaymentKindRepository kinds = mock(TdsPaymentKindRepository.class);
    final TdsPayeeRateService rates = mock(TdsPayeeRateService.class);
    final Map<UUID, Payee> saved = new HashMap<>();
    final List<PayeeTdsCertificate> savedCertificates = new ArrayList<>();
    final Map<UUID, EmploymentNature> natureOf = new HashMap<>();
    final Map<UUID, String> employeePan = new HashMap<>();
    final PayeeServiceImpl service;

    PayeeFixtures() {
        kind("PROFESSIONAL_FEES", "Professional fees", "10");
        kind("TECHNICAL_FEES", "Fees for technical services", "2");
        kind("CONTRACTOR_INDIVIDUAL", "Contractor – individual or HUF", "1");
        kind("CONTRACTOR_OTHER", "Contractor – others", "2");
        kind("DIRECTOR_FEES", "Director sitting fees", "10");
        when(kinds.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(kindMap.get(inv.getArgument(0))));
        when(kinds.findAll()).thenAnswer(inv -> List.copyOf(kindMap.values()));
        when(rates.effective(anyString(), any())).thenAnswer(inv -> {
            TdsPayeeRateEffective e = rateMap.get(inv.<String>getArgument(0));
            if (e == null) {
                throw new TdsRateNotFoundException("none");
            }
            return e;
        });
        when(employees.findByIdAndTenantIdAndDeletedFalse(any(), eq(TENANT))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return natureOf.containsKey(id) ? Optional.of(mock(Employee.class)) : Optional.empty();
        });
        when(natures.natureOf(eq(TENANT), any()))
                .thenAnswer(inv -> natureOf.getOrDefault(inv.<UUID>getArgument(1), EmploymentNature.EMPLOYEE));
        when(payees.saveAndFlush(any())).thenAnswer(inv -> {
            Payee p = inv.getArgument(0);
            if (p.getId() == null) {
                ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            }
            saved.put(p.getId(), p);
            return p;
        });
        when(payees.findByIdAndTenantId(any(), eq(TENANT)))
                .thenAnswer(inv -> Optional.ofNullable(saved.get(inv.<UUID>getArgument(0))));
        when(payees.findByTenantId(TENANT)).thenAnswer(inv -> List.copyOf(saved.values()));
        when(payees.findFirstByTenantIdAndEmployeeIdAndStatus(eq(TENANT), any(), any()))
                .thenAnswer(inv -> saved.values().stream()
                        .filter(p ->
                                inv.getArgument(1).equals(p.getEmployeeId()) && p.getStatus() == inv.getArgument(2))
                        .findFirst());
        when(certificates.saveAndFlush(any())).thenAnswer(inv -> {
            PayeeTdsCertificate c = inv.getArgument(0);
            if (c.getId() == null) {
                ReflectionTestUtils.setField(c, "id", UUID.randomUUID());
                savedCertificates.add(c);
            }
            return c;
        });
        when(certificates.findByIdAndTenantIdAndPayeeId(any(), eq(TENANT), any()))
                .thenAnswer(inv -> savedCertificates.stream()
                        .filter(c -> c.getId().equals(inv.getArgument(0))
                                && c.getPayeeId().equals(inv.getArgument(2)))
                        .findFirst());
        when(certificates.findByTenantIdAndPayeeIdAndKindCodeAndRetiredAtIsNull(eq(TENANT), any(), any()))
                .thenAnswer(inv -> savedCertificates.stream()
                        .filter(c -> c.getPayeeId().equals(inv.getArgument(1))
                                && c.getKindCode().equals(inv.getArgument(2))
                                && !c.isRetired())
                        .toList());
        when(certificates.findByTenantIdAndPayeeIdOrderByValidFromDesc(eq(TENANT), any()))
                .thenAnswer(inv -> savedCertificates.stream()
                        .filter(c -> c.getPayeeId().equals(inv.getArgument(1)))
                        .toList());
        when(view.resolve(eq(TENANT), any(Payee.class))).thenAnswer(inv -> party(inv.getArgument(1)));
        when(view.resolve(eq(TENANT), org.mockito.ArgumentMatchers.<List<Payee>>any()))
                .thenAnswer(inv -> {
                    Map<UUID, PayeeView.Party> out = new HashMap<>();
                    for (Payee p : inv.<List<Payee>>getArgument(1)) {
                        out.put(p.getId(), party(p));
                    }
                    return out;
                });
        service = new PayeeServiceImpl(
                payees,
                certificates,
                view,
                employees,
                natures,
                kinds,
                rates,
                Clock.fixed(Instant.parse("2026-06-15T06:00:00Z"), ZoneId.of("Asia/Kolkata")));
    }

    private final Map<String, TdsPaymentKind> kindMap = new HashMap<>();
    private final Map<String, TdsPayeeRateEffective> rateMap = new HashMap<>();

    private void kind(String code, String name, String suggested) {
        TdsPaymentKind k = mock(TdsPaymentKind.class);
        when(k.getCode()).thenReturn(code);
        when(k.getName()).thenReturn(name);
        kindMap.put(code, k);
        BigDecimal rate = new BigDecimal(suggested).setScale(2);
        rateMap.put(
                code,
                new TdsPayeeRateEffective(
                        code,
                        name,
                        TdsThresholdRule.ANNUAL,
                        rate,
                        null,
                        new BigDecimal("50000.0000"),
                        new BigDecimal("20.00"),
                        rate,
                        null,
                        new BigDecimal("50000.0000"),
                        new BigDecimal("20.00"),
                        TdsRateSource.SUGGESTED,
                        LocalDate.of(2026, 4, 1)));
    }

    /** What PayeeView would answer: the linked employee's PAN from {@link #employeePan}, the outside payee's own. */
    private PayeeView.Party party(Payee p) {
        String pan = p.getPayeeType() == PayeeType.LINKED ? employeePan.get(p.getEmployeeId()) : p.getPan();
        return new PayeeView.Party(
                p.getPayeeType() == PayeeType.LINKED ? "Linked Person" : p.getLegalName(),
                p.getPayeeType() == PayeeType.LINKED ? "C-001" : null,
                pan,
                PayeeView.panStatus(pan, p.isPanInoperative()),
                null);
    }

    UUID person(EmploymentNature nature) {
        UUID id = UUID.randomUUID();
        natureOf.put(id, nature);
        return id;
    }

    static PayeeRequest outside(String name, String constitution, String kind, String pan) {
        return PayeeRequest.outside(name, constitution, kind, pan);
    }

    /** An outside request with an own rate and reason. */
    static PayeeRequest withOwnRate(PayeeRequest r, String rate, String reason) {
        return new PayeeRequest(
                r.payeeType(),
                r.employeeId(),
                r.legalName(),
                r.constitution(),
                r.pan(),
                r.panInoperative(),
                r.gstin(),
                r.email(),
                r.phone(),
                r.address(),
                r.defaultKindCode(),
                rate == null ? null : new BigDecimal(rate),
                reason,
                r.feeBasis(),
                r.feeRate(),
                r.paymentMode(),
                r.accountHolderName(),
                r.bankName(),
                r.ifscCode(),
                r.bankAccountNumber(),
                r.bankAccountType(),
                r.transferType());
    }

    /** An outside request with bank details. */
    static PayeeRequest withBank(PayeeRequest r, String mode, String ifsc, String account) {
        return new PayeeRequest(
                r.payeeType(),
                r.employeeId(),
                r.legalName(),
                r.constitution(),
                r.pan(),
                r.panInoperative(),
                r.gstin(),
                r.email(),
                r.phone(),
                r.address(),
                r.defaultKindCode(),
                r.ownRatePercent(),
                r.ownRateReason(),
                r.feeBasis(),
                r.feeRate(),
                mode,
                "ABC Caterers",
                "State Bank of India",
                ifsc,
                account,
                "CURRENT",
                "NEFT");
    }

    /** A request with a fee basis and amount. */
    static PayeeRequest withFee(PayeeRequest r, String basis, String rate) {
        return new PayeeRequest(
                r.payeeType(),
                r.employeeId(),
                r.legalName(),
                r.constitution(),
                r.pan(),
                r.panInoperative(),
                r.gstin(),
                r.email(),
                r.phone(),
                r.address(),
                r.defaultKindCode(),
                r.ownRatePercent(),
                r.ownRateReason(),
                basis,
                rate == null ? null : new BigDecimal(rate),
                r.paymentMode(),
                r.accountHolderName(),
                r.bankName(),
                r.ifscCode(),
                r.bankAccountNumber(),
                r.bankAccountType(),
                r.transferType());
    }

    static PayeeCertificateRequest certificate(String number, String kind, String rate, String from, String to) {
        return new PayeeCertificateRequest(
                number,
                kind,
                rate == null ? null : new BigDecimal(rate),
                from == null ? null : LocalDate.parse(from),
                to == null ? null : LocalDate.parse(to),
                new BigDecimal("500000"));
    }
}
