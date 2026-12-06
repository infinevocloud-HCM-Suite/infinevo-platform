package com.infinevo.payroll.payee;

import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.detail.BankAccountType;
import com.infinevo.core.employee.detail.PaymentMode;
import com.infinevo.core.employee.detail.TransferType;
import com.infinevo.core.org.EmploymentNature;
import com.infinevo.core.org.EmploymentNatureQuery;
import com.infinevo.payroll.tds.PanCheck;
import com.infinevo.payroll.tdsrate.TdsPayeeRateEffective;
import com.infinevo.payroll.tdsrate.TdsPayeeRateService;
import com.infinevo.payroll.tdsrate.TdsPaymentKind;
import com.infinevo.payroll.tdsrate.TdsPaymentKindRepository;
import com.infinevo.payroll.tdsrate.TdsRateNotFoundException;
import com.infinevo.payroll.tdsrate.TdsRateText;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Production implementation of {@link PayeeService} (W-125.6). The checks are in {@link #checked} (payee) and
 * {@link #checkedCertificate} (certificate); the linked person's name, PAN and bank are read by {@link PayeeView}.
 */
@Service
public class PayeeServiceImpl implements PayeeService {

    // Request field names, as fieldErrors carries them.
    static final String TYPE = "payee_type";
    static final String EMPLOYEE = "employee_id";
    static final String LEGAL_NAME = "legal_name";
    static final String CONSTITUTION = "constitution";
    static final String PAN = "pan";
    static final String GSTIN = "gstin";
    static final String EMAIL = "email";
    static final String PHONE = "phone";
    static final String ADDRESS = "address";
    static final String KIND = "default_kind_code";
    static final String OWN_RATE = "own_rate_percent";
    static final String OWN_REASON = "own_rate_reason";
    static final String FEE_BASIS = "fee_basis";
    static final String FEE_RATE = "fee_rate";
    static final String PAYMENT_MODE = "payment_mode";
    static final String HOLDER = "account_holder_name";
    static final String BANK_NAME = "bank_name";
    static final String IFSC = "ifsc_code";
    static final String ACCOUNT = "bank_account_number";
    static final String ACCOUNT_TYPE = "bank_account_type";
    static final String TRANSFER = "transfer_type";
    static final String CLOSED_ON = "closed_on";
    static final String CERT_NUMBER = "certificate_number";
    static final String CERT_KIND = "kind_code";
    static final String CERT_RATE = "rate_percent";
    static final String VALID_FROM = "valid_from";
    static final String VALID_TO = "valid_to";
    static final String LIMIT = "amount_limit";

    static final String CONTRACTOR_INDIVIDUAL = "CONTRACTOR_INDIVIDUAL";
    static final String CONTRACTOR_OTHER = "CONTRACTOR_OTHER";
    static final String DIRECTOR_FEES = "DIRECTOR_FEES";

    static final String SECOND_OPEN = "This person already has an open payee: close it before adding another";

    static final int MAX_REASON = 500;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    /** NUMERIC(19,4): fifteen digits before the point. */
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.9999");

    private static final Pattern GSTIN_FORMAT = Pattern.compile("^[0-9A-Z]{15}$");
    private static final Pattern IFSC_FORMAT = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");
    private static final Pattern ACCOUNT_FORMAT = Pattern.compile("^[0-9A-Z]{1,64}$");
    private static final Pattern PHONE_FORMAT = Pattern.compile("^[0-9+()\\- ]{1,20}$");
    private static final Pattern EMAIL_FORMAT = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final PayeeRepository payees;
    private final PayeeTdsCertificateRepository certificates;
    private final PayeeView view;
    private final EmployeeRepository employees;
    private final EmploymentNatureQuery natures;
    private final TdsPaymentKindRepository kinds;
    private final TdsPayeeRateService rates;
    private final Clock clock;

    /** W-125.7's bills; absent until then, when every certificate counts as unused. */
    private PayeeTdsCertificateUsage usage;

    @Autowired
    public PayeeServiceImpl(
            PayeeRepository payees,
            PayeeTdsCertificateRepository certificates,
            PayeeView view,
            EmployeeRepository employees,
            EmploymentNatureQuery natures,
            TdsPaymentKindRepository kinds,
            TdsPayeeRateService rates) {
        this(payees, certificates, view, employees, natures, kinds, rates, Clock.system(INDIA));
    }

    PayeeServiceImpl(
            PayeeRepository payees,
            PayeeTdsCertificateRepository certificates,
            PayeeView view,
            EmployeeRepository employees,
            EmploymentNatureQuery natures,
            TdsPaymentKindRepository kinds,
            TdsPayeeRateService rates,
            Clock clock) {
        this.payees = Objects.requireNonNull(payees, "payees must not be null");
        this.certificates = Objects.requireNonNull(certificates, "certificates must not be null");
        this.view = Objects.requireNonNull(view, "view must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.natures = Objects.requireNonNull(natures, "natures must not be null");
        this.kinds = Objects.requireNonNull(kinds, "kinds must not be null");
        this.rates = Objects.requireNonNull(rates, "rates must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Autowired(required = false)
    void setUsage(PayeeTdsCertificateUsage usage) {
        this.usage = usage;
    }

    // ── payees

    @Override
    @Transactional(readOnly = true)
    public List<PayeeResponse> list(PayeeFilter filter) {
        UUID tenantId = TenantContext.require();
        PayeeFilter f = filter == null ? PayeeFilter.all() : filter;
        List<Payee> rows = payees.findByTenantId(tenantId).stream()
                .filter(p -> f.type() == null || p.getPayeeType() == f.type())
                .filter(p -> f.kind() == null
                        || f.kind().isBlank()
                        || p.getDefaultKindCode().equalsIgnoreCase(f.kind().trim()))
                .filter(p -> f.status() == null || p.getStatus() == f.status())
                .toList();
        Map<UUID, PayeeView.Party> parties = view.resolve(tenantId, rows);
        Map<String, Optional<TdsPayeeRateEffective>> rateOf = new HashMap<>();
        Map<String, String> kindNames = kindNames();
        String search = f.search() == null || f.search().isBlank()
                ? null
                : f.search().trim().toLowerCase(Locale.ROOT);
        List<PayeeResponse> out = new ArrayList<>();
        for (Payee p : rows) {
            PayeeView.Party party = parties.get(p.getId());
            if (f.panStatus() != null && party.panStatus() != f.panStatus()) {
                continue;
            }
            if (search != null && !matches(search, party)) {
                continue;
            }
            Optional<TdsPayeeRateEffective> rate = rateOf.computeIfAbsent(p.getDefaultKindCode(), this::effectiveToday);
            out.add(response(p, party, kindNames.get(p.getDefaultKindCode()), rate.orElse(null)));
        }
        out.sort(Comparator.comparing(
                        (PayeeResponse r) -> r.name() == null ? "" : r.name().toLowerCase(Locale.ROOT))
                .thenComparing(r -> r.id().toString()));
        return out;
    }

    private static boolean matches(String search, PayeeView.Party party) {
        return contains(party.name(), search)
                || contains(party.employeeNumber(), search)
                || contains(party.pan(), search);
    }

    private static boolean contains(String value, String search) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(search);
    }

    @Override
    @Transactional(readOnly = true)
    public PayeeResponse get(UUID payeeId) {
        UUID tenantId = TenantContext.require();
        return response(tenantId, payee(tenantId, payeeId));
    }

    @Override
    @Transactional
    public PayeeResponse create(PayeeRequest request) {
        UUID tenantId = TenantContext.require();
        Checked c = checked(tenantId, request, null);
        if (c.type() == PayeeType.LINKED
                && openPayeeOf(tenantId, c.employeeId()).isPresent()) {
            throw new PayeeConflictException(SECOND_OPEN);
        }
        Payee payee = new Payee(tenantId, c.type(), c.employeeId(), actorLabel());
        apply(payee, c);
        return response(tenantId, save(payee));
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> check(PayeeRequest request) {
        UUID tenantId = TenantContext.require();
        Checked c = checked(tenantId, request, null);
        if (c.type() == PayeeType.LINKED
                && openPayeeOf(tenantId, c.employeeId()).isPresent()) {
            throw new PayeeConflictException(SECOND_OPEN);
        }
        return c.warnings();
    }

    @Override
    @Transactional
    public PayeeResponse update(UUID payeeId, PayeeRequest request) {
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        Checked c = checked(tenantId, request, payee);
        apply(payee, c);
        payee.touched(actorLabel());
        return response(tenantId, save(payee));
    }

    @Override
    @Transactional
    public PayeeResponse close(UUID payeeId, LocalDate closedOn) {
        UUID tenantId = TenantContext.require();
        if (closedOn == null) {
            throw new PayeeValidationException(Map.of(CLOSED_ON, "The closing date is required"));
        }
        Payee payee = payee(tenantId, payeeId);
        payee.close(closedOn);
        payee.touched(actorLabel());
        return response(tenantId, save(payee));
    }

    @Override
    @Transactional
    public PayeeResponse reopen(UUID payeeId) {
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        if (payee.getStatus() == PayeeStatus.ACTIVE) {
            throw new PayeeConflictException("This payee is already open");
        }
        if (payee.getPayeeType() == PayeeType.LINKED) {
            // The same check as create: the person may have become an employee while the payee was closed.
            Map<String, String> errors = new LinkedHashMap<>();
            linkedNature(tenantId, payee.getEmployeeId(), errors);
            if (!errors.isEmpty()) {
                throw new PayeeValidationException(errors);
            }
        }
        if (payee.getPayeeType() == PayeeType.LINKED
                && openPayeeOf(tenantId, payee.getEmployeeId()).isPresent()) {
            throw new PayeeConflictException("This person has another open payee: close it before reopening this one");
        }
        payee.reopen();
        payee.touched(actorLabel());
        return response(tenantId, save(payee));
    }

    private Payee save(Payee payee) {
        try {
            return payees.saveAndFlush(payee);
        } catch (DataIntegrityViolationException e) {
            // uk_payee_tenant_employee_open: a second open payee raced past the check before the save.
            throw new PayeeConflictException(SECOND_OPEN);
        }
    }

    private Optional<Payee> openPayeeOf(UUID tenantId, UUID employeeId) {
        return payees.findFirstByTenantIdAndEmployeeIdAndStatus(tenantId, employeeId, PayeeStatus.ACTIVE);
    }

    private Payee payee(UUID tenantId, UUID payeeId) {
        if (payeeId == null) {
            throw new PayeeNotFoundException("A payee is required");
        }
        return payees.findByIdAndTenantId(payeeId, tenantId)
                .orElseThrow(() -> new PayeeNotFoundException("No payee " + payeeId + " in this company"));
    }

    // ── checks

    /** A request, checked and normalised. */
    record Checked(
            PayeeType type,
            UUID employeeId,
            String legalName,
            PayeeConstitution constitution,
            String pan,
            boolean panInoperative,
            String gstin,
            String email,
            String phone,
            String address,
            String kindCode,
            BigDecimal ownRate,
            String ownReason,
            PayeeFeeBasis feeBasis,
            BigDecimal feeRate,
            PaymentMode paymentMode,
            String holder,
            String bankName,
            String ifsc,
            String account,
            BankAccountType accountType,
            TransferType transferType,
            List<String> warnings) {}

    /** The bank part of an outside payee's request. */
    private record Bank(
            PaymentMode mode,
            String holder,
            String bankName,
            String ifsc,
            String account,
            BankAccountType accountType,
            TransferType transfer) {

        static final Bank NONE = new Bank(null, null, null, null, null, null, null);
    }

    /** Every check of a create ({@code existing == null}) or an update (W-125.6 §2 rows 1-6). */
    Checked checked(UUID tenantId, PayeeRequest r, Payee existing) {
        if (r == null) {
            throw new PayeeValidationException(Map.of(TYPE, "Request body must not be null"));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        PayeeType type = existing != null
                ? existing.getPayeeType()
                : parse(PayeeType.class, r.payeeType(), TYPE, "The payee type", true, errors);
        if (existing != null) {
            if (notBlank(r.payeeType())
                    && !existing.getPayeeType()
                            .name()
                            .equalsIgnoreCase(r.payeeType().trim())) {
                errors.put(TYPE, "The payee type cannot change; close this payee and add a new one");
            }
            if (r.employeeId() != null && !r.employeeId().equals(existing.getEmployeeId())) {
                errors.put(EMPLOYEE, "The linked person cannot change; close this payee and add a new one");
            }
        }
        UUID employeeId = existing != null ? existing.getEmployeeId() : r.employeeId();
        EmploymentNature nature = null;
        String legalName = text(r.legalName(), 200, LEGAL_NAME, "The legal name", errors);
        PayeeConstitution constitution = null;
        String pan = null;
        Bank bank = Bank.NONE;

        if (type == PayeeType.LINKED) {
            legalName = null;
            PayeeConstitution given =
                    parse(PayeeConstitution.class, r.constitution(), CONSTITUTION, "The constitution", false, errors);
            if (given != null && given != PayeeConstitution.INDIVIDUAL) {
                errors.put(CONSTITUTION, "A linked person is always an individual");
            }
            constitution = PayeeConstitution.INDIVIDUAL;
            if (holdsIdentity(r)) {
                errors.put(
                        PAN, "A linked person's PAN and bank come from their employee record: leave them empty here");
            }
            if (employeeId == null) {
                errors.put(EMPLOYEE, "Pick the person this payee is linked to");
            } else if (existing == null) {
                nature = linkedNature(tenantId, employeeId, errors);
            }
        } else if (type == PayeeType.OUTSIDE) {
            if (r.employeeId() != null && existing == null) {
                errors.put(EMPLOYEE, "An outside payee is not linked to a person record");
            }
            if (legalName == null && !errors.containsKey(LEGAL_NAME)) {
                errors.put(LEGAL_NAME, "The legal name is required");
            }
            constitution =
                    parse(PayeeConstitution.class, r.constitution(), CONSTITUTION, "The constitution", true, errors);
            if (notBlank(r.pan())) {
                pan = PanCheck.normalised(r.pan());
                if (pan == null) {
                    errors.put(PAN, "The PAN must be five letters, four digits and a letter, for example AAAFA1234B");
                }
            }
            bank = bank(r, existing, errors);
        }

        String gstin = upper(r.gstin());
        if (gstin != null && !GSTIN_FORMAT.matcher(gstin).matches()) {
            errors.put(GSTIN, "The GSTIN must be 15 letters and digits");
        }
        String email = text(r.email(), 254, EMAIL, "The email", errors);
        if (email != null && !EMAIL_FORMAT.matcher(email).matches()) {
            errors.put(EMAIL, "The email is not a valid address");
        }
        String phone = text(r.phone(), 20, PHONE, "The phone", errors);
        if (phone != null && !PHONE_FORMAT.matcher(phone).matches()) {
            errors.put(PHONE, "The phone may hold digits, spaces, +, - and brackets only");
        }
        String address = text(r.address(), 500, ADDRESS, "The address", errors);

        // The kind (§2 row 3).
        TdsPaymentKind kind = kind(r.defaultKindCode(), KIND, errors);
        if (kind != null && constitution != null && !errors.containsKey(EMPLOYEE)) {
            String fit = kindFit(type, constitution, kind.getCode(), nature, tenantId, employeeId);
            if (fit != null) {
                errors.put(KIND, fit);
            }
        }

        // The fee (§2 row 5).
        PayeeFeeBasis feeBasis = parse(PayeeFeeBasis.class, r.feeBasis(), FEE_BASIS, "The fee basis", false, errors);
        BigDecimal feeRate = amount(r.feeRate(), FEE_RATE, "The fee rate", errors);
        if ((feeBasis == null) != (r.feeRate() == null)
                && !errors.containsKey(FEE_BASIS)
                && !errors.containsKey(FEE_RATE)) {
            errors.put(
                    feeBasis == null ? FEE_BASIS : FEE_RATE,
                    "A fee rate needs both the basis (fixed, hourly, daily or monthly) and the amount");
        }

        // The own rate (§2 row 4).
        BigDecimal ownRate = percent(r.ownRatePercent(), OWN_RATE, "The own rate", false, errors);
        String reason = text(r.ownRateReason(), MAX_REASON, OWN_REASON, "The reason", errors);
        if (ownRate == null) {
            reason = null;
        }

        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }

        List<String> warnings = new ArrayList<>();
        String below = ownRateBelow(kind.getCode(), ownRate);
        if (below != null) {
            if (reason == null) {
                String message = "A reason is required: " + below;
                throw new PayeeValidationException(message, Map.of(OWN_REASON, message));
            }
            warnings.add(capitalise(below));
        }
        String letter = panLetterWarning(pan, constitution);
        if (letter != null) {
            warnings.add(letter);
        }
        return new Checked(
                type,
                employeeId,
                legalName,
                constitution,
                pan,
                Boolean.TRUE.equals(r.panInoperative()),
                gstin,
                email,
                phone,
                address,
                kind.getCode(),
                ownRate,
                reason,
                feeBasis,
                feeRate,
                bank.mode(),
                bank.holder(),
                bank.bankName(),
                bank.ifsc(),
                bank.account(),
                bank.accountType(),
                bank.transfer(),
                List.copyOf(warnings));
    }

    private static boolean holdsIdentity(PayeeRequest r) {
        return notBlank(r.pan())
                || notBlank(r.paymentMode())
                || notBlank(r.accountHolderName())
                || notBlank(r.bankName())
                || notBlank(r.ifscCode())
                || notBlank(r.bankAccountNumber())
                || notBlank(r.bankAccountType())
                || notBlank(r.transferType());
    }

    /** A linked person: in this company, and a non-employee or non-executive director (§4). */
    private EmploymentNature linkedNature(UUID tenantId, UUID employeeId, Map<String, String> errors) {
        Optional<Employee> person = employees.findByIdAndTenantIdAndDeletedFalse(employeeId, tenantId);
        if (person.isEmpty()) {
            errors.put(EMPLOYEE, "No such person in this company");
            return null;
        }
        EmploymentNature nature = natures.natureOf(tenantId, employeeId);
        if (nature != EmploymentNature.NON_EMPLOYEE && nature != EmploymentNature.NON_EXEC_DIRECTOR) {
            errors.put(
                    EMPLOYEE,
                    "Only a person whose employment type is a non-employee (consultant) or a non-executive director"
                            + " can be a payee; this person's type is "
                            + (nature == null ? "employee" : nature.label().toLowerCase(Locale.ROOT))
                            + " and is paid through the pay run");
        }
        return nature;
    }

    /** An outside payee's bank. A {@code null} account number on an update keeps the saved one (it is shown masked). */
    private static Bank bank(PayeeRequest r, Payee existing, Map<String, String> errors) {
        PaymentMode mode = parse(PaymentMode.class, r.paymentMode(), PAYMENT_MODE, "The payment mode", false, errors);
        String holder = text(r.accountHolderName(), 100, HOLDER, "The account holder name", errors);
        String bankName = text(r.bankName(), 128, BANK_NAME, "The bank name", errors);
        String ifsc = upper(r.ifscCode());
        if (ifsc != null && !IFSC_FORMAT.matcher(ifsc).matches()) {
            errors.put(
                    IFSC, "The IFSC must be four letters, a zero and six letters or digits, for example SBIN0001234");
        }
        String account;
        if (r.bankAccountNumber() == null && existing != null) {
            account = existing.getBankAccountNumber();
        } else {
            account = upper(
                    r.bankAccountNumber() == null ? null : r.bankAccountNumber().replace(" ", ""));
            if (account != null && !ACCOUNT_FORMAT.matcher(account).matches()) {
                errors.put(ACCOUNT, "The account number must be letters and digits only, at most 64");
            }
        }
        BankAccountType accountType =
                parse(BankAccountType.class, r.bankAccountType(), ACCOUNT_TYPE, "The account type", false, errors);
        TransferType transfer =
                parse(TransferType.class, r.transferType(), TRANSFER, "The transfer type", false, errors);
        if (mode == null && (account != null || ifsc != null)) {
            mode = PaymentMode.BANK_TRANSFER;
        }
        if (mode == PaymentMode.BANK_TRANSFER) {
            if (account == null && !errors.containsKey(ACCOUNT)) {
                errors.put(ACCOUNT, "The account number is required for a bank transfer");
            }
            if (ifsc == null && !errors.containsKey(IFSC)) {
                errors.put(IFSC, "The IFSC is required for a bank transfer");
            }
        }
        return new Bank(mode, holder, bankName, ifsc, account, accountType, transfer);
    }

    private TdsPaymentKind kind(String code, String field, Map<String, String> errors) {
        String kindCode = upper(code);
        if (kindCode == null) {
            errors.put(field, "The payment kind is required");
            return null;
        }
        TdsPaymentKind kind = kinds.findById(kindCode).orElse(null);
        if (kind == null) {
            errors.put(field, "Unknown payment kind: " + code);
        }
        return kind;
    }

    /**
     * Whether the kind fits the payee (W-125.6 §2 row 3); a sentence when it does not. Contractor kinds follow the
     * constitution; director fees are for a linked non-executive director or an outside individual.
     */
    private String kindFit(
            PayeeType type,
            PayeeConstitution constitution,
            String kindCode,
            EmploymentNature knownNature,
            UUID tenantId,
            UUID employeeId) {
        if (CONTRACTOR_INDIVIDUAL.equals(kindCode) && !constitution.individualOrHuf()) {
            return "Contractor – individual or HUF is only for an individual or HUF; use Contractor – others for "
                    + constitution.words();
        }
        if (CONTRACTOR_OTHER.equals(kindCode) && constitution.individualOrHuf()) {
            return "Contractor – others is for a firm, company or other body; use Contractor – individual or HUF for "
                    + constitution.words();
        }
        if (DIRECTOR_FEES.equals(kindCode)) {
            if (type == PayeeType.OUTSIDE && constitution != PayeeConstitution.INDIVIDUAL) {
                return "Director sitting fees are paid to an individual only";
            }
            if (type == PayeeType.LINKED && employeeId != null) {
                EmploymentNature nature = knownNature != null ? knownNature : natures.natureOf(tenantId, employeeId);
                if (nature != EmploymentNature.NON_EXEC_DIRECTOR) {
                    return "Director sitting fees are only for a person whose employment type is a non-executive"
                            + " director";
                }
            }
        }
        return null;
    }

    /** "the own rate 5.00% is below the suggested 10.00% for Professional fees", or null (as W-125.5 compares). */
    private String ownRateBelow(String kindCode, BigDecimal ownRate) {
        if (ownRate == null) {
            return null;
        }
        return belowSentence(ownRate, effectiveToday(kindCode).orElse(null));
    }

    private static String belowSentence(BigDecimal ownRate, TdsPayeeRateEffective rate) {
        if (ownRate == null || rate == null || rate.suggestedRatePercent() == null) {
            return null;
        }
        BigDecimal suggested = rate.suggestedRatePercent();
        if (ownRate.compareTo(suggested) >= 0) {
            return null;
        }
        return "the own rate " + TdsRateText.percent(ownRate) + " is below the suggested "
                + TdsRateText.percent(suggested) + " for " + rate.name();
    }

    /**
     * The PAN's fourth letter against the constitution (W-125.6 §2 row 2): a sentence when they disagree, never a
     * refusal. Null when there is no well-formed PAN or they agree.
     */
    static String panLetterWarning(String pan, PayeeConstitution constitution) {
        String p = PanCheck.normalised(pan);
        if (p == null || constitution == null) {
            return null;
        }
        char letter = p.charAt(3);
        if (constitution.panLetters().indexOf(letter) >= 0) {
            return null;
        }
        return "The PAN's fourth letter is " + letter + ", which is not the letter for " + constitution.words() + " ("
                + String.join(" or ", constitution.panLetters().split("")) + "): check the PAN or the constitution";
    }

    private Optional<TdsPayeeRateEffective> effectiveToday(String kindCode) {
        try {
            return Optional.ofNullable(rates.effective(kindCode, today()));
        } catch (TdsRateNotFoundException e) {
            return Optional.empty();
        }
    }

    private static void apply(Payee payee, Checked c) {
        payee.details(
                c.legalName(),
                c.constitution(),
                c.panInoperative(),
                c.gstin(),
                c.email(),
                c.phone(),
                c.address(),
                c.kindCode(),
                c.ownRate(),
                c.ownReason(),
                c.feeBasis(),
                c.feeRate());
        payee.ownIdentity(
                c.pan(),
                c.paymentMode(),
                c.holder(),
                c.bankName(),
                c.ifsc(),
                c.account(),
                c.accountType(),
                c.transferType());
    }

    // ── responses

    private PayeeResponse response(UUID tenantId, Payee payee) {
        PayeeView.Party party = view.resolve(tenantId, payee);
        String kindName = kinds.findById(payee.getDefaultKindCode())
                .map(TdsPaymentKind::getName)
                .orElse(payee.getDefaultKindCode());
        return response(
                payee,
                party,
                kindName,
                effectiveToday(payee.getDefaultKindCode()).orElse(null));
    }

    private static PayeeResponse response(Payee p, PayeeView.Party party, String kindName, TdsPayeeRateEffective rate) {
        List<String> warnings = new ArrayList<>();
        String below = belowSentence(p.getOwnRatePercent(), rate);
        if (below != null) {
            warnings.add(capitalise(below));
        }
        String letter = panLetterWarning(party.pan(), p.getConstitution());
        if (letter != null) {
            warnings.add(letter);
        }
        return new PayeeResponse(
                p.getId(),
                p.getPayeeType(),
                p.getEmployeeId(),
                party.employeeNumber(),
                party.name(),
                p.getLegalName(),
                p.getConstitution(),
                party.pan(),
                party.panStatus(),
                p.isPanInoperative(),
                p.getGstin(),
                p.getEmail(),
                p.getPhone(),
                p.getAddress(),
                p.getDefaultKindCode(),
                kindName == null ? p.getDefaultKindCode() : kindName,
                p.getOwnRatePercent(),
                p.getOwnRateReason(),
                rate == null ? null : rate.ratePercent(),
                rate == null ? null : rate.suggestedRatePercent(),
                p.getFeeBasis(),
                p.getFeeRate(),
                party.bank(),
                p.getStatus(),
                p.getClosedOn(),
                List.copyOf(warnings),
                p.getCreatedAt(),
                p.getUpdatedAt());
    }

    private Map<String, String> kindNames() {
        Map<String, String> names = new HashMap<>();
        for (TdsPaymentKind k : kinds.findAll()) {
            names.put(k.getCode(), k.getName());
        }
        return names;
    }

    private String kindName(String code) {
        return kinds.findById(code).map(TdsPaymentKind::getName).orElse(code);
    }

    // ── certificates

    @Override
    @Transactional(readOnly = true)
    public List<PayeeCertificateResponse> certificates(UUID payeeId) {
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        Map<String, String> names = kindNames();
        return certificates.findByTenantIdAndPayeeIdOrderByValidFromDesc(tenantId, payee.getId()).stream()
                .map(c -> certificate(tenantId, c, names.get(c.getKindCode())))
                .toList();
    }

    @Override
    @Transactional
    public PayeeCertificateResponse addCertificate(UUID payeeId, PayeeCertificateRequest request) {
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        CheckedCertificate c = checkedCertificate(tenantId, payee.getId(), request, null);
        String actor = actorLabel();
        PayeeTdsCertificate cert = new PayeeTdsCertificate(tenantId, payee.getId(), actor);
        cert.apply(c.number(), c.kind().getCode(), c.rate(), c.from(), c.to(), c.limit(), actor);
        return certificate(tenantId, certificates.saveAndFlush(cert), c.kind().getName());
    }

    @Override
    @Transactional
    public PayeeCertificateResponse updateCertificate(
            UUID payeeId, UUID certificateId, PayeeCertificateRequest request) {
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        PayeeTdsCertificate cert = certificate(tenantId, payee.getId(), certificateId);
        if (cert.isRetired()) {
            throw new PayeeConflictException("A retired certificate cannot be edited; add a new one");
        }
        if (used(tenantId, cert)) {
            throw new PayeeConflictException(
                    "A bill has used this certificate, so it cannot be edited; retire it and add a new one");
        }
        CheckedCertificate c = checkedCertificate(tenantId, payee.getId(), request, cert.getId());
        cert.apply(c.number(), c.kind().getCode(), c.rate(), c.from(), c.to(), c.limit(), actorLabel());
        return certificate(tenantId, certificates.saveAndFlush(cert), c.kind().getName());
    }

    @Override
    @Transactional
    public PayeeCertificateResponse retireCertificate(UUID payeeId, UUID certificateId) {
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        PayeeTdsCertificate cert = certificate(tenantId, payee.getId(), certificateId);
        if (cert.isRetired()) {
            throw new PayeeConflictException("This certificate is already retired");
        }
        cert.retire(actorLabel());
        return certificate(tenantId, certificates.saveAndFlush(cert), kindName(cert.getKindCode()));
    }

    private PayeeTdsCertificate certificate(UUID tenantId, UUID payeeId, UUID certificateId) {
        if (certificateId == null) {
            throw new PayeeNotFoundException("A certificate is required");
        }
        return certificates
                .findByIdAndTenantIdAndPayeeId(certificateId, tenantId, payeeId)
                .orElseThrow(() -> new PayeeNotFoundException("No certificate " + certificateId + " on this payee"));
    }

    private boolean used(UUID tenantId, PayeeTdsCertificate cert) {
        return usage != null && cert.getId() != null && usage.used(tenantId, cert.getId());
    }

    record CheckedCertificate(
            String number, TdsPaymentKind kind, BigDecimal rate, LocalDate from, LocalDate to, BigDecimal limit) {}

    /** Every check of a certificate (W-125.6 §2 row 7): values, then no overlap with another of the same kind. */
    CheckedCertificate checkedCertificate(UUID tenantId, UUID payeeId, PayeeCertificateRequest r, UUID self) {
        if (r == null) {
            throw new PayeeValidationException(Map.of(CERT_NUMBER, "Request body must not be null"));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String number = upper(r.certificateNumber());
        if (number == null) {
            errors.put(CERT_NUMBER, "The certificate number is required");
        } else if (number.length() > 32) {
            errors.put(CERT_NUMBER, "The certificate number must be at most 32 characters");
        }
        TdsPaymentKind kind = kind(r.kindCode(), CERT_KIND, errors);
        BigDecimal rate = percent(r.ratePercent(), CERT_RATE, "The rate", true, errors);
        if (r.validFrom() == null) {
            errors.put(VALID_FROM, "The start date is required");
        }
        if (r.validTo() == null) {
            errors.put(VALID_TO, "The end date is required");
        }
        if (r.validFrom() != null && r.validTo() != null && r.validTo().isBefore(r.validFrom())) {
            errors.put(VALID_TO, "The end date must be on or after the start date");
        }
        BigDecimal limit = amount(r.amountLimit(), LIMIT, "The amount limit", errors);
        if (r.amountLimit() == null) {
            errors.put(LIMIT, "The amount limit is required");
        }
        if (!errors.isEmpty()) {
            throw new PayeeValidationException(errors);
        }
        for (PayeeTdsCertificate other :
                certificates.findByTenantIdAndPayeeIdAndKindCodeAndRetiredAtIsNull(tenantId, payeeId, kind.getCode())) {
            if (other.getId() != null && other.getId().equals(self)) {
                continue;
            }
            if (PayeeTdsCertificate.overlaps(r.validFrom(), r.validTo(), other.getValidFrom(), other.getValidTo())) {
                String message = "Certificate " + other.getCertificateNumber() + " for " + kind.getName()
                        + " already covers " + other.getValidFrom() + " to " + other.getValidTo()
                        + ": the periods may not overlap. Retire it or change the dates";
                throw new PayeeValidationException(message, Map.of(VALID_FROM, message));
            }
        }
        return new CheckedCertificate(number, kind, rate, r.validFrom(), r.validTo(), limit);
    }

    private PayeeCertificateResponse certificate(UUID tenantId, PayeeTdsCertificate c, String kindName) {
        return new PayeeCertificateResponse(
                c.getId(),
                c.getPayeeId(),
                c.getCertificateNumber(),
                c.getKindCode(),
                kindName == null ? c.getKindCode() : kindName,
                c.getRatePercent(),
                c.getValidFrom(),
                c.getValidTo(),
                c.getAmountLimit(),
                c.getRetiredAt(),
                c.inForceOn(today()),
                !c.isRetired() && !used(tenantId, c));
    }

    // ── for W-125.7

    @Override
    @Transactional(readOnly = true)
    public PayeeTdsProfile tdsProfile(UUID payeeId) {
        UUID tenantId = TenantContext.require();
        Payee p = payee(tenantId, payeeId);
        PayeeView.Party party = view.resolve(tenantId, p);
        return new PayeeTdsProfile(
                p.getId(),
                p.getPayeeType(),
                p.getEmployeeId(),
                party.name(),
                p.getConstitution(),
                party.pan(),
                party.panStatus(),
                p.getDefaultKindCode(),
                p.getOwnRatePercent(),
                p.getFeeBasis(),
                p.getFeeRate(),
                p.getStatus(),
                p.getClosedOn());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PayeeCertificateResponse> certificateInForce(UUID payeeId, String kindCode, LocalDate onDate) {
        Objects.requireNonNull(onDate, "onDate must not be null");
        UUID tenantId = TenantContext.require();
        Payee payee = payee(tenantId, payeeId);
        String code = upper(kindCode);
        if (code == null) {
            return Optional.empty();
        }
        return certificates
                .findByTenantIdAndPayeeIdAndKindCodeAndRetiredAtIsNull(tenantId, payee.getId(), code)
                .stream()
                .filter(c -> c.inForceOn(onDate))
                .findFirst()
                .map(c -> certificate(tenantId, c, kindName(c.getKindCode())));
    }

    // ── values

    private static <E extends Enum<E>> E parse(
            Class<E> type, String value, String field, String label, boolean required, Map<String, String> errors) {
        if (value == null || value.isBlank()) {
            if (required) {
                errors.put(field, label + " is required");
            }
            return null;
        }
        String norm = value.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        List<String> names = new ArrayList<>();
        for (E e : type.getEnumConstants()) {
            if (e.name().equals(norm)) {
                return e;
            }
            names.add(e.name());
        }
        errors.put(field, label + " must be one of " + String.join(", ", names));
        return null;
    }

    private static String text(String value, int max, String field, String label, Map<String, String> errors) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String t = value.trim();
        if (t.length() > max) {
            errors.put(field, label + " must be at most " + max + " characters");
            return null;
        }
        return t;
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static BigDecimal percent(
            BigDecimal value, String field, String label, boolean required, Map<String, String> errors) {
        if (value == null) {
            if (required) {
                errors.put(field, label + " is required");
            }
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(HUNDRED) > 0) {
            errors.put(field, label + " must be between 0 and 100");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " may have at most 2 decimal places");
            return null;
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal amount(BigDecimal value, String field, String label, Map<String, String> errors) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            errors.put(field, label + " must not be negative");
            return null;
        }
        if (value.compareTo(MAX_AMOUNT) > 0) {
            errors.put(field, label + " is too large");
            return null;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            errors.put(field, label + " may have at most 2 decimal places");
            return null;
        }
        return value.setScale(4, RoundingMode.UNNECESSARY);
    }

    private static String capitalise(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    // ── who (as TdsPayeeRateServiceImpl)

    private static String actorLabel() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return "system";
        }
        String subject = auth.getPrincipal() instanceof Jwt jwt ? jwt.getSubject() : null;
        if (subject == null || subject.isBlank()) {
            subject = auth.getName();
        }
        if (subject == null || subject.isBlank()) {
            return "system";
        }
        return subject.length() > 100 ? subject.substring(0, 100) : subject;
    }
}
