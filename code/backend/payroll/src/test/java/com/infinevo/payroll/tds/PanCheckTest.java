package com.infinevo.payroll.tds;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.4 §7: the one PAN check the Form 138 file and the no-PAN floor share. */
class PanCheckTest {

    @Test
    @DisplayName("null and blank are not valid")
    void nullAndBlank() {
        assertThat(PanCheck.valid(null)).isFalse();
        assertThat(PanCheck.valid("")).isFalse();
        assertThat(PanCheck.valid("   ")).isFalse();
        assertThat(PanCheck.normalised(null)).isNull();
    }

    @Test
    @DisplayName("lower case with spaces is trimmed and upper-cased, and valid")
    void lowerCaseTrimmed() {
        assertThat(PanCheck.valid("  abcde1234f ")).isTrue();
        assertThat(PanCheck.normalised("  abcde1234f ")).isEqualTo("ABCDE1234F");
    }

    @Test
    @DisplayName("nine characters, or the wrong shape, are not valid")
    void malformed() {
        assertThat(PanCheck.valid("ABCDE1234")).isFalse();
        assertThat(PanCheck.valid("ABCDE12345")).isFalse();
        assertThat(PanCheck.valid("ABCD11234F")).isFalse();
        assertThat(PanCheck.valid("ABCDE1234FG")).isFalse();
        assertThat(PanCheck.normalised("ABCDE1234")).isNull();
    }

    @Test
    @DisplayName("a well-formed PAN is valid and comes back unchanged")
    void valid() {
        assertThat(PanCheck.valid("ABCDE1234F")).isTrue();
        assertThat(PanCheck.normalised("ABCDE1234F")).isEqualTo("ABCDE1234F");
    }
}
