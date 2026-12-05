package com.infinevo.core.org;

import static com.infinevo.core.org.OrgTestSchema.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.core.CoreFeatureTestApp;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-125.1 review F-1 — an update racing {@code makeDefault} on the same type cannot leave a company with no default,
 * against real PostgreSQL as {@code app_user}.
 *
 * <p>Two transactions on two threads. The first runs {@code makeDefault(CONTRACT)} inside an outer transaction and
 * holds it open; the second runs {@code update(CONTRACT, ...)}. The test waits until Postgres reports the second
 * backend waiting on a lock ({@code pg_locks}), then lets the first commit. Without the row lock the second would read CONTRACT as not
 * the default (a plain read does not wait), and its whole-row write would put {@code is_default = false} back over the
 * committed move: no default at all. With it, the second reads CONTRACT after the move and keeps the flag.
 *
 * <p>Seeded types are shared with {@link EmploymentTypeRlsIT}; {@link #restore} puts tenant A's back as seeded.
 */
// Two transactions at once, plus headroom: the test default pool of 2 would make the second wait on Hikari, not
// Postgres.
@SpringBootTest(classes = CoreFeatureTestApp.class, properties = "spring.datasource.hikari.maximum-pool-size=4")
class EmploymentTypeConcurrencyIT extends AbstractIntegrationTest {

    private static final long WAIT_SECONDS = 30;

    @Autowired
    private EmploymentTypeService employmentTypeService;

    @Autowired
    private PlatformTransactionManager txManager;

    private UUID contract;
    private String contractName;
    private ExecutorService pool;

    @BeforeAll
    static void applySchema() throws Exception {
        OrgTestSchema.apply();
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        OrgTestSchema.clearAll();
    }

    @BeforeEach
    void seed() throws Exception {
        TenantContext.clear();
        OrgTestSchema.seedTenants();
        OrgTestSchema.clearAll();
        try (Connection conn = OrgTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT core.seed_employment_types(?)")) {
            ps.setObject(1, TENANT_A);
            ps.execute();
        }
        restore();
        contract = typeId("CONTRACT");
        contractName = (String) OrgTestSchema.readColumn("employment_type", contract, "name");
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() throws Exception {
        pool.shutdownNow();
        pool.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
        TenantContext.clear();
        restore();
    }

    @Test
    @DisplayName("A rename that waits on Make default keeps the moved flag: the company still has exactly one default")
    void renameRacingMakeDefaultKeepsOneDefault() throws Exception {
        Future<EmploymentTypeResponse> rename = raceAgainstMakeDefault(() -> employmentTypeService.update(
                contract, new EmploymentTypeRequest("CONTRACT", "Contractor", null, null)));

        EmploymentTypeResponse renamed = rename.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(renamed.name()).isEqualTo("Contractor");
        assertThat(renamed.defaultType()).isTrue();
        assertThat(defaultCodes()).containsExactly("CONTRACT");
    }

    @Test
    @DisplayName("A deactivate that waits on Make default sees the new default and is refused; one default remains")
    void deactivateRacingMakeDefaultIsRefused() throws Exception {
        Future<EmploymentTypeResponse> deactivate = raceAgainstMakeDefault(() -> employmentTypeService.update(
                contract, new EmploymentTypeRequest("CONTRACT", contractName, null, false)));

        assertThatThrownBy(() -> deactivate.get(WAIT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(EmploymentTypeService.DefaultTypeException.class)
                .hasMessageContaining("cannot be made inactive");
        assertThat(defaultCodes()).containsExactly("CONTRACT");
        assertThat(OrgTestSchema.readColumn("employment_type", contract, "is_active"))
                .isEqualTo(true);
    }

    /**
     * Runs {@code makeDefault(CONTRACT)} in a transaction held open on one thread, starts {@code write} on another, waits
     * until Postgres shows that write blocked on a lock, then commits the first. Returns the write's outcome.
     */
    private <T> Future<T> raceAgainstMakeDefault(Callable<T> write) throws Exception {
        CountDownLatch moved = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> holder = pool.submit(() -> asTenantA(() -> {
            new TransactionTemplate(txManager).executeWithoutResult(status -> {
                employmentTypeService.makeDefault(contract);
                moved.countDown();
                try {
                    release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            });
            return null;
        }));
        assertThat(moved.await(WAIT_SECONDS, TimeUnit.SECONDS))
                .as("makeDefault reached its open transaction")
                .isTrue();

        int before = lockWaiters();
        Future<T> writer = pool.submit(() -> asTenantA(write));
        try {
            awaitLockWaiter(before);
            assertThat(writer.isDone())
                    .as("the update must wait for the open makeDefault transaction")
                    .isFalse();
        } finally {
            release.countDown();
        }
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);
        return writer;
    }

    private static <T> T asTenantA(Callable<T> work) throws Exception {
        TenantContext.set(TENANT_A);
        try {
            return work.call();
        } finally {
            TenantContext.clear();
        }
    }

    /** Polls {@code pg_locks} until one more backend waits on a lock — the update, on the locked row. */
    private static void awaitLockWaiter(int before) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (lockWaiters() <= before) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the update never waited on the row lock held by makeDefault");
            }
            Thread.sleep(50);
        }
    }

    private static int lockWaiters() throws SQLException {
        try (Connection conn = OrgTestSchema.migrationConnection();
                // pg_locks, not pg_stat_activity: it is readable without pg_read_all_stats. A row-lock wait
                // shows as an ungranted transactionid lock held by the makeDefault transaction.
                PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM pg_locks WHERE NOT granted");
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static List<String> defaultCodes() throws SQLException {
        try (Connection conn = OrgTestSchema.migrationConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT code FROM core.employment_type WHERE tenant_id = ? AND is_default ORDER BY code")) {
            ps.setObject(1, TENANT_A);
            List<String> codes = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    codes.add(rs.getString(1));
                }
            }
            return codes;
        }
    }

    /** Tenant A's types as seeded: PERMANENT the one default, CONTRACT active under its seeded name. */
    private void restore() throws SQLException {
        try (Connection conn = OrgTestSchema.migrationConnection()) {
            try (PreparedStatement clear =
                    conn.prepareStatement("UPDATE core.employment_type SET is_default = false WHERE tenant_id = ?")) {
                clear.setObject(1, TENANT_A);
                clear.executeUpdate();
            }
            try (PreparedStatement set = conn.prepareStatement("UPDATE core.employment_type SET is_default = true"
                    + " WHERE tenant_id = ? AND code = 'PERMANENT'")) {
                set.setObject(1, TENANT_A);
                set.executeUpdate();
            }
            if (contract != null && contractName != null) {
                try (PreparedStatement back = conn.prepareStatement(
                        "UPDATE core.employment_type SET name = ?, is_active = true WHERE id = ?")) {
                    back.setString(1, contractName);
                    back.setObject(2, contract);
                    back.executeUpdate();
                }
            }
        }
    }

    private static UUID typeId(String code) throws SQLException {
        try (Connection conn = OrgTestSchema.migrationConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT id FROM core.employment_type WHERE tenant_id = ? AND code = ?")) {
            ps.setObject(1, TENANT_A);
            ps.setString(2, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalStateException("no type " + code + " in " + TENANT_A);
                }
                return rs.getObject(1, UUID.class);
            }
        }
    }
}
