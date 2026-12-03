package com.infinevo.core.letter;

import com.infinevo.core.document.DocumentResponse;
import com.infinevo.core.document.DocumentService;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.org.DepartmentService;
import com.infinevo.core.org.DesignationService;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.core.tenant.TenantProfileService;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * What both letter services share (W-124.4): the field providers by type, the common values, and turning a template
 * and its values into a file.
 */
@Component
class LetterMaker {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final Map<LetterType, LetterFieldProvider> providers;
    private final DocumentService documents;
    private final EmployeeService employees;
    private final DesignationService designations;
    private final DepartmentService departments;
    private final TenantProfileService tenantProfile;
    private final TenantClock clock;

    LetterMaker(
            org.springframework.beans.factory.ObjectProvider<LetterFieldProvider> providers,
            DocumentService documents,
            EmployeeService employees,
            DesignationService designations,
            DepartmentService departments,
            TenantProfileService tenantProfile,
            TenantClock clock) {
        this.providers =
                providers.orderedStream().collect(Collectors.toMap(LetterFieldProvider::type, Function.identity()));
        this.documents = Objects.requireNonNull(documents, "documents must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.designations = Objects.requireNonNull(designations, "designations must not be null");
        this.departments = Objects.requireNonNull(departments, "departments must not be null");
        this.tenantProfile = Objects.requireNonNull(tenantProfile, "tenantProfile must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /** The types some module supplies fields for, in enum order. */
    List<LetterType> types() {
        return Stream.of(LetterType.values()).filter(providers::containsKey).toList();
    }

    LetterFieldProvider provider(LetterType type) {
        if (type == null) {
            throw new LetterErrors.Invalid("letterType", "letterType is required");
        }
        LetterFieldProvider provider = providers.get(type);
        if (provider == null) {
            throw new LetterErrors.Invalid("letterType", "No module supplies " + type + " letters");
        }
        return provider;
    }

    /** Common fields first, then the type's own. */
    List<LetterField> fields(LetterType type) {
        List<LetterField> all = new ArrayList<>(LetterFields.COMMON);
        all.addAll(provider(type).fields());
        return all;
    }

    /** The fields a template uses that its type does not have. */
    List<String> unknownFields(LetterType type, Iterable<String> used) {
        List<String> known = fields(type).stream().map(LetterField::name).toList();
        List<String> unknown = new ArrayList<>();
        for (String name : used) {
            if (!known.contains(name)) {
                unknown.add(name);
            }
        }
        return unknown;
    }

    /** The common values for an employee, signed by the given signatory. A value the record lacks is blank. */
    Map<String, String> common(UUID employeeId, String signatoryName, String signatoryTitle) {
        EmployeeResponse e = employees.get(employeeId);
        Map<String, String> values = new HashMap<>();
        values.put("employee_name", fullName(e));
        values.put("employee_first_name", blankIfNull(e.firstName()));
        values.put("employee_number", blankIfNull(e.employeeNumber()));
        values.put(
                "designation",
                orgName(e.designationId(), id -> designations.get(id).name()));
        values.put(
                "department",
                orgName(e.departmentId(), id -> departments.get(id).name()));
        values.put("date_of_joining", e.dateOfJoining() == null ? "" : DATE.format(e.dateOfJoining()));
        values.put("issue_date", DATE.format(today()));
        values.put("company_name", blankIfNull(tenantProfile.current().name()));
        values.put("signatory_name", blankIfNull(signatoryName));
        values.put("signatory_title", blankIfNull(signatoryTitle));
        return values;
    }

    /** The samples of the common fields, with the template's signatory when it has one. */
    Map<String, String> sampleCommon(String signatoryName, String signatoryTitle) {
        Map<String, String> values = new LinkedHashMap<>();
        for (LetterField field : LetterFields.COMMON) {
            values.put(field.name(), field.sample());
        }
        values.put("issue_date", DATE.format(today()));
        if (signatoryName != null && !signatoryName.isBlank()) {
            values.put("signatory_name", signatoryName);
        }
        if (signatoryTitle != null && !signatoryTitle.isBlank()) {
            values.put("signatory_title", signatoryTitle);
        }
        return values;
    }

    LocalDate today() {
        return clock.today();
    }

    java.time.ZoneId zone() {
        return clock.zone();
    }

    /** An editor letter: the cleaned HTML filled and laid out, with the letterhead behind when there is one. */
    byte[] renderEditor(
            String bodyHtml,
            UUID letterheadDocumentId,
            int marginTopMm,
            int marginBottomMm,
            Map<String, String> text,
            Map<String, LetterTable> tables) {
        String body = LetterHtml.fill(bodyHtml, text, tables);
        PdfLetterRenderer.Letterhead letterhead = null;
        if (letterheadDocumentId != null) {
            DocumentResponse meta = documents.get(letterheadDocumentId);
            letterhead = new PdfLetterRenderer.Letterhead(bytes(letterheadDocumentId), meta.contentType());
        }
        return PdfLetterRenderer.render(body, letterhead, marginTopMm, marginBottomMm);
    }

    /** A Word letter: the uploaded template filled. */
    byte[] renderWord(UUID wordDocumentId, Map<String, String> text, Map<String, LetterTable> tables) {
        return DocxFiller.fill(bytes(wordDocumentId), text, tables);
    }

    RenderedLetter render(LetterTemplate t, Map<String, String> text, Map<String, LetterTable> tables, String title) {
        if (t.getFormat() == LetterFormat.WORD) {
            return new RenderedLetter(
                    fileName(title, "docx"), RenderedLetter.DOCX, renderWord(t.getWordDocumentId(), text, tables));
        }
        return new RenderedLetter(
                fileName(title, "pdf"),
                RenderedLetter.PDF,
                renderEditor(
                        t.getBodyHtml(),
                        t.getLetterheadDocumentId(),
                        t.getMarginTopMm(),
                        t.getMarginBottomMm(),
                        text,
                        tables));
    }

    /** A stored file's bytes. */
    byte[] bytes(UUID documentId) {
        DocumentService.DocumentContent content = documents.open(documentId);
        try (InputStream in = content.content()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read document " + documentId, e);
        }
    }

    Optional<String> fileNameOf(UUID documentId) {
        if (documentId == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(documents.get(documentId).fileName());
        } catch (DocumentService.NotFoundException e) {
            return Optional.empty();
        }
    }

    Optional<String> contentTypeOf(UUID documentId) {
        if (documentId == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(documents.get(documentId).contentType());
        } catch (DocumentService.NotFoundException e) {
            return Optional.empty();
        }
    }

    /** A file name with only letters, digits, spaces and {@code - _ . ( )}. */
    static String fileName(String title, String extension) {
        String safe = (title == null ? "Letter" : title)
                .replaceAll("[^\\p{L}\\p{N} ._()-]", " ")
                .replaceAll("\\s+", " ")
                .strip();
        if (safe.isEmpty()) {
            safe = "Letter";
        }
        if (safe.length() > 150) {
            safe = safe.substring(0, 150).strip();
        }
        return safe + "." + extension;
    }

    static String fullName(EmployeeResponse e) {
        return Stream.of(e.firstName(), e.middleName(), e.lastName())
                .filter(part -> part != null && !part.isBlank())
                .map(String::strip)
                .collect(Collectors.joining(" "));
    }

    private static String orgName(UUID id, Function<UUID, String> name) {
        if (id == null) {
            return "";
        }
        try {
            return blankIfNull(name.apply(id));
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String blankIfNull(String value) {
        return value == null ? "" : value.strip();
    }
}
