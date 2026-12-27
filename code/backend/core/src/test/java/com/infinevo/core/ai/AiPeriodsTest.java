package com.infinevo.core.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.ai.AiPeriods.Named;
import com.infinevo.core.ai.AiPeriods.Range;
import com.infinevo.core.ai.AiToolInputs.BadInput;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** D-174: the app, not the model, turns "this quarter" into two dates. */
class AiPeriodsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

    private static Range resolve(String args) throws Exception {
        JsonNode node = JSON.readTree(args);
        return AiPeriods.resolve(node, TODAY);
    }

    private static Range range(String from, String to) {
        return new Range(LocalDate.parse(from), LocalDate.parse(to));
    }

    @Test
    @DisplayName("no input is this month")
    void defaultIsThisMonth() throws Exception {
        assertThat(resolve("{}")).isEqualTo(range("2026-12-01", "2026-12-31"));
        assertThat(resolve("{}").singleMonth()).isEqualTo(YearMonth.of(2026, 12));
    }

    @Test
    @DisplayName("each named period, as of 27 December 2026")
    void named() {
        assertThat(AiPeriods.named(Named.THIS_MONTH, TODAY)).isEqualTo(range("2026-12-01", "2026-12-31"));
        assertThat(AiPeriods.named(Named.LAST_MONTH, TODAY)).isEqualTo(range("2026-11-01", "2026-11-30"));
        assertThat(AiPeriods.named(Named.THIS_QUARTER, TODAY)).isEqualTo(range("2026-10-01", "2026-12-31"));
        assertThat(AiPeriods.named(Named.LAST_QUARTER, TODAY)).isEqualTo(range("2026-07-01", "2026-09-30"));
        assertThat(AiPeriods.named(Named.THIS_FINANCIAL_YEAR, TODAY)).isEqualTo(range("2026-04-01", "2027-03-31"));
        assertThat(AiPeriods.named(Named.LAST_FINANCIAL_YEAR, TODAY)).isEqualTo(range("2025-04-01", "2026-03-31"));
    }

    @Test
    @DisplayName("a quarter and a financial year across the turn of the year")
    void acrossYearEnd() {
        LocalDate february = LocalDate.of(2027, 2, 10);
        assertThat(AiPeriods.named(Named.THIS_QUARTER, february)).isEqualTo(range("2027-01-01", "2027-03-31"));
        assertThat(AiPeriods.named(Named.LAST_QUARTER, february)).isEqualTo(range("2026-10-01", "2026-12-31"));
        assertThat(AiPeriods.named(Named.LAST_MONTH, LocalDate.of(2027, 1, 5)))
                .isEqualTo(range("2026-12-01", "2026-12-31"));
        assertThat(AiPeriods.named(Named.THIS_FINANCIAL_YEAR, february)).isEqualTo(range("2026-04-01", "2027-03-31"));
        assertThat(AiPeriods.named(Named.THIS_FINANCIAL_YEAR, LocalDate.of(2027, 4, 1)))
                .isEqualTo(range("2027-04-01", "2028-03-31"));
    }

    @Test
    @DisplayName("period by name in any case; a month; from and to")
    void threeWays() throws Exception {
        assertThat(resolve("{\"period\":\"this_quarter\"}")).isEqualTo(range("2026-10-01", "2026-12-31"));
        assertThat(resolve("{\"month\":\"2024-02\"}")).isEqualTo(range("2024-02-01", "2024-02-29"));
        Range custom = resolve("{\"from\":\"2026-10-15\",\"to\":\"2026-11-14\"}");
        assertThat(custom).isEqualTo(range("2026-10-15", "2026-11-14"));
        assertThat(custom.singleMonth()).isNull();
    }

    @Test
    @DisplayName("the most exact input wins: from and to, then month, then period")
    void precedence() throws Exception {
        assertThat(resolve("{\"period\":\"LAST_MONTH\",\"month\":\"2026-10\"}"))
                .isEqualTo(range("2026-10-01", "2026-10-31"));
        assertThat(
                        resolve(
                                "{\"period\":\"LAST_MONTH\",\"month\":\"2026-10\",\"from\":\"2026-01-01\",\"to\":\"2026-01-31\"}"))
                .isEqualTo(range("2026-01-01", "2026-01-31"));
    }

    @Test
    @DisplayName("half a range, a backwards range, more than a year, a bad month and an unknown period are refused")
    void refused() {
        assertThatThrownBy(() -> resolve("{\"from\":\"2026-10-01\"}"))
                .isInstanceOf(BadInput.class)
                .hasMessageContaining("go together");
        assertThatThrownBy(() -> resolve("{\"from\":\"2026-10-02\",\"to\":\"2026-10-01\"}"))
                .isInstanceOf(BadInput.class)
                .hasMessageContaining("on or after");
        assertThatThrownBy(() -> resolve("{\"from\":\"2025-01-01\",\"to\":\"2026-01-02\"}"))
                .isInstanceOf(BadInput.class)
                .hasMessageContaining("at most");
        assertThatThrownBy(() -> resolve("{\"month\":\"2026-13\"}"))
                .isInstanceOf(BadInput.class)
                .hasMessageContaining("YYYY-MM");
        assertThatThrownBy(() -> resolve("{\"period\":\"THIS_DECADE\"}")).isInstanceOf(BadInput.class);
    }

    @Test
    @DisplayName("a full year, leap day included, is allowed")
    void fullYearAllowed() throws Exception {
        assertThat(resolve("{\"from\":\"2024-01-01\",\"to\":\"2024-12-31\"}"))
                .isEqualTo(range("2024-01-01", "2024-12-31"));
    }

    @Test
    @DisplayName("the schema properties pass the tool schema check")
    void propertiesAreWellFormed() {
        assertThat(AiToolSchemaCheck.problems(AiToolInputs.schema(AiPeriods.properties())))
                .isEmpty();
    }
}
