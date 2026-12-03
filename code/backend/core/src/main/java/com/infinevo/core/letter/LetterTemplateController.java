package com.infinevo.core.letter;

import com.infinevo.shared.authz.RequiresAction;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Settings → Letter templates (W-124.4). Reading the list is open to whoever issues letters, to pick one. */
@RestController
@RequestMapping("/api/v1/letter-templates")
public class LetterTemplateController {

    static final String MANAGE = "core.letter_template.manage";
    static final String ISSUE = "core.letter.issue";

    private final LetterTemplateService service;

    public LetterTemplateController(LetterTemplateService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping("/types")
    @RequiresAction(value = MANAGE, anyOf = ISSUE)
    public List<LetterTypeResponse> types() {
        return service.types();
    }

    @GetMapping
    @RequiresAction(value = MANAGE, anyOf = ISSUE)
    public List<LetterTemplateResponse> list(
            @RequestParam(value = "letterType", required = false) LetterType letterType,
            @RequestParam(value = "includeRetired", defaultValue = "false") boolean includeRetired) {
        return service.list(letterType, includeRetired);
    }

    @GetMapping("/{id}")
    @RequiresAction(MANAGE)
    public LetterTemplateResponse get(@PathVariable("id") UUID id) {
        return service.get(id);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresAction(MANAGE)
    public LetterTemplateResponse createEditor(@RequestBody LetterTemplateRequest request) {
        return service.createEditor(request);
    }

    @PostMapping(value = "/word", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresAction(MANAGE)
    public LetterTemplateResponse createWord(
            @RequestPart("file") MultipartFile file,
            @RequestParam("letterType") LetterType letterType,
            @RequestParam("name") String name,
            @RequestParam(value = "signatoryName", required = false) String signatoryName,
            @RequestParam(value = "signatoryTitle", required = false) String signatoryTitle,
            @RequestParam(value = "isDefault", required = false) Boolean isDefault)
            throws IOException {
        return service.createWord(
                new LetterTemplateRequest(letterType, name, null, null, null, signatoryName, signatoryTitle, isDefault),
                file.getOriginalFilename(),
                bounded(file));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequiresAction(MANAGE)
    public LetterTemplateResponse update(@PathVariable("id") UUID id, @RequestBody LetterTemplateRequest request) {
        return service.update(id, request);
    }

    @PutMapping(value = "/{id}/word", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresAction(MANAGE)
    public LetterTemplateResponse replaceWord(@PathVariable("id") UUID id, @RequestPart("file") MultipartFile file)
            throws IOException {
        return service.replaceWord(id, file.getOriginalFilename(), bounded(file));
    }

    @PutMapping(value = "/{id}/letterhead", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresAction(MANAGE)
    public LetterTemplateResponse setLetterhead(@PathVariable("id") UUID id, @RequestPart("file") MultipartFile file)
            throws IOException {
        return service.setLetterhead(id, file.getOriginalFilename(), bounded(file));
    }

    @DeleteMapping("/{id}/letterhead")
    @RequiresAction(MANAGE)
    public LetterTemplateResponse removeLetterhead(@PathVariable("id") UUID id) {
        return service.setLetterhead(id, null, null);
    }

    @PostMapping("/{id}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    @RequiresAction(MANAGE)
    public LetterTemplateResponse copy(@PathVariable("id") UUID id) {
        return service.copy(id);
    }

    @PostMapping("/{id}/retire")
    @RequiresAction(MANAGE)
    public LetterTemplateResponse retire(@PathVariable("id") UUID id) {
        return service.retire(id);
    }

    @PostMapping("/{id}/restore")
    @RequiresAction(MANAGE)
    public LetterTemplateResponse restore(@PathVariable("id") UUID id) {
        return service.restore(id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction(MANAGE)
    public void delete(@PathVariable("id") UUID id) {
        service.delete(id);
    }

    @GetMapping("/{id}/sample")
    @RequiresAction(MANAGE)
    public ResponseEntity<byte[]> sample(@PathVariable("id") UUID id) {
        return LetterFiles.body(service.sample(id));
    }

    @PostMapping(value = "/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    @RequiresAction(MANAGE)
    public ResponseEntity<byte[]> preview(@RequestBody LetterPreviewRequest request) {
        return LetterFiles.body(service.preview(request));
    }

    @GetMapping("/{id}/word")
    @RequiresAction(MANAGE)
    public ResponseEntity<byte[]> wordFile(@PathVariable("id") UUID id) {
        return LetterFiles.body(service.wordFile(id));
    }

    private static byte[] bounded(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new LetterErrors.Invalid("file", "Choose a file");
        }
        if (file.getSize() > DocxFiller.MAX_BYTES) {
            throw new LetterErrors.Invalid("file", "The file must be under 5 MB");
        }
        return file.getBytes();
    }
}
