package com.infinevo.core.guard;

import com.infinevo.core.document.DocumentService;
import com.infinevo.core.payinput.PayInputService;
import com.infinevo.core.setup.SetupStepChecker;
import com.infinevo.shared.audit.AuditController;
import com.infinevo.shared.audit.AuditQueryService;
import com.infinevo.shared.audit.AuditWriter;
import com.infinevo.shared.cache.RedisConfig;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.identity.UserProfileSyncService;
import java.util.UUID;
import org.mockito.Mockito;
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
 * The Spring context {@code PermissionGuardIT} runs in (W-11.2): every guarded core controller, over
 * HTTP, with the permission check wired the shipped way.
 *
 * <p>What it holds and why:
 *
 * <ul>
 *   <li>{@code com.infinevo.core.ai} - {@code AiStatusController} and the usage repository (W-114.1), so
 *       {@code SubscriptionAiIT} reads the status the switch sets over HTTP.
 *   <li>{@code com.infinevo.core.authz}, {@code .employee} and {@code .org} — the controllers under
 *       test, their services, and {@code PermissionReadServiceImpl} as the {@code ActionSource}.
 *   <li>{@link AuditController} and {@link AuditQueryService}, imported by name, with the
 *       {@code shared.audit} entity and repository — the real target of the {@code core.audit}
 *       navigation item, so {@code NavigationMatchesEnforcementIT} walks no stand-in (W-12.3).
 *       The audit <em>listener</em> is not imported, so no entity write is audited here. {@link AuditWriter}
 *       is, because the AI helper's action service writes its own rows through it (W-114.8).
 *   <li>{@code com.infinevo.core.portal} - {@code PortalController}, the real target of the {@code core.me}
 *       navigation item (D-75), so the catalogue check finds its {@code GET} and the walk calls it.
 *   <li>{@link RedisConfig}, imported by name — the real {@code CacheService} over the test Redis, so
 *       the version bump is exercised against the store every replica shares.
 *   <li>{@link UserProfileSyncService}, imported by name — what the default
 *       {@code UserAccountIdResolver} maps the token subject to a profile row through.
 *   <li>{@code AuthzAutoConfiguration} and {@code TenantBindingAutoConfiguration} arrive by
 *       auto-configuration, as they do in the applications.
 * </ul>
 *
 * <p><strong>Its own package, and it excludes every other {@code @SpringBootConfiguration}.</strong>
 * It scans {@code com.infinevo.core.authz}, where {@code AuthzTestApp} sits; picking that up would
 * register the authz repositories a second time — the collision {@code CoreFeatureTestApp} documents.
 * And it lives outside the three scanned packages so that neither {@code AuthzTestApp} nor
 * {@code CoreFeatureTestApp} finds it.
 */
@SpringBootConfiguration
@EnableAutoConfiguration
@ComponentScan(
        basePackages = {
            "com.infinevo.core.ai",
            "com.infinevo.core.approval",
            "com.infinevo.core.attendance",
            "com.infinevo.core.authz",
            "com.infinevo.core.employee",
            "com.infinevo.core.holiday",
            "com.infinevo.core.invitation",
            "com.infinevo.core.leave",
            "com.infinevo.core.letter",
            "com.infinevo.core.lop",
            "com.infinevo.core.navigation",
            "com.infinevo.core.onboarding",
            "com.infinevo.core.org",
            "com.infinevo.core.portal",
            "com.infinevo.core.setup",
            "com.infinevo.core.subscription",
            "com.infinevo.core.tenant",
            "com.infinevo.core.user",
            "com.infinevo.core.wfh"
        },
        excludeFilters = {
            @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
            @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = SpringBootConfiguration.class)
        })
@EntityScan(
        basePackages = {
            "com.infinevo.core.ai",
            "com.infinevo.core.approval",
            "com.infinevo.core.attendance",
            "com.infinevo.core.authz",
            "com.infinevo.core.employee",
            "com.infinevo.core.holiday",
            "com.infinevo.core.invitation",
            "com.infinevo.core.leave",
            "com.infinevo.core.letter",
            "com.infinevo.core.lop",
            "com.infinevo.core.onboarding",
            "com.infinevo.core.org",
            "com.infinevo.core.setup",
            "com.infinevo.core.subscription",
            "com.infinevo.core.wfh",
            "com.infinevo.shared.audit",
            "com.infinevo.shared.identity"
        })
