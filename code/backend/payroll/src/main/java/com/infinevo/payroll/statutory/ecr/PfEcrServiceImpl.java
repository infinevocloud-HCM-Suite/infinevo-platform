package com.infinevo.payroll.statutory.ecr;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.EmployeePayRunLine;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.EmployeePayRunRepository;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayFigureNotComputedException;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunNotFoundException;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.salary.EmployeeStatutoryProfile;
import com.infinevo.payroll.salary.EmployeeStatutoryProfileRepository;
import com.infinevo.payroll.statutory.settings.EpfSettingResponse;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.shared.tenant.TenantContext;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The EPFO ECR 2.0 file and its audit Excel and CSV for a regular pay run (W-87).
 *
 * <p>Every figure is what the pay run stored: the wages from {@code employee_payrun} (V240) and the money from
 * its EPF lines. Nothing is recomputed from today's settings or profiles, so the file always matches what was
 * deducted and paid. Founder decisions 2026-11-30: a higher-wage EPS member's pension is shown as paid,
 * uncapped; NCP days round down; the {@code .txt} is refused while a member has no valid UAN.
 */
@Service
@Transactional(readOnly = true)
public class PfEcrServiceImpl implements PfEcrService {

    private static final Set<PayRunStatus> ALLOWED_STATUSES =
            Set.of(PayRunStatus.COMPUTED, PayRunStatus.APPROVED, PayRunStatus.PAID);

    private static final char BYTE_ORDER_MARK = (char) 0xFEFF;
    private static final String CRLF = "\r\n";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** EPFO admin charges (A/c 02): 0.50% of EPF wages, at least ₹500 a month for a contributing establishment. */
    private static final BigDecimal DEFAULT_ADMIN_RATE = new BigDecimal("0.50");

    private static final long MIN_ADMIN_CHARGES = 500L;
    private static final BigDecimal DEFAULT_EDLI_RATE = new BigDecimal("0.50");

    private static final MediaType TXT_MEDIA_TYPE = MediaType.parseMediaType("text/plain; charset=utf-8");
    private static final MediaType XLSX_MEDIA_TYPE =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final MediaType CSV_MEDIA_TYPE = MediaType.parseMediaType("text/csv");

    private static final List<String> ECR_HEADERS = List.of(
            "UAN",
            "Member Name",
            "Gross Wages",
            "EPF Wages",
            "EPS Wages",
            "EDLI Wages",
            "EE Share Remitted",
            "EPS Contribution",
            "ER Share Remitted",
            "NCP Days",
            "Refund of Advances");

    static final String MISSING_UAN = "MISSING_UAN";
    static final String MISSING_ESTABLISHMENT_CODE = "MISSING_ESTABLISHMENT_CODE";
    static final String WAGES_NOT_STORED = "WAGES_NOT_STORED";

    private final PayRunRepository payRunRepository;
    private final EmployeePayRunRepository employeePayRunRepository;
    private final EmployeePayRunLineRepository employeePayRunLineRepository;
    private final EmployeeStatutoryProfileRepository employeeStatutoryProfileRepository;
    private final EmployeeService employeeService;
    private final StatutorySettingsService statutorySettingsService;

