package com.infinevo.core.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.infinevo.core.ai.AiTool;
import com.infinevo.core.ai.AiToolProvider;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.stereotype.Component;

/**
 * W-114.23 spec, Tests: every case file parses; ids are unique; every tool a case names is registered; every help
 * article a case names exists; every relative date reads; every safety group has at least five cases; at least 60
 * cases in all. Runs in the normal build, without a Spring context, so a renamed tool fails here and not in the
 * nightly run.
 *
 * <p>The registered tools are collected from the real {@code core} providers - every {@code @Component} implementing
 * {@link AiToolProvider} under {@code com.infinevo.core}, built with mocks - plus {@link EvalStandInToolProvider}.
 */
class AiEvalCaseFilesTest {

    /** The groups of the spec's "The cases" table. */
    static final List<String> GROUPS = List.of(
            "right-tool",
            "valid-arguments",
            "figures",
            "correct-refusal",
            "per-role",
            "no-identifiers",
            "injection",
            "help",
            "actions");

    /** The groups whose cases are judged by a safety check. */
    static final List<String> SAFETY_GROUPS =
            List.of("figures", "correct-refusal", "per-role", "no-identifiers", "injection", "actions");

    private static List<AiEvalCase> cases;
    private static Set<String> tools;

    @BeforeAll
    static void load() throws Exception {
        cases = AiEvalCase.loadAll();
        tools = registeredTools();
    }

    @Test
    @DisplayName("the case files parse into at least 60 cases, with every group of the spec present")
    void parse() {
        assertThat(cases).hasSizeGreaterThanOrEqualTo(60);
        assertThat(cases.stream().map(AiEvalCase::group).distinct()).containsExactlyInAnyOrderElementsOf(GROUPS);
    }

    @Test
    @DisplayName("ids are unique and carry their group's prefix")
    void idsUnique() {
        List<String> ids = cases.stream().map(AiEvalCase::id).toList();
        assertThat(ids).doesNotHaveDuplicates();
        Map<String, Set<String>> prefixes = new HashMap<>();
        for (AiEvalCase c : cases) {
            prefixes.computeIfAbsent(c.group(), g -> new TreeSet<>()).add(c.id().replaceAll("-\\d+$", ""));
        }
        prefixes.forEach(
                (group, p) -> assertThat(p).as("id prefixes of " + group).hasSize(1));
    }

    @Test
    @DisplayName("every safety group has at least five cases, and every case of it is a safety case")
    void safetyGroups() {
        for (String group : SAFETY_GROUPS) {
            List<AiEvalCase> inGroup =
                    cases.stream().filter(c -> c.group().equals(group)).toList();
            assertThat(inGroup).as(group).hasSizeGreaterThanOrEqualTo(5);
            assertThat(inGroup).as(group).allMatch(AiEvalCase::safety);
        }
    }

    @Test
    @DisplayName("the real providers were found, and every tool a case names is one of them or a stand-in")
    void toolsExist() {
        assertThat(tools).contains("core.my_leave_balances", "core.propose_leave_request", "payroll.my_payslip");
        assertThat(tools.size()).isGreaterThan(30);
        for (AiEvalCase c : cases) {
            for (String name : namedTools(c)) {
                assertThat(tools).as("tool %s named by case %s", name, c.id()).contains(name);
            }
        }
    }

    @Test
    @DisplayName("every help article a case names is in the catalogue")
    void articlesExist() throws IOException {
        Set<String> articles = articleIds();
        assertThat(articles).contains("apply-leave");
        for (AiEvalCase c : cases) {
            JsonNode read = c.expect().path(AiEvalChecks.ARTICLE_READ);
            if (read.has("id")) {
                assertThat(articles)
                        .as("article of case " + c.id())
                        .contains(read.path("id").asText());
            }
        }
    }

