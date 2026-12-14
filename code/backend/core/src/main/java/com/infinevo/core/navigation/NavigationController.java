package com.infinevo.core.navigation;

import com.infinevo.shared.authz.RequiresAction;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes {@code GET /api/v1/navigation} for the authenticated user and bound tenant (W-12.3).
 *
 * <p>Every signed-in user has a menu (12-core-contracts.md §2); no {@code @RequiresAction}
 * gates the endpoint itself. Items inside are filtered by module entitlement and held action codes.
 */
@RestController
@RequestMapping("/api/v1/navigation")
public class NavigationController {

    private final NavigationService navigationService;

    public NavigationController(NavigationService navigationService) {
        this.navigationService = Objects.requireNonNull(navigationService, "navigationService must not be null");
    }

    @GetMapping
    public ResponseEntity<NavigationResponse> getNavigation() {
        return ResponseEntity.ok(navigationService.navigation());
    }

    /**
     * Live menu preview for the Role Builder (W-126.2): returns screen labels and paths unlocked by
     * {@code actions} within the bound tenant's module entitlements.
     */
    @GetMapping("/preview")
    @RequiresAction("core.role.manage")
    public List<NavigationPreviewItem> preview(@RequestParam(name = "actions", required = false) List<String> actions) {
        Set<String> requested = actions == null
                ? Set.of()
                : actions.stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        return navigationService.preview(requested);
    }
}
