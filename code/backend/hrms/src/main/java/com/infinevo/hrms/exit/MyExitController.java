package com.infinevo.hrms.exit;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in employee's own resignation (W-103 §9, {@code /api/v1/me/exit}). */
@RestController
@RequestMapping(MyExitController.BASE)
@RequiresModule(PlatformModule.HRMS)
public class MyExitController extends ExitControllerSupport {

    static final String BASE = "/api/v1/me/exit";

    private final ExitService exitService;
    private final ExitLetterService letterService;

    public MyExitController(ExitService exitService, ExitLetterService letterService) {
        this.exitService = Objects.requireNonNull(exitService, "exitService must not be null");
        this.letterService = Objects.requireNonNull(letterService, "letterService must not be null");
    }

    @GetMapping
    @RequiresAction("hrms.exit.read_own")
    public MyExitResponse mine() {
        return exitService.mine();
    }

    @PostMapping
    @RequiresAction("hrms.exit.submit_own")
    public ResponseEntity<ExitResponse> resign(@RequestBody(required = false) ResignRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(exitService.resign(request));
    }

    @PostMapping("/withdraw")
    @RequiresAction("hrms.exit.submit_own")
    public ExitResponse withdraw() {
        return exitService.withdraw();
    }

    /** W-103.5: the leaver's own experience or relieving letter, once its rule allows. */
    @GetMapping("/letters/{kind}")
    @RequiresAction("hrms.exit.read_own")
    public ExitLetterResponse ownLetter(@PathVariable("kind") String kind) {
        return letterService.ownLetter(kind);
    }
}
