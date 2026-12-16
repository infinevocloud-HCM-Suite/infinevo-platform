package com.infinevo.core.ai.home;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.ai.starter.AiStarter;
import com.infinevo.core.ai.starter.AiStarterService;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class AiHomeServiceTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "none")
                .subject(USER_ID.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void ordersByCountDescendingCapsAtSixFillsWithStartersAndSkipsThrowingProvider() {
        AiStarterService starters = mock(AiStarterService.class);
        EmployeeService employees = mock(EmployeeService.class);
        when(employees.currentEmployee()).thenReturn(Optional.empty());
        when(starters.forCaller())
                .thenReturn(List.of(
                        new AiStarter("s1", "Starter 1", "p1", AiStarter.Kind.QUESTION, "t1", null, "g1", List.of()),
                        new AiStarter("s2", "Starter 2", "p2", AiStarter.Kind.QUESTION, "t2", null, "g1", List.of()),
                        new AiStarter("s3", "Starter 3", "p3", AiStarter.Kind.TASK, "t3", null, "g1", List.of()),
                        new AiStarter("s4", "Starter 4", "p4", AiStarter.Kind.QUESTION, "t4", null, "g1", List.of()),
                        new AiStarter("s5", "Starter 5", "p5", AiStarter.Kind.QUESTION, "t5", null, "g1", List.of())));

        AiHomeTileProvider failing = ctx -> {
            throw new IllegalStateException("boom");
        };
        AiHomeTileProvider p1 = ctx -> List.of(
                new AiHomeTile("small", "Small", 1, "h1", AiHomeTile.Kind.OPEN_SCREEN, null, "/a"),
                new AiHomeTile("zero", "Zero", 0, "h0", AiHomeTile.Kind.OPEN_SCREEN, null, "/b"));
        AiHomeTileProvider p2 =
                ctx -> List.of(new AiHomeTile("big", "Big", 4, "h4", AiHomeTile.Kind.OPEN_SCREEN, null, "/c"));

        AiHomeService service = new AiHomeService(List.of(failing, p1, p2), starters, employees);
        AiHomeResponse res = service.homeForCaller();

        assertThat(res.attention()).isEqualTo(5);
        assertThat(res.tiles()).hasSize(6);
        assertThat(res.tiles().get(0).id()).isEqualTo("big");
        assertThat(res.tiles().get(1).id()).isEqualTo("small");
        assertThat(res.tiles().get(2).id()).isEqualTo("zero");
        assertThat(res.tiles().get(3).id()).isEqualTo("s1");
        assertThat(res.tiles().get(5).id()).isEqualTo("s3");
    }

    @Test
    void attentionCountsOverlappingTilesOnce() {
        AiStarterService starters = mock(AiStarterService.class);
        EmployeeService employees = mock(EmployeeService.class);
        when(employees.currentEmployee()).thenReturn(Optional.empty());
        when(starters.forCaller()).thenReturn(List.of());
        // 2 pending claims: the approvals tile counts them; the claims tile and the run's
        // waiting-claim check add nothing more. The run has 1 other check.
        AiHomeTileProvider approvals = ctx -> List.of(
                new AiHomeTile("approvals-pending", "Approve", 2, "h", AiHomeTile.Kind.OPEN_SCREEN, null, "/a"));
        AiHomeTileProvider payroll = ctx -> List.of(
                new AiHomeTile("payroll-claims-approve", "Claims", 2, "h", AiHomeTile.Kind.OPEN_SCREEN, null, "/c", 0),
                new AiHomeTile("payroll-run", "Run", 2, "h", AiHomeTile.Kind.OPEN_SCREEN, null, "/r", 1));

        AiHomeResponse res = new AiHomeService(List.of(approvals, payroll), starters, employees).homeForCaller();

        assertThat(res.attention()).isEqualTo(3);
        assertThat(res.tiles()).extracting(AiHomeTile::count).containsExactly(2, 2, 2);
    }

    @Test
    void homeForCallerOpensNoSharedTransaction() throws NoSuchMethodException {
        // A provider that fails inside its own @Transactional service must not mark a shared
        // transaction rollback-only and fail the whole home view on commit.
        assertThat(AiHomeService.class
                        .getMethod("homeForCaller")
                        .isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class))
                .isFalse();
        assertThat(AiHomeService.class.isAnnotationPresent(
                        org.springframework.transaction.annotation.Transactional.class))
                .isFalse();
    }
}