@EnableJpaRepositories(
        basePackages = {
            "com.infinevo.core.ai",
            "com.infinevo.core.approval",
            "com.infinevo.core.attendance",
            "com.infinevo.core.authz",
            "com.infinevo.core.employee",
            "com.infinevo.core.holiday",
            "com.infinevo.core.invitation",
            "com.infinevo.core.leave",
            "com.infinevo.core.letter",
            "com.infinevo.core.lop",
            "com.infinevo.core.onboarding",
            "com.infinevo.core.org",
            "com.infinevo.core.setup",
            "com.infinevo.core.subscription",
            "com.infinevo.core.wfh",
            "com.infinevo.shared.audit",
            "com.infinevo.shared.identity"
        })
@Import({
    RedisConfig.class,
    UserProfileSyncService.class,
    AuditController.class,
    AuditQueryService.class,
    AuditWriter.class
})
public class PermissionGuardTestApp {

    @Bean
    public PayInputService payInputService() {
        return Mockito.mock(PayInputService.class);
    }

    /** W-102: the onboarding service checks a submitted document; {@code core.document} is not scanned here. */
    @Bean
    public com.infinevo.core.document.DocumentRepository documentRepository() {
        return Mockito.mock(com.infinevo.core.document.DocumentRepository.class);
    }

    @Bean
    public DocumentService documentService() {
        return Mockito.mock(DocumentService.class);
    }

    /** W-124.4: the letter services email a link; {@code core.document} and {@code core.notification} are not scanned. Fallbacks: a test
     * that brings its own (NavigationBrandingIT's links) wins. */
    @Bean
    @org.springframework.context.annotation.Fallback
    public com.infinevo.core.document.DocumentLinkService letterTestDocumentLinks() {
        com.infinevo.core.document.DocumentLinkService links =
                Mockito.mock(com.infinevo.core.document.DocumentLinkService.class);
        // A real-looking link, so screens that sign a logo or a file (TenantProfileIT) still get one.
        com.infinevo.core.document.DocumentLinkService.SignedLink link =
                new com.infinevo.core.document.DocumentLinkService.SignedLink(
                        "https://test.invalid/d/token", java.time.Instant.parse("2099-01-01T00:00:00Z"));
        Mockito.when(links.signedLink(Mockito.any())).thenReturn(link);
        Mockito.when(links.signedLink(Mockito.any(), Mockito.any())).thenReturn(link);
        return links;
    }

    @Bean
    @org.springframework.context.annotation.Fallback
    public com.infinevo.core.notification.NotificationService letterTestNotifications() {
        return Mockito.mock(com.infinevo.core.notification.NotificationService.class);
    }

    @Bean
    SetupStepChecker payScheduleChecker() {
        return stubChecker("PAY_SCHEDULE");
    }

    @Bean
    SetupStepChecker priorPayrollChecker() {
        return stubChecker("PRIOR_PAYROLL");
    }

    @Bean
    SetupStepChecker salaryComponentsChecker() {
        return stubChecker("SALARY_COMPONENTS");
    }

    @Bean
    SetupStepChecker epfChecker() {
        return stubChecker("EPF");
    }

    @Bean
    SetupStepChecker esiChecker() {
        return stubChecker("ESI");
    }

    @Bean
    SetupStepChecker ptaxChecker() {
        return stubChecker("PROFESSIONAL_TAX");
    }

    private static SetupStepChecker stubChecker(String code) {
        return new SetupStepChecker() {
            @Override
            public String code() {
                return code;
            }

            @Override
            public PlatformModule module() {
                return PlatformModule.PAYROLL;
            }

            @Override
            public boolean isComplete(UUID tenantId) {
                return false;
            }
        };
    }
}
