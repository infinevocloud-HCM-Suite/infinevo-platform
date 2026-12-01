package com.infinevo.core.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.shared.test.EnabledIfDockerAvailable;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

/**
 * W-114.23: the evaluation set, run against the real model. Every case of {@code src/test/resources/ai-eval/} as its
 * role, through the shipped chat endpoint, on the synthetic company of {@link AiEvalSeed}, judged by
 * {@link AiEvalChecks}; then {@code target/ai-eval/report.json} and {@code report.md}, and a failure unless the pass
 * mark is met.
 *
 * <p>Named {@code *Eval}, so neither Surefire ({@code *Test}) nor Failsafe ({@code *IT}) runs it in a normal build;
 * only the {@code ai-eval} profile of {@code core/pom.xml} does. With no {@code -Dai.eval.endpoint} it is skipped
 * before any Spring context or container starts: the condition is declared first, and the class does not extend
 * {@code AbstractIntegrationTest}, whose Docker check would start the Testcontainers reaper before it.
 */
@Tag("ai-eval")
@EnabledIfSystemProperty(
        named = AiEvalTestConfig.ENDPOINT,
        matches = ".+",
        disabledReason = "AI evaluation not configured")
@EnabledIfDockerAvailable
// The per-day limit is raised for this context only: most cases run as the one employee sign-in, about 75 messages a
// pass, and a failed case runs three times, which can pass the production limit of 200 a day; the runner would then
// wait and record errors. The per-minute limit stays as production has it, and the runner waits out its Retry-After.
@SpringBootTest(classes = PermissionGuardTestApp.class, properties = "infinevo.ai.rate.per-day=5000")
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
@Import(AiEvalTestConfig.class)
class AiGoldenSetEval {

    static final Path REPORT_DIR = Path.of("target", "ai-eval");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private RecordingModelClient recorder;

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("the evaluation set against the real model meets the pass mark")
    void goldenSet() throws Exception {
        List<AiEvalCase> cases = AiEvalCase.loadAll();
        AiEvalSeed.Company company = new AiEvalSeed(context).apply();

        List<AiEvalRunner.Outcome> outcomes = new AiEvalRunner(mvc, json, recorder, company).runAll(cases);

        String model = System.getProperty(AiEvalTestConfig.DEPLOYMENT, "");
        AiEvalReport.Summary summary = AiEvalReport.write(REPORT_DIR, model, outcomes);
        System.out.println("AI evaluation: " + (summary.pass() ? "PASS" : "FAIL") + " - " + summary.reason()
                + " Report: " + REPORT_DIR.resolve("report.md").toAbsolutePath());
        assertThat(summary.pass()).as(summary.reason()).isTrue();
    }
}
