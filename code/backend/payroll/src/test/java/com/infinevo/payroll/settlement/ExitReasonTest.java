package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.exit.ExitReason;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-103 §5: core's exit reason and payroll's settlement reason carry the same five names, both ways. */
class ExitReasonTest {

    @Test
    @DisplayName("every exit reason maps to the settlement reason of the same name, and back")
    void sameFiveNames() {
        assertThat(Arrays.stream(ExitReason.values()).map(Enum::name))
                .containsExactlyElementsOf(
                        Arrays.stream(SettlementReason.values()).map(Enum::name).toList());
        for (ExitReason reason : ExitReason.values()) {
            SettlementReason mapped = SettlementServiceImpl.toSettlementReason(reason);
            assertThat(mapped.name()).isEqualTo(reason.name());
            assertThat(ExitReason.valueOf(mapped.name())).isEqualTo(reason);
        }
        assertThat(SettlementServiceImpl.toSettlementReason(null)).isNull();
    }
}
