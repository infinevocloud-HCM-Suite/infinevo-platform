package com.infinevo.core.org;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/employment-types} (W-125.1, spec section 4) — the designation endpoints
 * ({@link DesignationController}) plus {@code POST /{id}/default}, which moves the company default.
 * Write needs {@code core.org.manage}; the list also opens to {@code core.org.read}, as designations.
 */
@RestController
@RequestMapping("/api/v1/employment-types")
public class EmploymentTypeController extends OrgMasterController {

    private final EmploymentTypeService employmentTypeService;

    public EmploymentTypeController(EmploymentTypeService employmentTypeService) {
        this.employmentTypeService =
                Objects.requireNonNull(employmentTypeService, "employmentTypeService must not be null");
    }

    @PostMapping
    @RequiresAction("core.org.manage")
    public ResponseEntity<EmploymentTypeResponse> create(@RequestBody EmploymentTypeRequest request) {
        EmploymentTypeResponse created = employmentTypeService.create(request);
        return ResponseEntity.created(URI.create("/api/v1/employment-types/" + created.id()))
                .body(created);
    }

    /**
     * @param activeOnly true to leave out the types an administrator has retired — what the Add employee
     *     form asks for
     */
    @GetMapping
    @RequiresAction(value = "core.org.manage", anyOf = "core.org.read")
    public List<EmploymentTypeResponse> list(
            @RequestParam(name = "activeOnly", defaultValue = "false") boolean activeOnly) {
        return employmentTypeService.list(activeOnly);
    }

    @PutMapping("/{id}")
    @RequiresAction("core.org.manage")
    public EmploymentTypeResponse update(@PathVariable("id") UUID id, @RequestBody EmploymentTypeRequest request) {
        return employmentTypeService.update(id, request);
    }

    /** Makes this type the company default; the previous default is cleared in the same transaction. */
    @PostMapping("/{id}/default")
    @RequiresAction("core.org.manage")
    public EmploymentTypeResponse makeDefault(@PathVariable("id") UUID id) {
        return employmentTypeService.makeDefault(id);
    }

    /** {@code 204}; {@code 409} while an employee holds the type or while it is the company default. */
    @DeleteMapping("/{id}")
    @RequiresAction("core.org.manage")
    public ResponseEntity<Void> delete(@PathVariable("id") UUID id) {
        employmentTypeService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(EmploymentTypeService.DefaultTypeException.class)
    public ResponseEntity<ApiErrorResponse> handleDefaultType(EmploymentTypeService.DefaultTypeException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, e.getMessage(), traceId()));
    }
}