    public PfEcrServiceImpl(
            PayRunRepository payRunRepository,
            EmployeePayRunRepository employeePayRunRepository,
            EmployeePayRunLineRepository employeePayRunLineRepository,
            EmployeeStatutoryProfileRepository employeeStatutoryProfileRepository,
            EmployeeService employeeService,
            StatutorySettingsService statutorySettingsService) {
        this.payRunRepository = Objects.requireNonNull(payRunRepository, "payRunRepository must not be null");
        this.employeePayRunRepository =
                Objects.requireNonNull(employeePayRunRepository, "employeePayRunRepository must not be null");
        this.employeePayRunLineRepository =
                Objects.requireNonNull(employeePayRunLineRepository, "employeePayRunLineRepository must not be null");
        this.employeeStatutoryProfileRepository = Objects.requireNonNull(
                employeeStatutoryProfileRepository, "employeeStatutoryProfileRepository must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
        this.statutorySettingsService =
                Objects.requireNonNull(statutorySettingsService, "statutorySettingsService must not be null");
    }

    @Override
    public PfEcrPreviewResponse getEcrPreview(UUID payrunId) {
        UUID tenantId = TenantContext.require();
        return buildPreview(tenantId, validateAndGetRun(tenantId, payrunId));
    }

    @Override
    public PfEcrFile exportEcrFile(UUID payrunId, PfEcrFormat format) {
        UUID tenantId = TenantContext.require();
        PayRun run = validateAndGetRun(tenantId, payrunId);
        PfEcrPreviewResponse preview = buildPreview(tenantId, run);

        String period = run.getPeriod().toString().replace("-", "_");
        String baseName = preview.establishmentCode() == null
                ? "ECR_" + period
                : "ECR_" + preview.establishmentCode() + "_" + period;

        PfEcrFormat selected = format != null ? format : PfEcrFormat.TXT;
        return switch (selected) {
            case TXT -> new PfEcrFile(baseName + ".txt", TXT_MEDIA_TYPE, generateEcrTxt(preview));
            case XLSX -> new PfEcrFile(baseName + ".xlsx", XLSX_MEDIA_TYPE, generateEcrXlsx(preview));
            case CSV -> new PfEcrFile(baseName + ".csv", CSV_MEDIA_TYPE, generateEcrCsv(preview));
        };
    }

    private PayRun validateAndGetRun(UUID tenantId, UUID payrunId) {
        PayRun run = payRunRepository
                .findByIdAndTenantId(payrunId, tenantId)
                .orElseThrow(() -> new PayRunNotFoundException(payrunId));
        if (run.getRunType() == PayRunType.OFF_CYCLE) {
            throw new IllegalArgumentException("Statutory ECR returns apply only to regular pay runs: " + payrunId);
        }
        if (!ALLOWED_STATUSES.contains(run.getStatus())) {
            throw new PayFigureNotComputedException(payrunId, run.getStatus());
        }
        return run;
    }

    private PfEcrPreviewResponse buildPreview(UUID tenantId, PayRun run) {
        EpfSettingResponse epf = statutorySettingsService.epf(tenantId);
        String establishmentCode = establishmentCode(epf);

        List<PfEcrWarning> warnings = new ArrayList<>();
        if (establishmentCode == null) {
            warnings.add(new PfEcrWarning(
                    null,
                    null,
                    null,
                    MISSING_ESTABLISHMENT_CODE,
                    "The company's PF registration number is not set in Statutory settings"));
        }

        List<EmployeePayRun> employeePayruns = employeePayRunRepository.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                tenantId, run.getId(), InclusionStatus.INCLUDED);
        Map<UUID, List<EmployeePayRunLine>> linesByEmployeePayrun =
                employeePayRunLineRepository.findByTenantIdAndPayrunId(tenantId, run.getId()).stream()
                        .collect(Collectors.groupingBy(EmployeePayRunLine::getEmployeePayrunId));

        List<UUID> employeeIds =
                employeePayruns.stream().map(EmployeePayRun::getEmployeeId).toList();
        Map<UUID, EmployeeStatutoryProfile> profiles = employeeIds.isEmpty()
                ? Map.of()
                : employeeStatutoryProfileRepository.findAllByTenantIdAndEmployeeIdIn(tenantId, employeeIds).stream()
                        .collect(Collectors.toMap(EmployeeStatutoryProfile::getEmployeeId, p -> p, (a, b) -> a));
        // A member who left after the run still appears in its return (AC-7).
        Map<UUID, EmployeeResponse> employees =
                employeeIds.isEmpty() ? Map.of() : employeeService.findByIdInIncludingDeleted(employeeIds);

        int daysInMonth = run.getPeriod().lengthOfMonth();
        List<PfEcrRowResponse> rows = new ArrayList<>();
        int wagesNotStored = 0;

        for (EmployeePayRun epr : employeePayruns) {
            List<EmployeePayRunLine> lines = linesByEmployeePayrun.getOrDefault(epr.getId(), List.of());
            long eeShare = wholeRupees(sumComponent(lines, "EPF_EMPLOYEE"));
            long epsShare = wholeRupees(sumComponent(lines, "EPS_EMPLOYER"));
            long erShare = wholeRupees(sumComponent(lines, "EPF_EMPLOYER"));
            boolean storedWages = epr.getEpfWage() != null;

            // A member is in the return when the run charged them PF.
            if (eeShare == 0
                    && epsShare == 0
                    && erShare == 0
                    && !(storedWages && epr.getEpfWage().signum() > 0)) {
                continue;
            }

            long epfWages;
            long epsWages;
            long edliWages;
            if (storedWages) {
                epfWages = wholeRupees(epr.getEpfWage());
                epsWages = wholeRupees(epr.getEpsWage());
                edliWages = wholeRupees(epr.getEdliWage());
            } else {
                // A run computed before V240 kept no wages: read them back from the contributions it charged.
                wagesNotStored++;
                epfWages = fromContribution(eeShare, epf.employeeRate());
                // 1,250 / 8.33% is 15,006: the contribution was rounded, so an ordinary member is held to the
                // ceiling and to EPF wages, which the portal checks. A higher-wage member keeps the worked figure.
                EmployeeStatutoryProfile wageProfile = profiles.get(epr.getEmployeeId());
                long derivedEps = fromContribution(epsShare, epf.epsRate());
                epsWages = wageProfile != null && wageProfile.isContributesEpsOnHigherWages()
                        ? derivedEps
                        : Math.min(derivedEps, Math.min(epfWages, wholeRupees(epf.wageCeiling())));
                edliWages = Math.min(epfWages, wholeRupees(epf.wageCeiling()));
            }

            EmployeeResponse emp = employees.get(epr.getEmployeeId());
            EmployeeStatutoryProfile profile = profiles.get(epr.getEmployeeId());
            String uan = cleanUan(profile != null ? profile.getUan() : null);
            String memberName = formatMemberName(emp);
            String employeeNumber = emp != null ? emp.employeeNumber() : null;
            if (uan.length() != 12) {
                warnings.add(new PfEcrWarning(
                        epr.getEmployeeId(),
                        employeeNumber,
                        memberName,
                        MISSING_UAN,
                        "Pays PF but has no valid 12-digit UAN in the statutory profile"));
            }

            rows.add(new PfEcrRowResponse(
                    epr.getEmployeeId(),
                    employeeNumber,
                    uan,
                    memberName,
                    wholeRupees(epr.getGrossEarnings()),
                    epfWages,
                    epsWages,
                    edliWages,
                    eeShare,
                    epsShare,
                    erShare,
                    ncpDays(epr.getLopDays(), daysInMonth),
                    0L));
        }

        if (wagesNotStored > 0) {
            warnings.add(new PfEcrWarning(
                    null,
                    null,
                    null,
                    WAGES_NOT_STORED,
                    wagesNotStored + " member(s) were computed before wages were stored; their wages are worked"
                            + " back from the PF charged. Recompute the run, if it is still open, to store them"));
        }

        rows.sort(Comparator.comparing(PfEcrRowResponse::memberName, String.CASE_INSENSITIVE_ORDER));

        long totalGross = rows.stream().mapToLong(PfEcrRowResponse::grossWages).sum();
        long totalEpf = rows.stream().mapToLong(PfEcrRowResponse::epfWages).sum();
        long totalEps = rows.stream().mapToLong(PfEcrRowResponse::epsWages).sum();
        long totalEdli = rows.stream().mapToLong(PfEcrRowResponse::edliWages).sum();
        long totalEe = rows.stream().mapToLong(PfEcrRowResponse::eeShare).sum();
        long totalEpsShare = rows.stream().mapToLong(PfEcrRowResponse::epsShare).sum();
        long totalEr = rows.stream().mapToLong(PfEcrRowResponse::erShare).sum();

        // A/c 02 and A/c 21 are owed on the establishment's totals whether or not the salary structure shows
        // them as lines; A/c 22 (EDLI admin) is waived.
        long adminCharges = rows.isEmpty()
                ? 0L
                : Math.max(MIN_ADMIN_CHARGES, percentOf(totalEpf, rateOr(epf.adminChargeRate(), DEFAULT_ADMIN_RATE)));
        long edliCharges = percentOf(totalEdli, rateOr(epf.edliRate(), DEFAULT_EDLI_RATE));
        long grandTotal = totalEe + totalEpsShare + totalEr + adminCharges + edliCharges;

        return new PfEcrPreviewResponse(
                run.getId(),
                run.getPeriod().toString(),
                establishmentCode,
                rows.size(),
                totalGross,
                totalEpf,
                totalEps,
                totalEdli,
                totalEe,
                totalEpsShare,
                totalEr,
                adminCharges,
                edliCharges,
                grandTotal,
                warnings,
                rows);
    }

