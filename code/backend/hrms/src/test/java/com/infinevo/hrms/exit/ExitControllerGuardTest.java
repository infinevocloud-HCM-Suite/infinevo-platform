package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * Which action guards which exit endpoint (W-103 §7, §9). Every controller needs the HRMS module, and every endpoint
 * carries its action; a manager's alternative ({@code hrms.exit.approve}) is named where the spec allows it.
 */
class ExitControllerGuardTest {

    @Test
    @DisplayName("Every controller needs HRMS")
    void everyControllerNeedsHrms() {
        for (Class<?> controller :
                new Class<?>[] {ExitController.class, MyExitController.class, ExitSettingController.class}) {
            assertThat(controller.getAnnotation(RequiresModule.class).value())
                    .as(controller.getSimpleName())
                    .isEqualTo(PlatformModule.HRMS);
        }
    }

    @Test
    @DisplayName("The exits endpoints: read or approve to look, manage to act, approve to agree")
    void exitEndpoints() {
        assertThat(actions(ExitController.class))
                .containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                        Map.entry("list", "hrms.exit.read|hrms.exit.approve"),
                        Map.entry("get", "hrms.exit.read|hrms.exit.approve"),
                        Map.entry("record", "hrms.exit.manage"),
                        Map.entry("update", "hrms.exit.manage"),
                        Map.entry("agree", "hrms.exit.approve"),
                        Map.entry("confirm", "hrms.exit.manage"),
                        Map.entry("cancel", "hrms.exit.manage"),
                        Map.entry("markLeft", "hrms.exit.manage"),
                        Map.entry("updateClearance", "hrms.exit.manage|hrms.exit.approve"),
                        Map.entry("letter", "hrms.exit.manage")));
    }

    @Test
    @DisplayName("The employee's own: read_own to look, submit_own to resign and withdraw")
    void ownEndpoints() {
        assertThat(actions(MyExitController.class))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "mine", "hrms.exit.read_own",
                        "resign", "hrms.exit.submit_own",
                        "withdraw", "hrms.exit.submit_own",
                        "ownLetter", "hrms.exit.read_own"));
    }

    @Test
    @DisplayName("The exit settings: manage only")
    void settingEndpoints() {
        assertThat(actions(ExitSettingController.class).values()).allMatch("hrms.exit.manage"::equals);
        assertThat(actions(ExitSettingController.class)).hasSize(5);
    }

    private static Map<String, String> actions(Class<?> controller) {
        Map<String, String> actions = new TreeMap<>();
        for (Method method : controller.getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || method.isAnnotationPresent(ExceptionHandler.class)) {
                continue;
            }
            RequiresAction action = method.getAnnotation(RequiresAction.class);
            assertThat(action).as("@RequiresAction on %s", method.getName()).isNotNull();
            String codes = action.value();
            if (action.anyOf().length > 0) {
                codes += "|" + String.join("|", Arrays.asList(action.anyOf()));
            }
            actions.put(method.getName(), codes);
        }
        return actions;
    }
}
