package com.infinevo.core.letter;

import com.infinevo.core.document.DocumentKind;
import com.infinevo.core.document.DocumentService;
import com.infinevo.shared.tenant.TenantContext;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** W-124.4. See {@link LetterTemplateService}. */
@Service
@Transactional
public class LetterTemplateServiceImpl implements LetterTemplateService {

    static final int MAX_LETTERHEAD_BYTES = 5 * 1024 * 1024;
    private static final int NAME_MAX = 120;

    private final LetterTemplateRepository templates;
    private final LetterIssueRepository issues;
    private final DocumentService documents;
    private final LetterMaker maker;

    public LetterTemplateServiceImpl(
            LetterTemplateRepository templates,
            LetterIssueRepository issues,
            DocumentService documents,
            LetterMaker maker) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.issues = Objects.requireNonNull(issues, "issues must not be null");
        this.documents = Objects.requireNonNull(documents, "documents must not be null");
        this.maker = Objects.requireNonNull(maker, "maker must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<LetterTypeResponse> types() {
        return maker.types().stream()
                .map(type -> new LetterTypeResponse(type, type.label(), maker.fields(type)))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<LetterTemplateResponse> list(LetterType type, boolean includeRetired) {
        UUID tenantId = TenantContext.require();
        Map<UUID, Instant> lastUse = new HashMap<>();
        for (LetterIssueRepository.LastUse use : issues.lastUse(tenantId)) {
            lastUse.put(use.getTemplateId(), use.getLastIssuedAt());
        }
        return templates.findByTenantIdOrderByLetterTypeAscNameAsc(tenantId).stream()
                .filter(t -> type == null || t.getLetterType() == type)
                .filter(t -> includeRetired || !t.isRetired())
                .map(t -> response(t, lastUse.get(t.getId()), lastUse.containsKey(t.getId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public LetterTemplateResponse get(UUID id) {
        return response(find(id));
    }

    @Override
    public LetterTemplateResponse createEditor(LetterTemplateRequest request) {
        UUID tenantId = TenantContext.require();
        LetterType type = requireType(request);
        String body = LetterHtml.clean(request.bodyHtml());
        if (body.isBlank()) {
            throw new LetterErrors.Invalid("bodyHtml", "Write the letter before saving");
        }
        LetterTemplate t = new LetterTemplate(tenantId, type, LetterFormat.EDITOR, LetterActor.current());
        t.setBodyHtml(body);
        apply(t, request);
        return saveNew(t, request);
    }

    @Override
    public LetterTemplateResponse createWord(LetterTemplateRequest request, String fileName, byte[] docx) {
        UUID tenantId = TenantContext.require();
        LetterType type = requireType(request);
        DocxFiller.fieldsIn(docx);
        LetterTemplate t = new LetterTemplate(tenantId, type, LetterFormat.WORD, LetterActor.current());
        apply(t, request);
        t.setWordDocumentId(storeTemplateFile(wordName(fileName), docx));
        return saveNew(t, request);
    }

    @Override
    public LetterTemplateResponse update(UUID id, LetterTemplateRequest request) {
        LetterTemplate t = find(id);
        requireLive(t);
        if (request.bodyHtml() != null) {
            if (t.getFormat() != LetterFormat.EDITOR) {
                throw new LetterErrors.Invalid("bodyHtml", "A Word template is changed by uploading a new file");
            }
            String body = LetterHtml.clean(request.bodyHtml());
            if (body.isBlank()) {
                throw new LetterErrors.Invalid("bodyHtml", "The letter cannot be empty");
            }
            t.setBodyHtml(body);
        }
        apply(t, request);
        t.setUpdatedBy(LetterActor.current());
        if (Boolean.TRUE.equals(request.isDefault())) {
            makeDefault(t);
        } else if (Boolean.FALSE.equals(request.isDefault())) {
            t.setDefault(false);
        }
        return response(templates.save(t));
    }

    @Override
    public LetterTemplateResponse replaceWord(UUID id, String fileName, byte[] docx) {
        LetterTemplate t = find(id);
        requireLive(t);
        if (t.getFormat() != LetterFormat.WORD) {
            throw new LetterErrors.Invalid("file", "This template is written in the editor");
        }
        DocxFiller.fieldsIn(docx);
        t.setWordDocumentId(storeTemplateFile(wordName(fileName), docx));
        t.setUpdatedBy(LetterActor.current());
        return response(templates.save(t));
    }

    @Override
    public LetterTemplateResponse setLetterhead(UUID id, String fileName, byte[] content) {
        LetterTemplate t = find(id);
        requireLive(t);
        if (t.getFormat() != LetterFormat.EDITOR) {
            throw new LetterErrors.Invalid("file", "A Word template carries its letterhead inside the Word file");
        }
        if (content == null) {
            t.setLetterheadDocumentId(null);
        } else {
            if (content.length > MAX_LETTERHEAD_BYTES) {
                throw new LetterErrors.Invalid("file", "A letterhead must be under 5 MB");
            }
            String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
            if (!(name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".pdf"))) {
                throw new LetterErrors.Invalid("file", "A letterhead is a PNG, JPG or PDF file");
            }
            UUID documentId = storeTemplateFile(fileName, content);
            // Check it draws before keeping it: a broken file is refused now, not when a letter is issued.
            maker.renderEditor("<p>.</p>", documentId, t.getMarginTopMm(), t.getMarginBottomMm(), Map.of(), Map.of());
            t.setLetterheadDocumentId(documentId);
        }
        t.setUpdatedBy(LetterActor.current());
        return response(templates.save(t));
    }

    @Override
    public LetterTemplateResponse copy(UUID id) {
        LetterTemplate source = find(id);
        LetterTemplate t = new LetterTemplate(
                source.getTenantId(), source.getLetterType(), source.getFormat(), LetterActor.current());
        t.setName(uniqueCopyName(source));
        t.setBodyHtml(source.getBodyHtml());
        t.setWordDocumentId(source.getWordDocumentId());
        t.setLetterheadDocumentId(source.getLetterheadDocumentId());
        t.setMarginTopMm(source.getMarginTopMm());
        t.setMarginBottomMm(source.getMarginBottomMm());
        t.setSignatoryName(source.getSignatoryName());
        t.setSignatoryTitle(source.getSignatoryTitle());
        return response(templates.save(t));
    }

    @Override
    public LetterTemplateResponse retire(UUID id) {
        LetterTemplate t = find(id);
        t.setDefault(false);
        t.setRetired(true);
        t.setUpdatedBy(LetterActor.current());
        return response(templates.save(t));
    }

    @Override
    public LetterTemplateResponse restore(UUID id) {
        LetterTemplate t = find(id);
        if (!t.isRetired()) {
            return response(t);
        }
        if (templates.existsByTenantIdAndRetiredFalseAndNameIgnoreCaseAndIdNot(
                t.getTenantId(), t.getName(), t.getId())) {
            throw new LetterErrors.Conflict("Another template is called " + t.getName() + "; rename it first");
        }
        t.setRetired(false);
        t.setUpdatedBy(LetterActor.current());
        return response(templates.save(t));
    }

    @Override
    public void delete(UUID id) {
        LetterTemplate t = find(id);
        if (issues.existsByTenantIdAndTemplateId(t.getTenantId(), t.getId())) {
            throw new LetterErrors.Conflict("Letters were made from this template; retire it instead");
        }
        templates.delete(t);
    }

    @Override
    @Transactional(readOnly = true)
    public RenderedLetter sample(UUID id) {
        LetterTemplate t = find(id);
        LetterValues sample = maker.provider(t.getLetterType()).sample();
        Map<String, String> text = sampleText(sample, t.getSignatoryName(), t.getSignatoryTitle());
        return maker.render(t, text, sample.tables(), "Sample - " + t.getName());
    }

    @Override
    @Transactional(readOnly = true)
    public RenderedLetter preview(LetterPreviewRequest request) {
        LetterType type = request.letterType();
        LetterValues sample = maker.provider(type).sample();
        String body = LetterHtml.clean(request.bodyHtml());
        List<String> unknown = maker.unknownFields(type, LetterHtml.fieldsIn(body));
        if (!unknown.isEmpty()) {
            throw new LetterErrors.Invalid("bodyHtml", "Unknown field: " + String.join(", ", unknown));
        }
        UUID letterhead = null;
        if (request.templateId() != null) {
            letterhead = find(request.templateId()).getLetterheadDocumentId();
        }
        byte[] pdf = maker.renderEditor(
                body,
                letterhead,
                margin(request.marginTopMm(), 40, "marginTopMm"),
                margin(request.marginBottomMm(), 25, "marginBottomMm"),
                sampleText(sample, request.signatoryName(), request.signatoryTitle()),
                sample.tables());
        return new RenderedLetter(LetterMaker.fileName("Preview", "pdf"), RenderedLetter.PDF, pdf);
    }

    @Override
    @Transactional(readOnly = true)
    public RenderedLetter wordFile(UUID id) {
        LetterTemplate t = find(id);
        if (t.getFormat() != LetterFormat.WORD) {
            throw new LetterErrors.NotFound("This template has no Word file");
        }
        String name = maker.fileNameOf(t.getWordDocumentId()).orElse(LetterMaker.fileName(t.getName(), "docx"));
        return new RenderedLetter(name, RenderedLetter.DOCX, maker.bytes(t.getWordDocumentId()));
    }

    // ── helpers

    private Map<String, String> sampleText(LetterValues sample, String signatoryName, String signatoryTitle) {
        Map<String, String> text = new LinkedHashMap<>(maker.sampleCommon(signatoryName, signatoryTitle));
        text.putAll(sample.text());
        return text;
    }

    private LetterTemplateResponse saveNew(LetterTemplate t, LetterTemplateRequest request) {
        LetterTemplate saved = templates.save(t);
        if (Boolean.TRUE.equals(request.isDefault())
                || templates
                        .findByTenantIdAndLetterTypeAndIsDefaultTrue(t.getTenantId(), t.getLetterType())
                        .isEmpty()) {
            // The first template of a type is its default, so Issue letter has one to offer.
            makeDefault(saved);
            saved = templates.save(saved);
        }
        return response(saved);
    }

    private void makeDefault(LetterTemplate t) {
        requireLive(t);
        templates.clearDefault(t.getTenantId(), t.getLetterType(), t.getId());
        t.setDefault(true);
    }

    private void apply(LetterTemplate t, LetterTemplateRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (request.name() != null || t.getName() == null) {
            String name = request.name() == null ? "" : request.name().strip();
            if (name.isEmpty()) {
                errors.put("name", "Give the template a name");
            } else if (name.length() > NAME_MAX) {
                errors.put("name", "A name is at most " + NAME_MAX + " characters");
            } else if (templates.existsByTenantIdAndRetiredFalseAndNameIgnoreCaseAndIdNot(
                    t.getTenantId(), name, t.getId())) {
                errors.put("name", "Another template is called " + name);
            } else {
                t.setName(name);
            }
        }
        if (request.marginTopMm() != null) {
            t.setMarginTopMm(checkMargin(request.marginTopMm(), "marginTopMm", errors));
        }
        if (request.marginBottomMm() != null) {
            t.setMarginBottomMm(checkMargin(request.marginBottomMm(), "marginBottomMm", errors));
        }
        if (request.signatoryName() != null) {
            t.setSignatoryName(trimTo(request.signatoryName(), "signatoryName", errors));
        }
        if (request.signatoryTitle() != null) {
            t.setSignatoryTitle(trimTo(request.signatoryTitle(), "signatoryTitle", errors));
        }
        if (!errors.isEmpty()) {
            throw new LetterErrors.Invalid(errors);
        }
    }

    private static int checkMargin(int value, String field, Map<String, String> errors) {
        if (value < 0 || value > 120) {
            errors.put(field, "A margin is between 0 and 120 mm");
        }
        return value;
    }

    private static int margin(Integer value, int fallback, String field) {
        if (value == null) {
            return fallback;
        }
        if (value < 0 || value > 120) {
            throw new LetterErrors.Invalid(field, "A margin is between 0 and 120 mm");
        }
        return value;
    }

    private static String trimTo(String value, String field, Map<String, String> errors) {
        String v = value.strip();
        if (v.length() > NAME_MAX) {
            errors.put(field, "At most " + NAME_MAX + " characters");
        }
        return v.isEmpty() ? null : v;
    }

    private LetterType requireType(LetterTemplateRequest request) {
        maker.provider(request.letterType());
        return request.letterType();
    }

    private static void requireLive(LetterTemplate t) {
        if (t.isRetired()) {
            throw new LetterErrors.Conflict("This template is retired; restore it first");
        }
    }

    private UUID storeTemplateFile(String fileName, byte[] content) {
        return documents.store(DocumentKind.LETTER_TEMPLATE, null, fileName, new ByteArrayInputStream(content));
    }

    private static String wordName(String fileName) {
        String name = fileName == null ? "" : fileName.strip();
        if (name.toLowerCase(Locale.ROOT).endsWith(".docm")) {
            throw new LetterErrors.Invalid("file", "A Word file with macros is not accepted; save it as .docx");
        }
        if (!name.toLowerCase(Locale.ROOT).endsWith(".docx")) {
            throw new LetterErrors.Invalid("file", "Upload a Word .docx file");
        }
        return name;
    }

    private String uniqueCopyName(LetterTemplate source) {
        String base = "Copy of " + source.getName();
        if (base.length() > NAME_MAX - 4) {
            base = base.substring(0, NAME_MAX - 4).strip();
        }
        String name = base;
        for (int n = 2;
                templates.existsByTenantIdAndRetiredFalseAndNameIgnoreCaseAndIdNot(
                                source.getTenantId(), name, UUID.randomUUID())
                        && n < 100;
                n++) {
            name = base + " " + n;
        }
        return name;
    }

    private LetterTemplate find(UUID id) {
        return templates
                .findByIdAndTenantId(id, TenantContext.require())
                .orElseThrow(() -> new LetterErrors.NotFound("No letter template " + id));
    }

    private LetterTemplateResponse response(LetterTemplate t) {
        boolean used = issues.existsByTenantIdAndTemplateId(t.getTenantId(), t.getId());
        Instant last = null;
        if (used) {
            for (LetterIssueRepository.LastUse use : issues.lastUse(t.getTenantId())) {
                if (use.getTemplateId().equals(t.getId())) {
                    last = use.getLastIssuedAt();
                }
            }
        }
        return response(t, last, used);
    }

    private LetterTemplateResponse response(LetterTemplate t, Instant lastIssuedAt, boolean used) {
        Set<String> fieldsUsed = new LinkedHashSet<>();
        if (t.getFormat() == LetterFormat.EDITOR) {
            fieldsUsed.addAll(LetterHtml.fieldsIn(t.getBodyHtml()));
        } else {
            try {
                fieldsUsed.addAll(DocxFiller.fieldsIn(maker.bytes(t.getWordDocumentId())));
            } catch (RuntimeException e) {
                // The list still shows; issuing will report what is wrong with the file.
            }
        }
        List<String> unknown = new ArrayList<>();
        try {
            unknown = maker.unknownFields(t.getLetterType(), fieldsUsed);
        } catch (LetterErrors.Invalid e) {
            // No module supplies this type in this runtime: every field is unknown.
            unknown.addAll(fieldsUsed);
        }
        return new LetterTemplateResponse(
                t.getId(),
                t.getLetterType(),
                t.getLetterType().label(),
                t.getName(),
                t.getFormat(),
                t.getBodyHtml(),
                maker.fileNameOf(t.getWordDocumentId()).orElse(null),
                maker.fileNameOf(t.getLetterheadDocumentId()).orElse(null),
                maker.contentTypeOf(t.getLetterheadDocumentId()).orElse(null),
                t.getMarginTopMm(),
                t.getMarginBottomMm(),
                t.getSignatoryName(),
                t.getSignatoryTitle(),
                t.isDefault(),
                t.isRetired(),
                used,
                lastIssuedAt,
                List.copyOf(fieldsUsed),
                List.copyOf(unknown),
                t.getUpdatedAt(),
                t.getUpdatedBy());
    }
}