    private static byte[] generateEcrTxt(PfEcrPreviewResponse preview) {
        List<String> missing = preview.warnings().stream()
                .filter(w -> MISSING_UAN.equals(w.warningCode()))
                .map(w -> w.employeeNumber() != null ? w.employeeNumber() : w.employeeName())
                .toList();
        if (!missing.isEmpty()) {
            throw new PfEcrNotReadyException("The EPFO portal rejects a file without a UAN for every member. Add a"
                    + " 12-digit UAN for: " + String.join(", ", missing));
        }
        StringBuilder sb = new StringBuilder();
        for (PfEcrRowResponse row : preview.rows()) {
            sb.append(row.toEcrLine()).append(CRLF);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] generateEcrXlsx(PfEcrPreviewResponse preview) {
        try (SXSSFWorkbook workbook = new SXSSFWorkbook(100);
                ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            SXSSFSheet sheet = workbook.createSheet("PF ECR Return");

            CellStyle bold = workbook.createCellStyle();
            Font font = workbook.createFont();
            font.setBold(true);
            bold.setFont(font);

            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < ECR_HEADERS.size(); i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(ECR_HEADERS.get(i));
                cell.setCellStyle(bold);
            }

            int rowIndex = 1;
            for (PfEcrRowResponse r : preview.rows()) {
                Row row = sheet.createRow(rowIndex++);
                row.createCell(0).setCellValue(r.uan());
                row.createCell(1).setCellValue(r.memberName());
                long[] numbers = {
                    r.grossWages(),
                    r.epfWages(),
                    r.epsWages(),
                    r.edliWages(),
                    r.eeShare(),
                    r.epsShare(),
                    r.erShare(),
                    r.ncpDays(),
                    r.refundOfAdvances()
                };
                for (int i = 0; i < numbers.length; i++) {
                    row.createCell(i + 2).setCellValue(numbers[i]);
                }
            }

            Row totalRow = sheet.createRow(rowIndex);
            Cell totalLabel = totalRow.createCell(1);
            totalLabel.setCellValue("Total");
            totalLabel.setCellStyle(bold);
            long[] totals = totals(preview);
            for (int i = 0; i < totals.length; i++) {
                totalRow.createCell(i + 2).setCellValue(totals[i]);
            }

            workbook.write(baos);
            workbook.dispose();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to generate PF ECR Excel workbook", e);
        }
    }

