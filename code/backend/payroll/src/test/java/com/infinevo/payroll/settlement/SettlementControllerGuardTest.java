package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * Which action guards which settlement endpoint (W-90.3 §8, §9): read, manage and approve are three
 * separate permissions, and the leaver's own statement is a fourth.
 */
class SettlementControllerGuardTest {

    @Test
    @DisplayName("Every endpoint carries its action, and the controller needs the payroll module")
    void everyEndpointIsGuarded() {
        assertThat(SettlementController.class
                        .getAnnotation(RequiresModule.class)
                        .value())
                .isEqualTo(PlatformModule.PAYROLL);

        Map<String, String> actions = new TreeMap<>();
        for (Method method : SettlementController.class.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())
                    || method.isAnnotationPresent(ExceptionHandler.class)) {
                continue;
            }
            RequiresAction action = method.getAnnotation(RequiresAction.class);
            assertThat(action).as("@RequiresAction on %s", method.getName()).isNotNull();
            actions.put(method.getName(), action.value());
        }

        assertThat(actions)
                .containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                        Map.entry("preview", "payroll.settlement.manage"),
                        Map.entry("exitFacts", "payroll.settlement.manage"),
                        Map.entry("start", "payroll.settlement.manage"),
                        Map.entry("list", "payroll.settlement.read"),
                        Map.entry("get", "payroll.settlement.read"),
                        Map.entry("updateHeader", "payroll.settlement.manage"),
                        Map.entry("updateLine", "payroll.settlement.manage"),
                        Map.entry("addLine", "payroll.settlement.manage"),
                        Map.entry("deleteLine", "payroll.settlement.manage"),
                        Map.entry("recalculate", "payroll.settlement.manage"),
                        Map.entry("cancel", "payroll.settlement.manage"),
                        Map.entry("approve", "payroll.settlement.approve"),
                        Map.entry("ownSettlement", "payroll.settlement.read_own")));
    }
}
