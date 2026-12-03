package com.infinevo.core.letter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.notification.NotificationService;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.core.tenant.TenantProfileResponse;
import com.infinevo.core.tenant.TenantProfileService;
import com.infinevo.shared.cache.RedisConfig;
import com.infinevo.shared.identity.UserProfileSyncService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * The letter tests' context (W-124.4): the document store's shape ({@code DocumentTestApp}) plus
 * {@code core.letter}, a stand-in salary revision provider, and mocks for what core.letter reads from packages not
 * scanned here: the tenant profile, the tenant clock and notifications.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@ComponentScan(
        basePackages = {
            "com.infinevo.core.document",
            "com.infinevo.core.authz",
            "com.infinevo.core.employee",
            "com.infinevo.core.org",
            "com.infinevo.core.letter"
        },
        excludeFilters = {
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = SpringBootConfiguration.class)
        })
@EntityScan(
        basePackages = {
            "com.infinevo.core.document",
            "com.infinevo.core.authz",
            "com.infinevo.core.employee",
            "com.infinevo.core.org",
            "com.infinevo.core.letter",
            "com.infinevo.shared.identity"
        })
@EnableJpaRepositories(
        basePackages = {
            "com.infinevo.core.document",
            "com.infinevo.core.authz",
            "com.infinevo.core.employee",
            "com.infinevo.core.org",
            "com.infinevo.core.letter",
            "com.infinevo.shared.identity"
        })
@Import({RedisConfig.class, UserProfileSyncService.class})
public class LetterTestApp {

    @Bean
    TenantProfileService tenantProfileService() {
        TenantProfileService profile = mock(TenantProfileService.class);
        when(profile.current()).thenReturn(new TenantProfileResponse("Acme Letters", null, null, null));
        return profile;
    }

    @Bean
    TenantClock tenantClock() {
        TenantClock clock = mock(TenantClock.class);
        when(clock.today()).thenReturn(LocalDate.of(2026, 12, 3));
        when(clock.zone()).thenReturn(ZoneId.of("Asia/Kolkata"));
        return clock;
    }

    @Bean
    NotificationService notificationService() {
        return mock(NotificationService.class);
    }

    @Bean
    FakeRevisionFields fakeRevisionFields() {
        return new FakeRevisionFields();
    }

    /** A salary revision provider whose subjects the test registers: subject id to employee id. */
    static class FakeRevisionFields implements LetterFieldProvider {

        final Map<UUID, UUID> subjects = new ConcurrentHashMap<>();

        @Override
        public LetterType type() {
            return LetterType.SALARY_REVISION;
        }

        @Override
        public List<LetterField> fields() {
            return List.of(
                    LetterField.text("new_ctc", "New CTC", "₹ 6,50,000"),
                    LetterField.table("salary_table", "Salary table", "components"));
        }

        @Override
        public LetterValues sample() {
            return values("₹ 6,50,000", null);
        }

        @Override
        public LetterValues values(UUID subjectId) {
            UUID employeeId = subjects.get(subjectId);
            if (employeeId == null) {
                throw new LetterErrors.NotFound("No salary version " + subjectId);
            }
            return values("₹ 7,20,000", employeeId);
        }

        private static LetterValues values(String ctc, UUID employeeId) {
            return new LetterValues(
                    employeeId,
                    "Salary revision 2026-04-01",
                    Map.of("new_ctc", ctc),
                    Map.of(
                            "salary_table",
                            new LetterTable(
                                    List.of("Component", "Monthly", "Yearly"),
                                    List.of(LetterTable.Row.total("Total CTC", "₹ 60,000", ctc)))));
        }
    }
}
