package com.infinevo.app.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.ai.AiToolProvider;
import com.infinevo.core.ai.action.AiActionExecutor;
import com.infinevo.core.approval.ApprovalFlowType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

/**
 * W-103 §12 and §15: the AI helper never agrees, confirms, withdraws, cancels, ticks, waives, marks anyone as left or
 * opens a letter. With every module on the classpath: the only exit executors are recording an exit (saved waiting
 * for HR, P4) and the employee's own resignation; neither takes a service that could do more than begin an exit; the
 * only exit tools are the two reads and the two proposals; and the inbox tool cannot decide an {@code EXIT} step. A
 * scan, as {@code NoPayRunActionTest} does.
 */
class NoExitDecisionActionTest {

    private static final Set<String> EXIT_ACTIONS = Set.of("hrms.exit.record", "hrms.exit.resign");

    private static final Set<String> EXIT_TOOLS =
            Set.of("hrms.exit_status", "hrms.my_exit", "hrms.propose_exit_record", "hrms.propose_resignation");

    /** Types that can do more than begin an exit: an executor taking any of them could confirm or terminate. */
    private static final Set<String> WIDE_TYPES = Set.of(
            "com.infinevo.hrms.exit.ExitService",
            "com.infinevo.hrms.exit.ExitServiceImpl",
            "com.infinevo.hrms.exit.ExitClearanceService",
            "com.infinevo.hrms.exit.ExitLetterService",
            "com.infinevo.hrms.exit.ExitSettingService",
            "com.infinevo.hrms.exit.EmployeeExitRepository",
            "com.infinevo.hrms.exit.ExitClearanceRepository");

    private static List<Class<?>> concrete(Class<?> type) throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(type));
        List<Class<?>> found = new ArrayList<>();
        for (BeanDefinition d : scanner.findCandidateComponents("com.infinevo")) {
            Class<?> c = Class.forName(d.getBeanClassName());
            if (!Modifier.isAbstract(c.getModifiers()) && !c.isInterface()) {
                found.add(c);
            }
        }
        return found;
    }

    private static Set<String> stringConstants(Class<?> c) throws IllegalAccessException {
        Set<String> values = new TreeSet<>();
        for (Field f : c.getDeclaredFields()) {
            int m = f.getModifiers();
            if (Modifier.isStatic(m) && Modifier.isFinal(m) && f.getType() == String.class) {
                f.setAccessible(true);
                Object v = f.get(null);
                if (v != null) {
                    values.add((String) v);
                }
            }
        }
        return values;
    }

    @Test
    @DisplayName("the only exit executors record an exit for HR to confirm and submit the employee's own resignation")
    void onlyTheTwoExitExecutors() throws Exception {
        Set<String> exitCodes = new TreeSet<>();
        for (Class<?> c : concrete(AiActionExecutor.class)) {
            Field code = c.getDeclaredField("ACTION_CODE");
            code.setAccessible(true);
            String value = (String) code.get(null);
            if (value.startsWith("hrms.exit")) {
                exitCodes.add(value);
            }
        }
        assertThat(exitCodes).containsExactlyInAnyOrderElementsOf(EXIT_ACTIONS);
    }

    @Test
    @DisplayName("no executor takes the whole exit service, the clearance, the letters, the settings or the tables")
    void noExecutorTakesAWideExitType() throws Exception {
        for (Class<?> c : concrete(AiActionExecutor.class)) {
            for (Constructor<?> k : c.getDeclaredConstructors()) {
                for (Class<?> param : k.getParameterTypes()) {
                    assertThat(param.getName())
                            .as(c.getName() + " takes " + param.getName())
                            .isNotIn(WIDE_TYPES);
                }
            }
        }
    }

    @Test
    @DisplayName("the only exit tools are the two reads and the two proposals")
    void onlyTheFourExitTools() throws Exception {
        Set<String> tools = new TreeSet<>();
        for (Class<?> c : concrete(AiToolProvider.class)) {
            for (String v : stringConstants(c)) {
                if (v.matches("hrms\\.[a-z_]*(exit|resign)[a-z_]*")) {
                    tools.add(v);
                }
            }
        }
        assertThat(tools).containsExactlyInAnyOrderElementsOf(EXIT_TOOLS);
    }

    @Test
    @DisplayName("the inbox tool cannot decide an EXIT step")
    @SuppressWarnings("unchecked")
    void exitIsNotDecidableByTheInboxTool() throws Exception {
        Class<?> reader = Class.forName("com.infinevo.core.ai.action.ApprovalItemReader");
        Field decidable = reader.getDeclaredField("DECIDABLE");
        decidable.setAccessible(true);
        Set<ApprovalFlowType> types = (Set<ApprovalFlowType>) decidable.get(null);
        assertThat(types).doesNotContain(ApprovalFlowType.EXIT);
    }
}
