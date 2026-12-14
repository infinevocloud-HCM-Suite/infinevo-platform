package com.infinevo.payroll.payrun;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.infinevo.payroll.schedule.NoPayScheduleException;
import com.infinevo.shared.authz.AuthzExceptionHandler;
import com.infinevo.shared.authz.PermissionDeniedException;
import com.infinevo.shared.authz.PermissionService;
import com.infinevo.shared.authz.RequiresActionAspect;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * W-29.1 §7 — the controller behind the real {@link RequiresActionAspect}: {@code payroll.run.read}
 * alone gets {@code 403} on create, lock and cancel and never reaches the service; the error mapping
 * of §4 ({@code 201}, {@code 409}, {@code 400}). The service is mocked — the data paths are the other
 * ITs'. {@code TaxDeclarationControllerTest}'s shape.
 */
class PayRunGuardIT {

    private static final String READ = "payroll.run.read";
    private static final String VIEW_AMOUNTS = "payroll.run.view_amounts";
    private static final String EXECUTE = "payroll.run.execute";

    private PayRunService payRunService;
    private com.infinevo.payroll.payrun.bankfile.BankFileService bankFileService;
    private PermissionService permissionService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        payRunService = mock(PayRunService.class);
        bankFileService = mock(com.infinevo.payroll.payrun.bankfile.BankFileService.class);
        permissionService = mock(PermissionService.class);
        doAnswer(invocation -> {
                    String action = invocation.getArgument(0);
                    if (!permissionService.holds(action)) {
                        throw new PermissionDeniedException(action);
                    }
                    return null;
                })
                .when(permissionService)
                .require(any());