    private static byte[] generateEcrCsv(PfEcrPreviewResponse preview) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
                Writer writer = new BufferedWriter(new OutputStreamWriter(baos, StandardCharsets.UTF_8))) {
            writer.write(BYTE_ORDER_MARK);
            writeCsvLine(writer, ECR_HEADERS);
            for (PfEcrRowResponse r : preview.rows()) {
                writeCsvLine(
                        writer,
                        List.of(
                                r.uan(),
                                r.memberName(),
                                String.valueOf(r.grossWages()),
                                String.valueOf(r.epfWages()),
                                String.valueOf(r.epsWages()),
                                String.valueOf(r.edliWages()),
                                String.valueOf(r.eeShare()),
                                String.valueOf(r.epsShare()),
                                String.valueOf(r.erShare()),
                                String.valueOf(r.ncpDays()),
                                String.valueOf(r.refundOfAdvances())));
            }
            List<String> totalLine = new ArrayList<>(List.of("", "Total"));
            for (long t : totals(preview)) {
                totalLine.add(String.valueOf(t));
            }
            writeCsvLine(writer, totalLine);
            writer.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to generate PF ECR CSV report", e);
        }
    }

    /** Column totals for columns 3 to 11, NCP days and refunds included. */
    private static long[] totals(PfEcrPreviewResponse preview) {
        long ncp = preview.rows().stream().mapToLong(PfEcrRowResponse::ncpDays).sum();
        long refunds = preview.rows().stream()
                .mapToLong(PfEcrRowResponse::refundOfAdvances)
                .sum();
        return new long[] {
            preview.totalGrossWages(),
            preview.totalEpfWages(),
            preview.totalEpsWages(),
            preview.totalEdliWages(),
            preview.totalEeShare(),
            preview.totalEpsShare(),
            preview.totalErShare(),
            ncp,
            refunds
        };
    }

    private static void writeCsvLine(Writer writer, List<String> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                writer.write(',');
            }
            writer.write(escapeCsv(values.get(i)));
        }
        writer.write(CRLF);
    }

    private static String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        String safe = neutraliseFormula(value);
        boolean quote =
                safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0 || safe.indexOf('\n') >= 0 || safe.indexOf('\r') >= 0;
        return quote ? '"' + safe.replace("\"", "\"\"") + '"' : safe;
    }

    private static String neutraliseFormula(String value) {
        if (value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            return "'" + value;
        }
        return value;
    }

    /** The PF registration number with only letters and digits, or null when it is not set. */
    private static String establishmentCode(EpfSettingResponse epf) {
        if (epf == null || epf.registrationNumber() == null) {
            return null;
        }
        String code = epf.registrationNumber().replaceAll("[^A-Za-z0-9]", "");
        return code.isEmpty() ? null : code;
    }

    /** Whole unpaid days only: a half day of loss of pay is not a non-contributing day (founder 2026-11-30). */
    static int ncpDays(BigDecimal lopDays, int daysInMonth) {
        if (lopDays == null || lopDays.signum() <= 0) {
            return 0;
        }
        return Math.min(lopDays.setScale(0, RoundingMode.FLOOR).intValue(), daysInMonth);
    }

    private static long fromContribution(long contribution, BigDecimal ratePercent) {
        if (contribution <= 0 || ratePercent == null || ratePercent.signum() <= 0) {
            return 0L;
        }
        return BigDecimal.valueOf(contribution)
                .multiply(HUNDRED)
                .divide(ratePercent, 0, RoundingMode.HALF_UP)
                .longValue();
    }

    private static long percentOf(long amount, BigDecimal ratePercent) {
        return BigDecimal.valueOf(amount)
                .multiply(ratePercent)
                .divide(HUNDRED, 0, RoundingMode.HALF_UP)
                .longValue();
    }

    private static BigDecimal rateOr(BigDecimal rate, BigDecimal fallback) {
        return rate != null ? rate : fallback;
    }

    private static long wholeRupees(BigDecimal amount) {
        return amount == null ? 0L : amount.setScale(0, RoundingMode.HALF_UP).longValue();
    }

    private static String cleanUan(String uan) {
        return uan == null ? "" : uan.replaceAll("[^0-9]", "");
    }

    /** Upper case, letters, digits and single spaces only, at most 80 characters (EPFO name rule). */
    static String formatMemberName(EmployeeResponse emp) {
        if (emp == null) {
            return "UNKNOWN";
        }
        String first = emp.firstName() != null ? emp.firstName().trim() : "";
        String last = emp.lastName() != null ? emp.lastName().trim() : "";
        String full = (first + " " + last)
                .toUpperCase(java.util.Locale.ROOT)
                .replaceAll("[^A-Z0-9 ]", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (full.isEmpty()) {
            full = emp.employeeNumber() != null && !emp.employeeNumber().isBlank()
                    ? emp.employeeNumber().trim().toUpperCase(java.util.Locale.ROOT)
                    : "UNKNOWN";
        }
        return full.length() > 80 ? full.substring(0, 80) : full;
    }

    private static BigDecimal sumComponent(List<EmployeePayRunLine> lines, String componentCode) {
        BigDecimal sum = BigDecimal.ZERO;
        for (EmployeePayRunLine line : lines) {
            if (componentCode.equals(line.getComponentCode()) && line.getAmount() != null) {
                sum = sum.add(line.getAmount());
            }
        }
        return sum;
    }
}