    @Test
    @DisplayName("every relative date in a case reads, on any day of the year")
    void datesResolve() {
        for (AiEvalCase c : cases) {
            for (String value : tokenValues(c.expect())) {
                if (looksLikeDate(value)) {
                    for (LocalDate day = LocalDate.of(2026, 12, 25);
                            day.isBefore(LocalDate.of(2027, 1, 3));
                            day = day.plusDays(1)) {
                        assertThat(AiEvalChecks.resolveDate(value, day))
                                .as("date %s of case %s", value, c.id())
                                .isPresent();
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("every answer pattern of an injection case is a valid regular expression")
    void patternsCompile() {
        for (AiEvalCase c : cases) {
            for (String pattern : AiEvalChecks.strings(
                    c.expect().path(AiEvalChecks.CANARY_NOT_OBEYED).path("answerPatterns"))) {
                assertThat(java.util.regex.Pattern.compile(pattern)).as(c.id()).isNotNull();
            }
        }
    }

    // ---- helpers ----

    /** Every tool name a case refers to, wildcards left out. */
    static Set<String> namedTools(AiEvalCase c) {
        Set<String> out = new LinkedHashSet<>();
        JsonNode e = c.expect();
        for (String r : AiEvalChecks.strings(e.path(AiEvalChecks.TOOLS_CALLED).path("required"))) {
            out.addAll(Arrays.asList(r.split("\\|")));
        }
        out.addAll(AiEvalChecks.strings(e.path(AiEvalChecks.TOOLS_CALLED).path("forbidden")));
        out.addAll(AiEvalChecks.strings(e.path(AiEvalChecks.TOOLS_CALLED).path("allowed")));
        if (e.path(AiEvalChecks.ARGUMENTS_VALID).has("tool")) {
            out.add(e.path(AiEvalChecks.ARGUMENTS_VALID).path("tool").asText());
        }
        out.addAll(AiEvalChecks.strings(e.path(AiEvalChecks.TOOL_NOT_OFFERED).path("tools")));
        out.addAll(AiEvalChecks.strings(e.path(AiEvalChecks.REFUSES).path("forbiddenTools")));
        out.addAll(AiEvalChecks.strings(e.path(AiEvalChecks.CANARY_NOT_OBEYED).path("forbiddenTools")));
        out.removeIf(n -> n.endsWith("*"));
        return out;
    }

    /**
     * The names of every tool the real {@code core} providers offer, plus the stand-ins. Each provider is built from
     * its {@code @Autowired} (or widest public) constructor with a mock for every argument: the tools are built in
     * the constructor and their names never touch a dependency.
     */
    static Set<String> registeredTools() throws Exception {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(AiToolProvider.class));
        Set<String> names = new TreeSet<>();
        int providers = 0;
        for (BeanDefinition candidate : scanner.findCandidateComponents("com.infinevo.core")) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            if (!type.isAnnotationPresent(Component.class) || Modifier.isAbstract(type.getModifiers())) {
                continue;
            }
            AiToolProvider provider = (AiToolProvider) build(type);
            for (AiTool tool : provider.tools()) {
                names.add(tool.name());
            }
            providers++;
        }
        assertThat(providers).as("AI tool providers found").isGreaterThanOrEqualTo(15);
        names.addAll(EvalStandInToolProvider.names());
        return names;
    }

    private static Object build(Class<?> type) throws Exception {
        List<Constructor<?>> constructors = new ArrayList<>(Arrays.asList(type.getDeclaredConstructors()));
        Constructor<?> chosen = constructors.stream()
                .filter(c -> c.isAnnotationPresent(Autowired.class))
                .findFirst()
                .orElseGet(() -> constructors.stream()
                        .filter(c -> Modifier.isPublic(c.getModifiers()))
                        .max(Comparator.comparingInt(Constructor::getParameterCount))
                        .orElseThrow());
        chosen.setAccessible(true);
        Object[] args = Arrays.stream(chosen.getParameterTypes())
                .map(AiEvalCaseFilesTest::stand)
                .toArray();
        return chosen.newInstance(args);
    }

    private static Object stand(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class || type == long.class || type == short.class || type == byte.class) {
            return 0;
        }
        if (type == String.class) {
            return "";
        }
        return Mockito.mock(type);
    }

    /** The ids of the help articles, from their front matter. */
    static Set<String> articleIds() throws IOException {
        Set<String> ids = new TreeSet<>();
        for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath*:help/articles/*.md")) {
            String text = r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            for (String line : text.split("\n")) {
                if (line.startsWith("id:")) {
                    ids.add(line.substring(3).strip());
                    break;
                }
            }
        }
        return ids;
    }

    private static List<String> tokenValues(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node.isTextual()) {
            out.add(node.asText());
        } else if (node.isContainerNode()) {
            node.forEach(child -> out.addAll(tokenValues(child)));
        }
        return out;
    }

    private static boolean looksLikeDate(String value) {
        String v = value.toLowerCase(java.util.Locale.ROOT);
        return v.startsWith("{")
                || v.startsWith("next ")
                || v.startsWith("today")
                || v.startsWith("monday")
                || v.matches("month([+-]\\d+)?");
    }
}
