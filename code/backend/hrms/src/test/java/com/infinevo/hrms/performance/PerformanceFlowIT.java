package com.infinevo.hrms.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.employee.Employee;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.org.ReportingLine;
import com.infinevo.core.org.ReportingLineRepository;
import com.infinevo.hrms.attendance.HrmsAttendanceTestSchema;
import com.infinevo.hrms.project.HrmsProjectTestSchema;
import com.infinevo.hrms.project.HrmsTestApp;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * W-106.1 §8 against the real database and the real role grants of V292: activation, both submits, every refusal
 * with its status code (400, 403, 404, 409), the deadlines and a closed cycle. Reporting lines are the test
 * application's stand-in, stubbed so the employee reports to the manager and the loner to nobody. The clock is fixed
 * at 10 November 2026; the self-review is due 20 November and the manager review 30 November.
 *
 * <p>The configuration is {@code ExitItSupport}'s, so the two share one application context.
 */
@SpringBootTest(classes = HrmsTestApp.class, properties = "spring.datasource.hikari.maximum-pool-size=6")
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            HrmsAttendanceTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class PerformanceFlowIT extends AbstractIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-10T06:00:00Z");
    private static final String CYCLES = "/api/v1/performance/cycles";
    private static final String REVIEWS = "/api/v1/performance/reviews";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ReportingLineRepository reportingLines;

    @Autowired
    private EmployeeRepository employeeRepository;

    private final ObjectMapper json = new ObjectMapper();

    private UUID tenant;
    private UUID employeeId;
    private UUID managerId;
    private UUID lonerId;
    private UUID hrId;
    private UUID employeeSub;
    private UUID managerSub;
    private UUID employeeAccount;
    private UUID lonerSub;
    private UUID hrSub;

    @BeforeEach
    void seed() throws Exception {
        reset(reportingLines, employeeRepository);
        tenant = HrmsAttendanceTestSchema.insertTenant("Performance " + UUID.randomUUID());
        HrmsTestApp.ENTITLED.put(tenant, Set.of(PlatformModule.HRMS));
        employeeId = HrmsAttendanceTestSchema.insertEmployee(tenant, "PERF-E-" + UUID.randomUUID());
        managerId = HrmsAttendanceTestSchema.insertEmployee(tenant, "PERF-M-" + UUID.randomUUID());
        lonerId = HrmsAttendanceTestSchema.insertEmployee(tenant, "PERF-L-" + UUID.randomUUID());
        hrId = HrmsAttendanceTestSchema.insertEmployee(tenant, "PERF-H-" + UUID.randomUUID());
        employeeSub = UUID.randomUUID();
        managerSub = UUID.randomUUID();
        lonerSub = UUID.randomUUID();
        hrSub = UUID.randomUUID();
        HrmsAttendanceTestSchema.insertMember(tenant, employeeSub, "employee");
        // A manager is also an employee: the manager role and the employee role together.
        HrmsAttendanceTestSchema.insertMemberWithActions(
                tenant,
                managerSub,
                "hrms.performance.review_team",
                "hrms.performance.read_own",
                "hrms.performance.update_own");
        HrmsAttendanceTestSchema.insertMember(tenant, lonerSub, "employee");
        HrmsAttendanceTestSchema.insertMember(tenant, hrSub, "hr");
        UUID managerAccount = HrmsProjectTestSchema.userAccountIdOf(tenant, managerSub);
        employeeAccount = HrmsProjectTestSchema.userAccountIdOf(tenant, employeeSub);

        ReportingLine line = mock(ReportingLine.class);
        Employee e = mock(Employee.class);
        when(e.getId()).thenReturn(employeeId);
        Employee m = mock(Employee.class);
        when(m.getId()).thenReturn(managerId);
        when(m.getUserAccountId()).thenReturn(managerAccount);
        when(line.getEmployee()).thenReturn(e);
        when(line.getManager()).thenReturn(m);
        when(reportingLines.findAllActivePrimaryLines(eq(tenant), any())).thenReturn(List.of(line));
        // The manager HR assigns is an active employee (the test application's EmployeeRepository is a stand-in).
        Employee activeManager = mock(Employee.class);
        when(activeManager.getId()).thenReturn(managerId);
        when(activeManager.getStatus()).thenReturn(EmploymentStatus.ACTIVE);
        when(activeManager.getUserAccountId()).thenReturn(managerAccount);
        when(employeeRepository.findByIdAndTenantIdAndDeletedFalse(managerId, tenant))
                .thenReturn(Optional.of(activeManager));

        HrmsTestApp.CUSTOM_CLOCK.set(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void clean() {
        HrmsTestApp.ENTITLED.remove(tenant);
        HrmsTestApp.CURRENT_EMPLOYEE.remove();
        HrmsTestApp.CUSTOM_CLOCK.remove();
        TenantContext.clear();
        reset(reportingLines, employeeRepository);
    }

    @Test
    @DisplayName("Activate, self-review, refusals, HR rating an unassigned review, deadlines and closing (spec §8)")
    void wholeCycle() throws Exception {
        // 18: the create form takes no rating scale. 1: activation, the loner has no manager.
        JsonNode cycle = call(post(CYCLES), hrSub, hrId, cycleBody("2026-11-20", "2026-11-30"), 201);
        String cycleId = cycle.get("id").asText();
        assertThat(cycle.has("ratingScaleMax")).isFalse();
        call(post(CYCLES + "/" + cycleId + "/activate"), hrSub, hrId, null, 200);
        JsonNode reviews = call(get(CYCLES + "/" + cycleId + "/reviews"), hrSub, hrId, null, 200);
        assertThat(reviews).hasSize(4);
        String reviewId = reviewOf(reviews, employeeId).get("id").asText();
        String lonerReview = reviewOf(reviews, lonerId).get("id").asText();
        String managerReview = reviewOf(reviews, managerId).get("id").asText();
        assertThat(reviewOf(reviews, employeeId).get("managerId").asText()).isEqualTo(managerId.toString());
        assertThat(reviewOf(reviews, lonerId).get("managerId").isNull()).isTrue();

        // 4: rating before the self-review.
        call(
                patch(REVIEWS + "/" + reviewId + "/manager-submit"),
                managerSub,
                managerId,
                rating("managerRating", 5),
                409);
        // 7: a rating of 6.
        call(patch(REVIEWS + "/" + reviewId + "/self-submit"), employeeSub, employeeId, rating("selfRating", 6), 400);
        // 15: a peer self-reviews someone else's review.
        call(patch(REVIEWS + "/" + reviewId + "/self-submit"), lonerSub, lonerId, rating("selfRating", 3), 403);
        // 3: the self-review.
        JsonNode self = call(
                patch(REVIEWS + "/" + reviewId + "/self-submit"),
                employeeSub,
                employeeId,
                rating("selfRating", 4),
                200);
        assertThat(self.get("status").asText()).isEqualTo("PENDING_MANAGER_REVIEW");
        // 13: the employee does not see a manager rating before completion.
        JsonNode mine = call(get(REVIEWS + "/my"), employeeSub, employeeId, null, 200);
        assertThat(mine.get(0).get("managerRating").isNull()).isTrue();
        // 7: a rating of 6 by the manager. 5: the rating. 6: again.
        call(
                patch(REVIEWS + "/" + reviewId + "/manager-submit"),
                managerSub,
                managerId,
                rating("managerRating", 6),
                400);
        JsonNode rated = call(
                patch(REVIEWS + "/" + reviewId + "/manager-submit"),
                managerSub,
                managerId,
                rating("managerRating", 5),
                200);
        assertThat(rated.get("status").asText()).isEqualTo("COMPLETED");
        call(
                patch(REVIEWS + "/" + reviewId + "/manager-submit"),
                managerSub,
                managerId,
                rating("managerRating", 2),
                409);
        assertThat(call(get(REVIEWS + "/my"), employeeSub, employeeId, null, 200)
                        .get(0)
                        .get("managerRating")
                        .asInt())
                .isEqualTo(5);

        // 8: the manager role on its own review.
        call(
                patch(REVIEWS + "/" + managerReview + "/self-submit"),
                managerSub,
                managerId,
                rating("selfRating", 3),
                200);
        call(
                patch(REVIEWS + "/" + managerReview + "/manager-submit"),
                managerSub,
                managerId,
                rating("managerRating", 5),
                403);

        // 11, 12: the self-review deadline passes; HR moves it; the loner submits.
        HrmsTestApp.CUSTOM_CLOCK.set(Clock.fixed(Instant.parse("2026-11-21T06:00:00Z"), ZoneOffset.UTC));
        JsonNode late = call(
                patch(REVIEWS + "/" + lonerReview + "/self-submit"), lonerSub, lonerId, rating("selfRating", 3), 409);
        assertThat(late.get("message").asText()).isEqualTo("The self-review deadline has passed");
        call(
                patch(CYCLES + "/" + cycleId),
                hrSub,
                hrId,
                "{\"selfReviewDeadline\":\"2026-11-25\",\"managerReviewDeadline\":\"2026-11-30\"}",
                200);
        call(patch(REVIEWS + "/" + lonerReview + "/self-submit"), lonerSub, lonerId, rating("selfRating", 3), 200);

        // 9: HR rates the review with no manager.
        JsonNode hrRated = call(
                patch(REVIEWS + "/" + lonerReview + "/manager-submit"), hrSub, hrId, rating("managerRating", 3), 200);
        assertThat(hrRated.get("status").asText()).isEqualTo("COMPLETED");

        // Summary: four reviews, two rated, one waiting for its rater, one waiting for the self-review.
        JsonNode summary = call(get(CYCLES + "/" + cycleId + "/summary"), hrSub, hrId, null, 200);
        assertThat(summary.get("totalReviews").asInt()).isEqualTo(4);
        assertThat(summary.get("completedReviews").asInt()).isEqualTo(2);
        assertThat(summary.get("averageRating").decimalValue()).isEqualByComparingTo("4.00");

        // 14: a closed cycle refuses every write.
        call(post(CYCLES + "/" + cycleId + "/close"), hrSub, hrId, null, 200);
        call(patch(REVIEWS + "/" + managerReview + "/manager-submit"), hrSub, hrId, rating("managerRating", 3), 409);
        call(
                patch(CYCLES + "/" + cycleId),
                hrSub,
                hrId,
                "{\"selfReviewDeadline\":\"2026-11-25\",\"managerReviewDeadline\":\"2026-11-30\"}",
                409);
        call(
                patch(REVIEWS + "/" + managerReview + "/manager"),
                hrSub,
                hrId,
                "{\"managerId\":\"" + managerId + "\"}",
                409);

        // Another tenant's or an unknown id: 404.
        call(get(CYCLES + "/" + UUID.randomUUID()), hrSub, hrId, null, 404);
    }

    @Test
    @DisplayName("10: HR assigns a manager to a review with none; it shows in that manager's team list")
    void assignManager() throws Exception {
        String cycleId = call(post(CYCLES), hrSub, hrId, cycleBody("2026-11-20", "2026-11-30"), 201)
                .get("id")
                .asText();
        call(post(CYCLES + "/" + cycleId + "/activate"), hrSub, hrId, null, 200);
        JsonNode reviews = call(get(CYCLES + "/" + cycleId + "/reviews"), hrSub, hrId, null, 200);
        String lonerReview = reviewOf(reviews, lonerId).get("id").asText();

        call(patch(REVIEWS + "/" + lonerReview + "/manager"), hrSub, hrId, "{\"managerId\":\"" + lonerId + "\"}", 400);
        // An active employee whose sign-in has no review_team would 403 on rating: refused at assignment, 400.
        Employee plain = mock(Employee.class);
        when(plain.getId()).thenReturn(employeeId);
        when(plain.getStatus()).thenReturn(EmploymentStatus.ACTIVE);
        when(plain.getUserAccountId()).thenReturn(employeeAccount);
        when(employeeRepository.findByIdAndTenantIdAndDeletedFalse(employeeId, tenant))
                .thenReturn(Optional.of(plain));
        call(
                patch(REVIEWS + "/" + lonerReview + "/manager"),
                hrSub,
                hrId,
                "{\"managerId\":\"" + employeeId + "\"}",
                400);
        call(
                patch(REVIEWS + "/" + lonerReview + "/manager"),
                employeeSub,
                employeeId,
                "{\"managerId\":\"" + managerId + "\"}",
                403);
        call(
                patch(REVIEWS + "/" + lonerReview + "/manager"),
                hrSub,
                hrId,
                "{\"managerId\":\"" + managerId + "\"}",
                200);

        JsonNode team = call(get(REVIEWS + "/team"), managerSub, managerId, null, 200);
        assertThat(team).extracting(r -> r.get("id").asText()).contains(lonerReview);
    }

    private static String cycleBody(String selfDeadline, String managerDeadline) {
        return "{\"name\":\"FY 2026\",\"periodStart\":\"2026-04-01\",\"periodEnd\":\"2027-03-31\","
                + "\"selfReviewDeadline\":\"" + selfDeadline + "\",\"managerReviewDeadline\":\"" + managerDeadline
                + "\"}";
    }

    private static String rating(String field, int value) {
        return "{\"" + field + "\":" + value + ",\"comments\":\"Words\"}";
    }

    private static JsonNode reviewOf(JsonNode reviews, UUID employee) {
        for (JsonNode r : reviews) {
            if (r.get("employeeId").asText().equals(employee.toString())) {
                return r;
            }
        }
        throw new AssertionError("no review for " + employee);
    }

    private JsonNode call(MockHttpServletRequestBuilder builder, UUID sub, UUID employee, String body, int expected)
            throws Exception {
        HrmsTestApp.CURRENT_EMPLOYEE.set(employee(employee));
        builder.header("X-Tenant-ID", tenant.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .with(jwt().jwt(j -> j.subject(sub.toString()).claim("email", sub + "@hrms.test")));
        if (body != null) {
            builder.content(body);
        }
        MvcResult result = mvc.perform(builder).andExpect(status().is(expected)).andReturn();
        String content = result.getResponse().getContentAsString();
        return content.isBlank() ? json.nullNode() : json.readTree(content);
    }

    private EmployeeResponse employee(UUID id) {
        return new EmployeeResponse(
                id,
                tenant,
                "E-" + id,
                "Test",
                null,
                "Person",
                "MALE",
                LocalDate.of(2024, 4, 1),
                null,
                EmploymentStatus.ACTIVE,
                id + "@hrms.test",
                null,
                false,
                null,
                null,
                null,
                null,
                Instant.now(),
                Instant.now());
    }
}
