package com.infinevo.core.authz;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Build guard (W-126.4): main code in {@code hrms/}, {@code payroll/} and {@code core/ai/} must never
 * branch on seeded role code string literals ({@code hr}, {@code payroll-officer}, {@code finance},
 * {@code tenant-admin}, {@code platform-admin}, or role-comparison literals for {@code manager}/{@code employee}).
 */
class NoRoleCodeCheckTest {

    private static final Pattern SEEDED_ROLE_LITERAL =
            Pattern.compile("\"(?:hr|payroll-officer|finance|tenant-admin|platform-admin)\""
                    + "|(?:equals|equalsIgnoreCase|contains)\\s*\\(\\s*\"(?:employee|manager)\"\\s*\\)"
                    + "|(?:ROLES|roles).*\"(?:employee|manager)\"");

    @Test
    @DisplayName("W-126.4: hrms/, payroll/ and core/ai/ main code contain no seeded role-code literals")
    void noSeededRoleCodeLiteralsInMainCode() throws IOException {
        Path backendRoot = locateBackendRoot();
        List<Path> roots = List.of(
                backendRoot.resolve("hrms/src/main/java"),
                backendRoot.resolve("payroll/src/main/java"),
                backendRoot.resolve("core/src/main/java/com/infinevo/core/ai"));

        List<String> violations = new ArrayList<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(root)) {
                List<Path> files =
                        walk.filter(p -> p.toString().endsWith(".java")).toList();
                for (Path file : files) {
                    List<String> lines = Files.readAllLines(file);
                    for (int i = 0; i < lines.size(); i++) {
                        String line = lines.get(i);
                        if (SEEDED_ROLE_LITERAL.matcher(line).find()) {
                            violations.add(backendRoot.relativize(file) + ":" + (i + 1) + ": " + line.trim());
                        }
                    }
                }
            }
        }
        assertThat(violations)
                .as("Seeded role code literals found in hrms/, payroll/ or core/ai/")
                .isEmpty();
    }

    private static Path locateBackendRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        if (Files.isDirectory(cwd.resolve("core/src/main/java"))) {
            return cwd;
        }
        if (Files.isDirectory(cwd.getParent().resolve("core/src/main/java"))) {
            return cwd.getParent();
        }
        throw new IllegalStateException("Cannot locate code/backend root from " + cwd);
    }
}