        AspectJProxyFactory factory =
                new AspectJProxyFactory(new PayRunController(payRunService, bankFileService, permissionService));
        factory.setProxyTargetClass(true);
        factory.addAspect(new RequiresActionAspect(permissionService));
        PayRunController controller = factory.getProxy();

        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new AuthzExceptionHandler())
                .setMessageConverters(
                        new ByteArrayHttpMessageConverter(), new MappingJackson2HttpMessageConverter(objectMapper))
                .build();
    }

    @Test
    @DisplayName("payroll.run.read alone: 403 on create, lock and cancel; the service is never called")
    void readOnlyCannotExecute() throws Exception {
        given(permissionService.holds(READ)).willReturn(true);
        given(permissionService.holds(VIEW_AMOUNTS)).willReturn(true);
        given(permissionService.holds(EXECUTE)).willReturn(false);
        UUID id = UUID.randomUUID();

        mvc.perform(post("/api/v1/payroll/payruns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":\"2026-04\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(post("/api/v1/payroll/payruns/{id}/lock", id)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/payroll/payruns/{id}/cancel", id)).andExpect(status().isForbidden());

        verify(payRunService, never()).create(any());
        verify(payRunService, never()).lock(any());
        verify(payRunService, never()).cancel(any());
    }

    @Test
    @DisplayName("payroll.run.read reaches GET; without it GET is 403")
    void readGuardsGet() throws Exception {
        UUID id = UUID.randomUUID();
        given(payRunService.get(id)).willReturn(sample(id));

        given(permissionService.holds(READ)).willReturn(false);
        mvc.perform(get("/api/v1/payroll/payruns/{id}", id)).andExpect(status().isForbidden());

        given(permissionService.holds(READ)).willReturn(true);
        mvc.perform(get("/api/v1/payroll/payruns/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200))
                .andExpect(jsonPath("$.data.period").value("2026-04"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"));
    }

    @Test
    @DisplayName("payroll.run.execute: create is 201; a duplicate or missing schedule is 409; a bad period is 400")
    void executeCreatesAndMapsErrors() throws Exception {
        given(permissionService.holds(EXECUTE)).willReturn(true);
        given(payRunService.create(YearMonth.of(2026, 4))).willReturn(sample(UUID.randomUUID()));
        given(payRunService.create(YearMonth.of(2026, 5)))
                .willThrow(new DuplicatePayRunException(YearMonth.of(2026, 5)));
        given(payRunService.create(YearMonth.of(2026, 6))).willThrow(new NoPayScheduleException("no schedule"));

        mvc.perform(post("/api/v1/payroll/payruns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":\"2026-04\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(201))
                .andExpect(jsonPath("$.data.included_count").value(3));
        mvc.perform(post("/api/v1/payroll/payruns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":\"2026-05\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
        mvc.perform(post("/api/v1/payroll/payruns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":\"2026-06\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/payroll/payruns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":\"April 2026\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("An illegal transition is 409; an unknown run is 404")
    void transitionAndNotFound() throws Exception {
        given(permissionService.holds(EXECUTE)).willReturn(true);
        UUID locked = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        given(payRunService.lock(locked))
                .willThrow(new IllegalPayRunTransitionException(PayRunStatus.LOCKED, PayRunStatus.LOCKED));
        given(payRunService.cancel(missing)).willThrow(new PayRunNotFoundException(missing));

        mvc.perform(post("/api/v1/payroll/payruns/{id}/lock", locked)).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/payroll/payruns/{id}/cancel", missing)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("W-29.2, W-29.4: compute needs payroll.run.execute and answers 202; the lines need payroll.run.read")
    void computeAndLinesGuards() throws Exception {
        UUID id = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        given(permissionService.holds(READ)).willReturn(true);
        given(permissionService.holds(VIEW_AMOUNTS)).willReturn(true);
        given(permissionService.holds(EXECUTE)).willReturn(false);
        given(payRunService.lines(id, employee)).willReturn(new EmployeePayRunLinesResponse(employee, null, List.of()));

        mvc.perform(post("/api/v1/payroll/payruns/{id}/compute", id)).andExpect(status().isForbidden());
        verify(payRunService, never()).compute(any());
        mvc.perform(get("/api/v1/payroll/payruns/{id}/employees/{employeeId}/lines", id, employee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.employee_id").value(employee.toString()));

        given(permissionService.holds(EXECUTE)).willReturn(true);
        given(payRunService.compute(id))
                .willReturn(new ComputeAcceptedResponse("payrun-" + id + "-1", PayRunStatus.COMPUTING, 1));
        mvc.perform(post("/api/v1/payroll/payruns/{id}/compute", id))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value(202))
                .andExpect(jsonPath("$.data.job_id").value("payrun-" + id + "-1"))
                .andExpect(jsonPath("$.data.status").value("COMPUTING"))
                .andExpect(jsonPath("$.data.compute_attempt").value(1));
        UUID draft = UUID.randomUUID();
        given(payRunService.compute(draft))
                .willThrow(new IllegalPayRunTransitionException(PayRunStatus.DRAFT, PayRunStatus.COMPUTING));
        mvc.perform(post("/api/v1/payroll/payruns/{id}/compute", draft)).andExpect(status().isConflict());
        UUID computing = UUID.randomUUID();
        given(payRunService.compute(computing)).willThrow(new PayRunComputeInProgressException(computing, 15));
        mvc.perform(post("/api/v1/payroll/payruns/{id}/compute", computing)).andExpect(status().isConflict());
        UUID noQueue = UUID.randomUUID();
        given(payRunService.compute(noQueue))
                .willThrow(new PayRunEnqueueException(noQueue, "no queue is configured", null));
        mvc.perform(post("/api/v1/payroll/payruns/{id}/compute", noQueue)).andExpect(status().isServiceUnavailable());
    }

    @Test
    @DisplayName("W-88: bank-file needs payroll.bank_file.export and answers 200; without it answers 403")
    void bankFileExportGuard() throws Exception {
        UUID id = UUID.randomUUID();
        given(permissionService.holds("payroll.bank_file.export")).willReturn(false);
        mvc.perform(get("/api/v1/payroll/payruns/{id}/bank-file", id)).andExpect(status().isForbidden());

        given(permissionService.holds("payroll.bank_file.export")).willReturn(true);
        given(bankFileService.generate(id))
                .willReturn(new com.infinevo.payroll.payrun.bankfile.BankFileResult(
                        "dummy-csv".getBytes(),
                        "bank_salary_file_2026-04.csv",
                        1,
                        1,
                        0,
                        BigDecimal.TEN,
                        BigDecimal.TEN,
                        List.of()));

        mvc.perform(get("/api/v1/payroll/payruns/{id}/bank-file", id))
                .andExpect(status().isOk())
                .andExpect(content().bytes("dummy-csv".getBytes()));
    }

    @Test
    @DisplayName(
            "W-126.3: payroll.run.read without payroll.run.view_amounts masks totals/rows and returns 403 on lines and export")
    void blindProcessorMaskingAndGuards() throws Exception {
        UUID id = UUID.randomUUID();
        UUID empId = UUID.randomUUID();
        PayRunResponse computedRun = new PayRunResponse(
                id,
                "2026-10",
                LocalDate.of(2026, 10, 1),
                LocalDate.of(2026, 10, 31),
                LocalDate.of(2026, 10, 25),
                LocalDate.of(2026, 10, 31),
                PayRunType.REGULAR,
                PayRunStatus.COMPUTED,
                5,
                1,
                new BigDecimal("250000.00"),
                new BigDecimal("35000.00"),
                new BigDecimal("215000.00"),
                0,
                Instant.now(),
                null,
                Instant.now(),
                "u1",
                null,
                null,
                "job-1",
                1,
                Instant.now(),
                5,
                5,
                Instant.now(),
                Instant.now());
        EmployeePayRunResponse empRow = new EmployeePayRunResponse(
                UUID.randomUUID(),
                empId,
                "E-101",
                "Priya Patel",
                InclusionStatus.INCLUDED,
                null,
                UUID.randomUUID(),
                new BigDecimal("50000.00"),
                BigDecimal.ZERO,
                new BigDecimal("1800.00"),
                new BigDecimal("5000.00"),
                new BigDecimal("45000.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                new BigDecimal("22.0"),
                0,
                Instant.now(),
                null,
                null);
        given(payRunService.list(any(), any(), any()))
                .willReturn(new org.springframework.data.domain.PageImpl<>(
                        List.of(computedRun), org.springframework.data.domain.PageRequest.of(0, 25), 1));
        given(payRunService.get(id)).willReturn(computedRun);
        given(payRunService.employees(any(), any(), any()))
                .willReturn(new org.springframework.data.domain.PageImpl<>(
                        List.of(empRow), org.springframework.data.domain.PageRequest.of(0, 25), 1));
        given(payRunService.lines(id, empId)).willReturn(new EmployeePayRunLinesResponse(empId, null, List.of()));
        given(payRunService.lock(id)).willReturn(computedRun);
        given(payRunService.compute(id)).willReturn(new ComputeAcceptedResponse("job-1", PayRunStatus.COMPUTING, 1));

        // Blind processor: READ + EXECUTE without VIEW_AMOUNTS
        given(permissionService.holds(READ)).willReturn(true);
        given(permissionService.holds(EXECUTE)).willReturn(true);
        given(permissionService.holds(VIEW_AMOUNTS)).willReturn(false);

        mvc.perform(get("/api/v1/payroll/payruns"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].included_count").value(5))
                .andExpect(jsonPath("$.data.content[0].total_gross").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].total_net_pay").doesNotExist());

        mvc.perform(get("/api/v1/payroll/payruns/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPUTED"))
                .andExpect(jsonPath("$.data.included_count").value(5))
                .andExpect(jsonPath("$.data.total_gross").doesNotExist())
                .andExpect(jsonPath("$.data.total_deductions").doesNotExist())
                .andExpect(jsonPath("$.data.total_net_pay").doesNotExist());

        mvc.perform(get("/api/v1/payroll/payruns/{id}/employees", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].employee_name").value("Priya Patel"))
                .andExpect(jsonPath("$.data.content[0].inclusion_status").value("INCLUDED"))
                .andExpect(jsonPath("$.data.content[0].gross_earnings").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].net_pay").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].salary_version_id").doesNotExist());

        mvc.perform(get("/api/v1/payroll/payruns/{id}/employees/{employeeId}/lines", id, empId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/v1/payroll/payruns/{id}/export", id))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(post("/api/v1/payroll/payruns/{id}/lock", id)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/payroll/payruns/{id}/compute", id)).andExpect(status().isAccepted());

        // User with VIEW_AMOUNTS gets full money and 200 on export and lines
        given(permissionService.holds(VIEW_AMOUNTS)).willReturn(true);
        mvc.perform(get("/api/v1/payroll/payruns/{id}", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total_net_pay").value(215000.0));
        mvc.perform(get("/api/v1/payroll/payruns/{id}/employees", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].net_pay").value(45000.0));
        mvc.perform(get("/api/v1/payroll/payruns/{id}/employees/{employeeId}/lines", id, empId))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/payroll/payruns/{id}/export", id)).andExpect(status().isOk());
    }

    private static PayRunResponse sample(UUID id) {
        return new PayRunResponse(
                id,
                "2026-04",
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2026, 4, 30),
                LocalDate.of(2026, 4, 25),
                LocalDate.of(2026, 4, 30),
                PayRunType.REGULAR,
                PayRunStatus.DRAFT,
                3,
                1,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                null,
                0,
                0,
                Instant.now(),
                Instant.now());
    }
}
