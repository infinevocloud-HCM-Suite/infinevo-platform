package com.infinevo.app.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.ai.action.AiActionExecutor;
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
 * W-106.1 §12: the AI helper never rates a review, assigns a manager, or activates or closes a cycle. With every module
 * on the classpath, the only performance executor submits the employee's own self-review, and no executor takes a
 * type that could do more. A scan, as {@code NoExitDecisionActionTest} does.
 */
class NoPerformanceRatingActionTest {

    /** Types that can rate, assign or change a cycle: an executor taking any of them could rate on someone's behalf. */
    private static final Set<String> WIDE_TYPES = Set.of(
            "com.infinevo.hrms.performance.PerformanceReviewService",
            "com.infinevo.hrms.performance.PerformanceReviewServiceImpl",
            "com.infinevo.hrms.performance.PerformanceReviewRepository",
            "com.infinevo.hrms.performance.PerformanceCycleRepository");

    private static List<Class<?>> executors() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(AiActionExecutor.class));
        List<Class<?>> found = new ArrayList<>();
        for (BeanDefinition d : scanner.findCandidateComponents("com.infinevo")) {
            Class<?> c = Class.forName(d.getBeanClassName());
            if (!Modifier.isAbstract(c.getModifiers()) && !c.isInterface()) {
                found.add(c);
            }
        }
        return found;
    }

    @Test
    @DisplayName("the only performance executor submits the employee's own self-review")
    void onlyTheSelfReviewExecutor() throws Exception {
        Set<String> codes = new TreeSet<>();
        for (Class<?> c : executors()) {
            Field code = c.getDeclaredField("ACTION_CODE");
            code.setAccessible(true);
            String value = (String) code.get(null);
            if (value.startsWith("hrms.performance")) {
                codes.add(value);
            }
        }
        assertThat(codes).containsExactly("hrms.performance.self_review");
    }

    @Test
    @DisplayName("no executor takes the whole performance service or its tables")
    void noExecutorTakesAWidePerformanceType() throws Exception {
        for (Class<?> c : executors()) {
            for (Constructor<?> k : c.getDeclaredConstructors()) {
                for (Class<?> param : k.getParameterTypes()) {
                    assertThat(param.getName())
                            .as(c.getName() + " takes " + param.getName())
                            .isNotIn(WIDE_TYPES);
                }
            }
        }
    }
}
