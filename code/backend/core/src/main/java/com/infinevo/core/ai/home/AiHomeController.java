package com.infinevo.core.ai.home;

import com.infinevo.core.ai.AiAccessGate;
import com.infinevo.core.ai.AiDisabledException;
import com.infinevo.core.ai.AiErrorResponses;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.error.ApiErrorResponse;
import java.util.Objects;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/ai/home} (W-114.37): role home tiles and attention count for the AI helper. */
@RestController
@RequestMapping("/api/v1/ai")
public class AiHomeController {

    private final AiAccessGate accessGate;
    private final AiHomeService homeService;

    public AiHomeController(AiAccessGate accessGate, AiHomeService homeService) {
        this.accessGate = Objects.requireNonNull(accessGate, "accessGate must not be null");
        this.homeService = Objects.requireNonNull(homeService, "homeService must not be null");
    }

    @GetMapping("/home")
    @RequiresAction("core.ai.use")
    public AiHomeResponse home() {
        if (!accessGate.status().enabled()) {
            throw new AiDisabledException();
        }
        return homeService.homeForCaller();
    }

    @ExceptionHandler(AiDisabledException.class)
    public ResponseEntity<ApiErrorResponse> disabled(AiDisabledException ex) {
        return AiErrorResponses.disabled(ex);
    }
}
