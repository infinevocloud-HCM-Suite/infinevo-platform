package com.infinevo.core.ai.home;

import com.infinevo.core.ai.AiCaller;
import com.infinevo.core.ai.AiToolContext;
import com.infinevo.core.ai.starter.AiStarter;
import com.infinevo.core.ai.starter.AiStarterService;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Builds the caller's AI helper home tiles (W-114.37): provider tiles sorted by live count descending, filled up to
 * {@value #MAX_TILES} with the caller's role starters.
 */
@Service
public class AiHomeService {

    static final int MAX_TILES = 6;
    private static final Logger log = LoggerFactory.getLogger(AiHomeService.class);

    private final List<AiHomeTileProvider> providers;
    private final AiStarterService starterService;
    private final EmployeeService employeeService;

    @Autowired
    public AiHomeService(
            List<AiHomeTileProvider> providers, AiStarterService starterService, EmployeeService employeeService) {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
        this.starterService = Objects.requireNonNull(starterService, "starterService must not be null");
        this.employeeService = Objects.requireNonNull(employeeService, "employeeService must not be null");
    }

    /**
     * Deliberately not {@code @Transactional}: each provider calls services with their own transaction,
     * so one that fails rolls back alone and is skipped, instead of marking a shared transaction
     * rollback-only and failing the whole home view on commit.
     */
    public AiHomeResponse homeForCaller() {
        UUID tenantId = TenantContext.require();
        UUID userId = AiCaller.currentUserId()
                .orElseThrow(() -> new AccessDeniedException("No signed-in user with a UUID subject"));
        UUID employeeId =
                employeeService.currentEmployee().map(EmployeeResponse::id).orElse(null);
        AiToolContext context = new AiToolContext(tenantId, userId, employeeId);

        List<AiHomeTile> collected = new ArrayList<>();
        for (AiHomeTileProvider provider : providers) {
            try {
                List<AiHomeTile> produced = provider.tilesFor(context);
                if (produced != null) {
                    collected.addAll(produced);
                }
            } catch (RuntimeException ex) {
                log.warn(
                        "Skipping failing AiHomeTileProvider {}: {}",
                        provider.getClass().getSimpleName(),
                        ex.getMessage());
            }
        }

        collected.sort(
                Comparator.comparingInt((AiHomeTile t) -> positiveCount(t)).reversed());

        List<AiHomeTile> result = new ArrayList<>(MAX_TILES);
        Set<String> seenIds = new HashSet<>();
        for (AiHomeTile tile : collected) {
            if (result.size() >= MAX_TILES) {
                break;
            }
            if (tile != null && tile.id() != null && seenIds.add(tile.id())) {
                result.add(tile);
            }
        }

        if (result.size() < MAX_TILES) {
            List<AiStarter> starters = starterService.forCaller();
            for (AiStarter starter : starters) {
                if (result.size() >= MAX_TILES) {
                    break;
                }
                if (seenIds.add(starter.id())) {
                    result.add(new AiHomeTile(
                            starter.id(), starter.label(), null, null, AiHomeTile.Kind.ASK, starter.prompt(), null));
                }
            }
        }

        int attention = result.stream().mapToInt(AiHomeTile::attentionCount).sum();
        return new AiHomeResponse(List.copyOf(result), attention);
    }

    private static int positiveCount(AiHomeTile tile) {
        return tile != null && tile.count() != null && tile.count() > 0 ? tile.count() : 0;
    }
}
