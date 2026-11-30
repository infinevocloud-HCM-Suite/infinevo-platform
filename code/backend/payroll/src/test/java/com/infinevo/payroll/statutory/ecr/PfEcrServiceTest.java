package com.infinevo.payroll.statutory.ecr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.payroll.payrun.EmployeePayRun;
import com.infinevo.payroll.payrun.EmployeePayRunLine;
import com.infinevo.payroll.payrun.EmployeePayRunLineRepository;
import com.infinevo.payroll.payrun.EmployeePayRunRepository;
import com.infinevo.payroll.payrun.InclusionStatus;
import com.infinevo.payroll.payrun.PayFigureNotComputedException;
import com.infinevo.payroll.payrun.PayRun;
import com.infinevo.payroll.payrun.PayRunRepository;
import com.infinevo.payroll.payrun.PayRunStatus;
import com.infinevo.payroll.payrun.PayRunType;
import com.infinevo.payroll.salary.EmployeeStatutoryProfile;
import com.infinevo.payroll.salary.EmployeeStatutoryProfileRepository;
import com.infinevo.payroll.statutory.settings.EpfSettingResponse;
import com.infinevo.payroll.statutory.settings.StatutorySettingsService;
import com.infinevo.shared.tenant.TenantContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PfEcrServiceTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID PAYRUN_ID = UUID.randomUUID();

    @Mock
    private PayRunRepository payRunRepository;

    @Mock
    private EmployeePayRunRepository employeePayRunRepository;

    @Mock
    private EmployeePayRunLineRepository employeePayRunLineRepository;

    @Mock
    private EmployeeStatutoryProfileRepository employeeStatutoryProfileRepository;

    @Mock
    private EmployeeService employeeService;

    @Mock
    private StatutorySettingsService statutorySettingsService;

    private PfEcrServiceImpl service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
        service = new PfEcrServiceImpl(
                payRunRepository,
                employeePayRunRepository,
                employeePayRunLineRepository,
                employeeStatutoryProfileRepository,
                employeeService,
                statutorySettingsService);
        EpfSettingResponse epf = epfSetting("DLCPM1234567000");
        when(statutorySettingsService.epf(TENANT_ID)).thenReturn(epf);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("AC-1: ECR preview calculates all 11 columns, senior EPS zeroing, and challan accounts")
    void preview_happyPath_calculatesAll11ColumnsAndChallanSummary() {
        PayRun run = createRun(PAYRUN_ID, PayRunStatus.COMPUTED, PayRunType.REGULAR, YearMonth.of(2026, 10));
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        UUID emp1Id = UUID.randomUUID();
        UUID emp2Id = UUID.randomUUID();
        UUID emp3Id = UUID.randomUUID();

        UUID epr1Id = UUID.randomUUID();
        UUID epr2Id = UUID.randomUUID();
        UUID epr3Id = UUID.randomUUID();

        // Emp 1: Asha Rao (capped)
        EmployeePayRun epr1 = mock(EmployeePayRun.class);
        when(epr1.getId()).thenReturn(epr1Id);
        when(epr1.getEmployeeId()).thenReturn(emp1Id);
        when(epr1.getGrossEarnings()).thenReturn(new BigDecimal("65000.0000"));
        when(epr1.getEpfWage()).thenReturn(new BigDecimal("15000.0000"));
        when(epr1.getEpsWage()).thenReturn(new BigDecimal("15000.0000"));
        when(epr1.getEdliWage()).thenReturn(new BigDecimal("15000.0000"));
        when(epr1.getLopDays()).thenReturn(BigDecimal.ZERO);

        // Emp 2: Bob Smith (under cap, 2 LOP days)
        EmployeePayRun epr2 = mock(EmployeePayRun.class);
        when(epr2.getId()).thenReturn(epr2Id);
        when(epr2.getEmployeeId()).thenReturn(emp2Id);
        when(epr2.getGrossEarnings()).thenReturn(new BigDecimal("14000.0000"));
        when(epr2.getEpfWage()).thenReturn(new BigDecimal("14000.0000"));
        when(epr2.getEpsWage()).thenReturn(new BigDecimal("14000.0000"));
        when(epr2.getEdliWage()).thenReturn(new BigDecimal("14000.0000"));
        when(epr2.getLopDays()).thenReturn(new BigDecimal("2.00"));

        // Emp 3: Ramesh Patel (age 59 senior, EPS is 0)
        EmployeePayRun epr3 = mock(EmployeePayRun.class);
        when(epr3.getId()).thenReturn(epr3Id);
        when(epr3.getEmployeeId()).thenReturn(emp3Id);
        when(epr3.getGrossEarnings()).thenReturn(new BigDecimal("50000.0000"));
        when(epr3.getEpfWage()).thenReturn(new BigDecimal("15000.0000"));
        when(epr3.getEpsWage()).thenReturn(BigDecimal.ZERO);
        when(epr3.getEdliWage()).thenReturn(new BigDecimal("15000.0000"));
        when(epr3.getLopDays()).thenReturn(BigDecimal.ZERO);

        when(employeePayRunRepository.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        TENANT_ID, PAYRUN_ID, InclusionStatus.INCLUDED))
                .thenReturn(List.of(epr1, epr2, epr3));

        EmployeePayRunLine l1Ee = createLine(epr1Id, "EPF_EMPLOYEE", new BigDecimal("1800.00"));
        EmployeePayRunLine l1Eps = createLine(epr1Id, "EPS_EMPLOYER", new BigDecimal("1250.00"));
        EmployeePayRunLine l1Er = createLine(epr1Id, "EPF_EMPLOYER", new BigDecimal("550.00"));

        EmployeePayRunLine l2Ee = createLine(epr2Id, "EPF_EMPLOYEE", new BigDecimal("1680.00"));
        EmployeePayRunLine l2Eps = createLine(epr2Id, "EPS_EMPLOYER", new BigDecimal("1166.00"));
        EmployeePayRunLine l2Er = createLine(epr2Id, "EPF_EMPLOYER", new BigDecimal("514.00"));

        EmployeePayRunLine l3Ee = createLine(epr3Id, "EPF_EMPLOYEE", new BigDecimal("1800.00"));
        EmployeePayRunLine l3Er = createLine(epr3Id, "EPF_EMPLOYER", new BigDecimal("1800.00"));

        when(employeePayRunLineRepository.findByTenantIdAndPayrunId(TENANT_ID, PAYRUN_ID))
                .thenReturn(List.of(l1Ee, l1Eps, l1Er, l2Ee, l2Eps, l2Er, l3Ee, l3Er));

        EmployeeStatutoryProfile p1 = createProfile(emp1Id, "100123456789", true, true);
        EmployeeStatutoryProfile p2 = createProfile(emp2Id, "100123456790", true, true);
        EmployeeStatutoryProfile p3 = createProfile(emp3Id, "100123456791", true, true);
        when(employeeStatutoryProfileRepository.findAllByTenantIdAndEmployeeIdIn(
                        TENANT_ID, List.of(emp1Id, emp2Id, emp3Id)))
                .thenReturn(List.of(p1, p2, p3));

        EmployeeResponse emp1 = createEmployee(emp1Id, "EMP-001", "Asha", "Rao");
        EmployeeResponse emp2 = createEmployee(emp2Id, "EMP-002", "Bob", "Smith");
        EmployeeResponse emp3 = createEmployee(emp3Id, "EMP-003", "Ramesh", "Patel");
        when(employeeService.findByIdInIncludingDeleted(anyList()))
                .thenReturn(Map.of(emp1Id, emp1, emp2Id, emp2, emp3Id, emp3));

        PfEcrPreviewResponse preview = service.getEcrPreview(PAYRUN_ID);

        assertThat(preview).isNotNull();
        assertThat(preview.establishmentCode()).isEqualTo("DLCPM1234567000");
        assertThat(preview.totalMembers()).isEqualTo(3);
        assertThat(preview.warnings()).isEmpty();
        assertThat(preview.rows()).hasSize(3);

        // Verify sorted rows: Asha Rao, Bob Smith, Ramesh Patel
        PfEcrRowResponse r1 = preview.rows().get(0);
        assertThat(r1.memberName()).isEqualTo("ASHA RAO");
        assertThat(r1.uan()).isEqualTo("100123456789");
        assertThat(r1.grossWages()).isEqualTo(65000L);
        assertThat(r1.epfWages()).isEqualTo(15000L);
        assertThat(r1.epsWages()).isEqualTo(15000L);
        assertThat(r1.edliWages()).isEqualTo(15000L);
        assertThat(r1.eeShare()).isEqualTo(1800L);
        assertThat(r1.epsShare()).isEqualTo(1250L);
        assertThat(r1.erShare()).isEqualTo(550L);
        assertThat(r1.ncpDays()).isEqualTo(0);
        assertThat(r1.toEcrLine())
                .isEqualTo("100123456789#~#ASHA RAO#~#65000#~#15000#~#15000#~#15000#~#1800#~#1250#~#550#~#0#~#0");

        PfEcrRowResponse r2 = preview.rows().get(1);
        assertThat(r2.memberName()).isEqualTo("BOB SMITH");
        assertThat(r2.ncpDays()).isEqualTo(2);
        assertThat(r2.toEcrLine())
                .isEqualTo("100123456790#~#BOB SMITH#~#14000#~#14000#~#14000#~#14000#~#1680#~#1166#~#514#~#2#~#0");

        PfEcrRowResponse r3 = preview.rows().get(2);
        assertThat(r3.memberName()).isEqualTo("RAMESH PATEL");
        assertThat(r3.epsWages()).isEqualTo(0L);
        assertThat(r3.epsShare()).isEqualTo(0L);
        assertThat(r3.erShare()).isEqualTo(1800L); // Col 9 = Col 7 because Col 8 is 0
        assertThat(r3.toEcrLine())
                .isEqualTo("100123456791#~#RAMESH PATEL#~#50000#~#15000#~#0#~#15000#~#1800#~#0#~#1800#~#0#~#0");

        // Verify totals
        assertThat(preview.totalGrossWages()).isEqualTo(129000L);
        assertThat(preview.totalEpfWages()).isEqualTo(44000L);
        assertThat(preview.totalEpsWages()).isEqualTo(29000L);
        assertThat(preview.totalEdliWages()).isEqualTo(44000L);
        assertThat(preview.totalEeShare()).isEqualTo(5280L);
        assertThat(preview.totalEpsShare()).isEqualTo(2416L);
        assertThat(preview.totalErShare()).isEqualTo(2864L);
        // A/c 02: 0.50% of 44,000 is 220, under the 500 rupee minimum. A/c 21: 0.50% of 44,000.
        assertThat(preview.totalAdminCharges()).isEqualTo(500L);
        assertThat(preview.totalEdliCharges()).isEqualTo(220L);
        assertThat(preview.grandTotalChallan()).isEqualTo(5280L + 2416L + 2864L + 500L + 220L);
    }

    @Test
    @DisplayName("AC-2: export TXT returns lines delimited with #~# and CRLF")
    void export_txt_generatesExactDelimiterAndCrlf() {
        PayRun run = createRun(PAYRUN_ID, PayRunStatus.COMPUTED, PayRunType.REGULAR, YearMonth.of(2026, 10));
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        UUID empId = UUID.randomUUID();
        UUID eprId = UUID.randomUUID();
        EmployeePayRun epr = mock(EmployeePayRun.class);
        when(epr.getId()).thenReturn(eprId);
        when(epr.getEmployeeId()).thenReturn(empId);
        when(epr.getGrossEarnings()).thenReturn(new BigDecimal("30000.00"));
        when(epr.getEpfWage()).thenReturn(new BigDecimal("15000.00"));
        when(epr.getEpsWage()).thenReturn(new BigDecimal("15000.00"));
        when(epr.getEdliWage()).thenReturn(new BigDecimal("15000.00"));

        when(employeePayRunRepository.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        TENANT_ID, PAYRUN_ID, InclusionStatus.INCLUDED))
                .thenReturn(List.of(epr));

        EmployeePayRunLine lEe = createLine(eprId, "EPF_EMPLOYEE", new BigDecimal("1800.00"));
        EmployeePayRunLine lEps = createLine(eprId, "EPS_EMPLOYER", new BigDecimal("1250.00"));
        EmployeePayRunLine lEr = createLine(eprId, "EPF_EMPLOYER", new BigDecimal("550.00"));
        when(employeePayRunLineRepository.findByTenantIdAndPayrunId(TENANT_ID, PAYRUN_ID))
                .thenReturn(List.of(lEe, lEps, lEr));

        EmployeeStatutoryProfile profile = createProfile(empId, "123456789012", true, true);
        when(employeeStatutoryProfileRepository.findAllByTenantIdAndEmployeeIdIn(TENANT_ID, List.of(empId)))
                .thenReturn(List.of(profile));

        EmployeeResponse emp = createEmployee(empId, "EMP-100", "Kiran", "Kumar");
        when(employeeService.findByIdInIncludingDeleted(anyList())).thenReturn(Map.of(empId, emp));

        PfEcrFile file = service.exportEcrFile(PAYRUN_ID, PfEcrFormat.TXT);

        assertThat(file.filename()).isEqualTo("ECR_DLCPM1234567000_2026_10.txt");
        String content = new String(file.content(), StandardCharsets.UTF_8);
        assertThat(content)
                .isEqualTo(
                        "123456789012#~#KIRAN KUMAR#~#30000#~#15000#~#15000#~#15000#~#1800#~#1250#~#550#~#0#~#0\r\n");
    }

    @Test
    @DisplayName("AC-4: export XLSX generates numeric cells for amounts and string for UAN")
    void export_xlsx_generatesNumericCells() throws IOException {
        PayRun run = createRun(PAYRUN_ID, PayRunStatus.PAID, PayRunType.REGULAR, YearMonth.of(2026, 10));
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        UUID empId = UUID.randomUUID();
        UUID eprId = UUID.randomUUID();
        EmployeePayRun epr = mock(EmployeePayRun.class);
        when(epr.getId()).thenReturn(eprId);
        when(epr.getEmployeeId()).thenReturn(empId);
        when(epr.getGrossEarnings()).thenReturn(new BigDecimal("20000.00"));
        when(epr.getEpfWage()).thenReturn(new BigDecimal("15000.00"));
        when(epr.getEpsWage()).thenReturn(new BigDecimal("15000.00"));
        when(epr.getEdliWage()).thenReturn(new BigDecimal("15000.00"));

        when(employeePayRunRepository.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        TENANT_ID, PAYRUN_ID, InclusionStatus.INCLUDED))
                .thenReturn(List.of(epr));

        EmployeePayRunLine lEe = createLine(eprId, "EPF_EMPLOYEE", new BigDecimal("1800.00"));
        when(employeePayRunLineRepository.findByTenantIdAndPayrunId(TENANT_ID, PAYRUN_ID))
                .thenReturn(List.of(lEe));

        EmployeeStatutoryProfile profile = createProfile(empId, "999888777666", true, true);
        when(employeeStatutoryProfileRepository.findAllByTenantIdAndEmployeeIdIn(TENANT_ID, List.of(empId)))
                .thenReturn(List.of(profile));

        EmployeeResponse emp = createEmployee(empId, "EMP-200", "Sunita", "Devi");
        when(employeeService.findByIdInIncludingDeleted(anyList())).thenReturn(Map.of(empId, emp));

        PfEcrFile file = service.exportEcrFile(PAYRUN_ID, PfEcrFormat.XLSX);

        assertThat(file.filename()).endsWith(".xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(file.content()))) {
            XSSFSheet sheet = workbook.getSheet("PF ECR Return");
            assertThat(sheet).isNotNull();

            Row header = sheet.getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("UAN");
            assertThat(header.getCell(1).getStringCellValue()).isEqualTo("Member Name");

            Row dataRow = sheet.getRow(1);
            assertThat(dataRow.getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(dataRow.getCell(0).getStringCellValue()).isEqualTo("999888777666");
            assertThat(dataRow.getCell(1).getStringCellValue()).isEqualTo("SUNITA DEVI");

            // Numeric cells
            assertThat(dataRow.getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(dataRow.getCell(2).getNumericCellValue()).isEqualTo(20000.0);
            assertThat(dataRow.getCell(3).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(dataRow.getCell(3).getNumericCellValue()).isEqualTo(15000.0);
        }
    }

    @Test
    @DisplayName("AC-5: flags warning when employee has missing or invalid UAN")
    void preview_flagsMissingUanWarning() {
        PayRun run = createRun(PAYRUN_ID, PayRunStatus.COMPUTED, PayRunType.REGULAR, YearMonth.of(2026, 10));
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        UUID empId = UUID.randomUUID();
        UUID eprId = UUID.randomUUID();
        EmployeePayRun epr = mock(EmployeePayRun.class);
        when(epr.getId()).thenReturn(eprId);
        when(epr.getEmployeeId()).thenReturn(empId);
        when(epr.getGrossEarnings()).thenReturn(new BigDecimal("25000.00"));
        when(epr.getEpfWage()).thenReturn(new BigDecimal("15000.00"));

        when(employeePayRunRepository.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        TENANT_ID, PAYRUN_ID, InclusionStatus.INCLUDED))
                .thenReturn(List.of(epr));

        EmployeePayRunLine lEe = createLine(eprId, "EPF_EMPLOYEE", new BigDecimal("1800.00"));
        when(employeePayRunLineRepository.findByTenantIdAndPayrunId(TENANT_ID, PAYRUN_ID))
                .thenReturn(List.of(lEe));

        // Profile with null UAN
        EmployeeStatutoryProfile profile = createProfile(empId, null, true, true);
        when(employeeStatutoryProfileRepository.findAllByTenantIdAndEmployeeIdIn(TENANT_ID, List.of(empId)))
                .thenReturn(List.of(profile));

        EmployeeResponse emp = createEmployee(empId, "EMP-300", "Vikram", "Singh");
        when(employeeService.findByIdInIncludingDeleted(anyList())).thenReturn(Map.of(empId, emp));

        PfEcrPreviewResponse preview = service.getEcrPreview(PAYRUN_ID);

        assertThat(preview.warnings()).hasSize(1);
        assertThat(preview.warnings().get(0).warningCode()).isEqualTo("MISSING_UAN");
        assertThat(preview.warnings().get(0).employeeNumber()).isEqualTo("EMP-300");
    }

    @Test
    @DisplayName("AC-6: off-cycle pay runs throw IllegalArgumentException (400)")
    void export_offCycleRun_throwsIllegalArgumentException() {
        PayRun run = mock(PayRun.class);
        when(run.getStatus()).thenReturn(PayRunStatus.COMPUTED);
        when(run.getRunType()).thenReturn(PayRunType.OFF_CYCLE);
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> service.exportEcrFile(PAYRUN_ID, PfEcrFormat.TXT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Statutory ECR returns apply only to regular pay runs");
    }

    @Test
    @DisplayName("Pay run in DRAFT status throws PayFigureNotComputedException (409)")
    void export_draftRun_throwsPayFigureNotComputedException() {
        PayRun run = mock(PayRun.class);
        when(run.getStatus()).thenReturn(PayRunStatus.DRAFT);
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        assertThatThrownBy(() -> service.getEcrPreview(PAYRUN_ID)).isInstanceOf(PayFigureNotComputedException.class);
    }

    @Test
    @DisplayName("Founder 2026-11-30: the .txt is refused while a PF member has no valid UAN; the CSV still downloads")
    void export_txt_refusedWhenUanMissing() {
        oneMember("25000.00", "15000.00", "15000.00", "15000.00", null, null, "1800.00", "1250.00", "550.00");

        assertThatThrownBy(() -> service.exportEcrFile(PAYRUN_ID, PfEcrFormat.TXT))
                .isInstanceOf(PfEcrNotReadyException.class)
                .hasMessageContaining("EMP-1");
        assertThat(service.exportEcrFile(PAYRUN_ID, PfEcrFormat.CSV).filename()).endsWith(".csv");
    }

    @Test
    @DisplayName("Founder 2026-11-30: NCP days round down, so 1.5 LOP days is 1 and 0.5 is 0")
    void ncpDays_roundDown() {
        assertThat(PfEcrServiceImpl.ncpDays(new BigDecimal("1.5"), 31)).isEqualTo(1);
        assertThat(PfEcrServiceImpl.ncpDays(new BigDecimal("0.5"), 31)).isZero();
        assertThat(PfEcrServiceImpl.ncpDays(new BigDecimal("31"), 30)).isEqualTo(30);
        assertThat(PfEcrServiceImpl.ncpDays(null, 30)).isZero();

        oneMember(
                "14000.00", "14000.00", "14000.00", "14000.00", "1.50", "100123456789", "1680.00", "1166.00", "514.00");
        assertThat(service.getEcrPreview(PAYRUN_ID).rows().get(0).ncpDays()).isEqualTo(1);
    }

    @Test
    @DisplayName("ER share is the employer PF the run paid, not EE minus EPS (employee on full basic, employer capped)")
    void erShare_isWhatTheRunPaid() {
        // Employee 12% on 65,000 = 7,800; employer 12% on 15,000 = 1,800, of which EPS 1,250 and ER 550.
        oneMember("65000.00", "65000.00", "15000.00", "15000.00", "0", "100123456789", "7800.00", "1250.00", "550.00");

        PfEcrRowResponse row = service.getEcrPreview(PAYRUN_ID).rows().get(0);
        assertThat(row.epfWages()).isEqualTo(65000L);
        assertThat(row.eeShare()).isEqualTo(7800L);
        assertThat(row.erShare()).isEqualTo(550L);
    }

    @Test
    @DisplayName("Founder 2026-11-30: a higher-wage EPS member's pension is filed as paid, uncapped")
    void higherWageEps_asPaid() {
        oneMember("40000.00", "40000.00", "40000.00", "15000.00", "0", "100123456789", "4800.00", "3332.00", "1468.00");

        assertThat(service.getEcrPreview(PAYRUN_ID).rows().get(0).toEcrLine())
                .isEqualTo("100123456789#~#ASHA RAO#~#40000#~#40000#~#40000#~#15000#~#4800#~#3332#~#1468#~#0#~#0");
    }

    @Test
    @DisplayName("A run computed before V240 has no stored wages: they come from the PF charged, with a warning")
    void wagesNotStored_derivedWithWarning() {
        oneMember("30000.00", null, null, null, "0", "100123456789", "1800.00", "1250.00", "550.00");

        PfEcrPreviewResponse preview = service.getEcrPreview(PAYRUN_ID);
        PfEcrRowResponse row = preview.rows().get(0);
        assertThat(row.epfWages()).isEqualTo(15000L);
        // 1,250 / 8.33% is 15,006: held to the ceiling and to EPF wages, which the portal checks
        assertThat(row.epsWages()).isEqualTo(15000L);
        assertThat(row.edliWages()).isEqualTo(15000L);
        assertThat(preview.warnings()).extracting(PfEcrWarning::warningCode).containsExactly("WAGES_NOT_STORED");
    }

    @Test
    @DisplayName("A member the run charged no PF is not in the return")
    void noPfLine_notInReturn() {
        oneMember("30000.00", null, null, null, "0", "100123456789", null, null, null);

        PfEcrPreviewResponse preview = service.getEcrPreview(PAYRUN_ID);
        assertThat(preview.rows()).isEmpty();
        assertThat(preview.totalAdminCharges()).isZero();
    }

    @Test
    @DisplayName("No PF registration number: a warning, and the file is named by period alone")
    void missingEstablishmentCode_warnsAndNamesByPeriod() {
        EpfSettingResponse epf = epfSetting(" ");
        when(statutorySettingsService.epf(TENANT_ID)).thenReturn(epf);
        oneMember("30000.00", "15000.00", "15000.00", "15000.00", "0", "100123456789", "1800.00", "1250.00", "550.00");

        assertThat(service.getEcrPreview(PAYRUN_ID).warnings())
                .extracting(PfEcrWarning::warningCode)
                .containsExactly("MISSING_ESTABLISHMENT_CODE");
        assertThat(service.exportEcrFile(PAYRUN_ID, PfEcrFormat.TXT).filename()).isEqualTo("ECR_2026_10.txt");
    }

    /** One member, Asha Rao (EMP-1), in a computed October 2026 run; a null amount means no such line. */
    private void oneMember(
            String gross,
            String epfWage,
            String epsWage,
            String edliWage,
            String lopDays,
            String uan,
            String ee,
            String eps,
            String er) {
        PayRun run = createRun(PAYRUN_ID, PayRunStatus.COMPUTED, PayRunType.REGULAR, YearMonth.of(2026, 10));
        when(payRunRepository.findByIdAndTenantId(PAYRUN_ID, TENANT_ID)).thenReturn(Optional.of(run));
        UUID empId = UUID.randomUUID();
        UUID eprId = UUID.randomUUID();
        EmployeePayRun epr = mock(EmployeePayRun.class);
        when(epr.getId()).thenReturn(eprId);
        when(epr.getEmployeeId()).thenReturn(empId);
        when(epr.getGrossEarnings()).thenReturn(new BigDecimal(gross));
        when(epr.getEpfWage()).thenReturn(decimalOrNull(epfWage));
        when(epr.getEpsWage()).thenReturn(decimalOrNull(epsWage));
        when(epr.getEdliWage()).thenReturn(decimalOrNull(edliWage));
        when(epr.getLopDays()).thenReturn(decimalOrNull(lopDays));
        when(employeePayRunRepository.findAllByTenantIdAndPayrunIdAndInclusionStatus(
                        TENANT_ID, PAYRUN_ID, InclusionStatus.INCLUDED))
                .thenReturn(List.of(epr));
        List<EmployeePayRunLine> lines = new ArrayList<>();
        if (ee != null) {
            lines.add(createLine(eprId, "EPF_EMPLOYEE", new BigDecimal(ee)));
        }
        if (eps != null) {
            lines.add(createLine(eprId, "EPS_EMPLOYER", new BigDecimal(eps)));
        }
        if (er != null) {
            lines.add(createLine(eprId, "EPF_EMPLOYER", new BigDecimal(er)));
        }
        when(employeePayRunLineRepository.findByTenantIdAndPayrunId(TENANT_ID, PAYRUN_ID))
                .thenReturn(lines);
        EmployeeStatutoryProfile profile = createProfile(empId, uan, true, true);
        when(employeeStatutoryProfileRepository.findAllByTenantIdAndEmployeeIdIn(TENANT_ID, List.of(empId)))
                .thenReturn(List.of(profile));
        EmployeeResponse emp = createEmployee(empId, "EMP-1", "Asha", "Rao");
        when(employeeService.findByIdInIncludingDeleted(anyList())).thenReturn(Map.of(empId, emp));
    }

    private static BigDecimal decimalOrNull(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private static EpfSettingResponse epfSetting(String registrationNumber) {
        EpfSettingResponse epf = mock(EpfSettingResponse.class);
        when(epf.registrationNumber()).thenReturn(registrationNumber);
        when(epf.employeeRate()).thenReturn(new BigDecimal("12.00"));
        when(epf.epsRate()).thenReturn(new BigDecimal("8.33"));
        when(epf.edliRate()).thenReturn(new BigDecimal("0.50"));
        when(epf.adminChargeRate()).thenReturn(new BigDecimal("0.50"));
        when(epf.wageCeiling()).thenReturn(new BigDecimal("15000.00"));
        return epf;
    }

    private static PayRun createRun(UUID id, PayRunStatus status, PayRunType runType, YearMonth period) {
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(id);
        when(run.getStatus()).thenReturn(status);
        when(run.getRunType()).thenReturn(runType);
        when(run.getPeriod()).thenReturn(period);
        when(run.getPeriodStart()).thenReturn(period.atDay(1));
        return run;
    }

    private static EmployeePayRunLine createLine(UUID employeePayrunId, String componentCode, BigDecimal amount) {
        EmployeePayRunLine line = mock(EmployeePayRunLine.class);
        when(line.getEmployeePayrunId()).thenReturn(employeePayrunId);
        when(line.getComponentCode()).thenReturn(componentCode);
        when(line.getAmount()).thenReturn(amount);
        return line;
    }

    private static EmployeeStatutoryProfile createProfile(
            UUID empId, String uan, boolean eligiblePf, boolean eligibleEps) {
        EmployeeStatutoryProfile p = mock(EmployeeStatutoryProfile.class);
        when(p.getEmployeeId()).thenReturn(empId);
        when(p.getUan()).thenReturn(uan);
        when(p.isEligibleForPf()).thenReturn(eligiblePf);
        when(p.isEligibleForEps()).thenReturn(eligibleEps);
        return p;
    }

    private static EmployeeResponse createEmployee(UUID empId, String empNo, String first, String last) {
        EmployeeResponse emp = mock(EmployeeResponse.class);
        when(emp.id()).thenReturn(empId);
        when(emp.employeeNumber()).thenReturn(empNo);
        when(emp.firstName()).thenReturn(first);
        when(emp.lastName()).thenReturn(last);
        return emp;
    }
}
