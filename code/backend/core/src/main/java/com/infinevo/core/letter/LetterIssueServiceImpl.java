package com.infinevo.core.letter;

import com.infinevo.core.document.DocumentKind;
import com.infinevo.core.document.DocumentLinkService;
import com.infinevo.core.document.DocumentService;
import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.core.tenant.TenantProfileService;
import com.infinevo.shared.tenant.TenantContext;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** W-124.4. See {@link LetterIssueService}. */
@Service
@Transactional
public class LetterIssueServiceImpl implements LetterIssueService {

    private static final DateTimeFormatter EXPIRES = DateTimeFormatter.ofPattern("d MMMM yyyy, h:mm a", Locale.ENGLISH);

    private final LetterTemplateRepository templates;
    private final LetterIssueRepository issues;
    private final DocumentService documents;
    private final DocumentLinkService links;
    private final NotificationService notifications;
    private final EmployeeService employees;
    private final TenantProfileService tenantProfile;
    private final LetterMaker maker;

    public LetterIssueServiceImpl(
            LetterTemplateRepository templates,
            LetterIssueRepository issues,
            DocumentService documents,
            DocumentLinkService links,
            NotificationService notifications,
            EmployeeService employees,
            TenantProfileService tenantProfile,
            LetterMaker maker) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.issues = Objects.requireNonNull(issues, "issues must not be null");
        this.documents = Objects.requireNonNull(documents, "documents must not be null");
        this.links = Objects.requireNonNull(links, "links must not be null");
        this.notifications = Objects.requireNonNull(notifications, "notifications must not be null");
        this.employees = Objects.requireNonNull(employees, "employees must not be null");
        this.tenantProfile = Objects.requireNonNull(tenantProfile, "tenantProfile must not be null");
        this.maker = Objects.requireNonNull(maker, "maker must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public RenderedLetter preview(LetterIssueRequest request) {
        return prepare(request).letter();
    }

    @Override
    @Transactional(readOnly = true)
    public LetterIssuePlan plan(LetterIssueRequest request) {
        if (request.subjectId() == null) {
            throw new LetterErrors.Invalid("subjectId", "subjectId is required");
        }
        LetterTemplate template = template(request);
        LetterValues values = maker.provider(template.getLetterType()).values(request.subjectId());
        EmployeeResponse employee = employees.get(values.employeeId());
        String number = nonNull(employee.employeeNumber());
        String name = LetterMaker.fullName(employee);
        return new LetterIssuePlan(
                template.getId(),
                template.getName(),
                template.getLetterType(),
                values.employeeId(),
                number.isEmpty() ? name : name + " (" + number + ")",
                values.fileTitle(),
                override(request.signatoryName(), template.getSignatoryName()),
                override(request.signatoryTitle(), template.getSignatoryTitle()));
    }

    @Override
    @Transactional(readOnly = true)
    public LetterIssueResponse get(UUID issueId) {
        LetterIssue issue = find(issueId);
        String templateName = templates
                .findByIdAndTenantId(issue.getTemplateId(), TenantContext.require())
                .map(LetterTemplate::getName)
                .orElse("");
        return response(
                issue, templateName, maker.fileNameOf(issue.getDocumentId()).orElse(""));
    }

    @Override
    public LetterIssueResponse issue(LetterIssueRequest request) {
        Prepared p = prepare(request);
        UUID documentId = documents.store(
                DocumentKind.HR_LETTER,
                p.values().employeeId(),
                p.letter().fileName(),
                new ByteArrayInputStream(p.letter().bytes()));
        LetterIssue issue = new LetterIssue(
                TenantContext.require(),
                p.template(),
                request.subjectId(),
                p.values().employeeId(),
                documentId,
                p.signatoryName(),
                p.signatoryTitle(),
                LetterActor.current(),
                Instant.now());
        return response(issues.save(issue), p.template().getName(), p.letter().fileName());
    }

    @Override
    @Transactional(readOnly = true)
    public List<LetterIssueResponse> list(LetterType type, UUID subjectId) {
        UUID tenantId = TenantContext.require();
        if (type == null || subjectId == null) {
            throw new LetterErrors.Invalid("subjectId", "letterType and subjectId are required");
        }
        Map<UUID, String> names = new HashMap<>();
        return issues.findByTenantIdAndLetterTypeAndSubjectIdOrderByIssuedAtDesc(tenantId, type, subjectId).stream()
                .map(i -> response(
                        i,
                        names.computeIfAbsent(i.getTemplateId(), id -> templates
                                .findByIdAndTenantId(id, tenantId)
                                .map(LetterTemplate::getName)
                                .orElse("")),
                        maker.fileNameOf(i.getDocumentId()).orElse("")))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public DocumentLinkService.SignedLink download(UUID issueId) {
        return links.signedLink(find(issueId).getDocumentId());
    }

    @Override
    public LetterIssueResponse send(UUID issueId) {
        LetterIssue issue = find(issueId);
        EmployeeResponse employee = employees.get(issue.getEmployeeId());
        if (employee.workEmail() == null || employee.workEmail().isBlank()) {
            throw new LetterErrors.Conflict("The employee has no work email; download the letter and send it yourself");
        }
        DocumentLinkService.SignedLink link = links.signedLink(issue.getDocumentId(), DocumentLinkService.MAX_TTL);
        Map<String, Object> data = new HashMap<>();
        data.put("employee_name", LetterMaker.fullName(employee));
        data.put("tenant_name", nonNull(tenantProfile.current().name()));
        data.put("letter_name", issue.getLetterType().label().toLowerCase(Locale.ENGLISH));
        data.put("link", link.url());
        data.put("expires_at", EXPIRES.withZone(maker.zone()).format(link.expiresAt()));
        data.put(NotificationService.SUBJECT_REF, "letter_issue:" + issue.getId());
        notifications.compose(NotificationEvent.LETTER_ISSUED, issue.getEmployeeId(), data);
        issue.markEmailed(LetterActor.current(), Instant.now());
        LetterIssue saved = issues.save(issue);
        String templateName = templates
                .findByIdAndTenantId(issue.getTemplateId(), TenantContext.require())
                .map(LetterTemplate::getName)
                .orElse("");
        return response(
                saved, templateName, maker.fileNameOf(issue.getDocumentId()).orElse(""));
    }

    // ── helpers

    private record Prepared(
            LetterTemplate template,
            LetterValues values,
            String signatoryName,
            String signatoryTitle,
            RenderedLetter letter) {}

    private Prepared prepare(LetterIssueRequest request) {
        if (request.subjectId() == null) {
            throw new LetterErrors.Invalid("subjectId", "subjectId is required");
        }
        LetterTemplate template = template(request);
        LetterValues values = maker.provider(template.getLetterType()).values(request.subjectId());
        String signatoryName = override(request.signatoryName(), template.getSignatoryName());
        String signatoryTitle = override(request.signatoryTitle(), template.getSignatoryTitle());
        Map<String, String> text = new HashMap<>(maker.common(values.employeeId(), signatoryName, signatoryTitle));
        text.putAll(values.text());
        EmployeeResponse employee = employees.get(values.employeeId());
        String title =
                values.fileTitle() + " - " + nonNull(employee.employeeNumber()) + " " + LetterMaker.fullName(employee);
        RenderedLetter letter = maker.render(template, text, values.tables(), title);
        return new Prepared(template, values, signatoryName, signatoryTitle, letter);
    }

    private LetterTemplate template(LetterIssueRequest request) {
        UUID tenantId = TenantContext.require();
        LetterTemplate template;
        if (request.templateId() != null) {
            template = templates
                    .findByIdAndTenantId(request.templateId(), tenantId)
                    .orElseThrow(() -> new LetterErrors.NotFound("No letter template " + request.templateId()));
            if (request.letterType() != null && template.getLetterType() != request.letterType()) {
                throw new LetterErrors.Invalid("templateId", "That template is not for " + request.letterType());
            }
        } else {
            if (request.letterType() == null) {
                throw new LetterErrors.Invalid("letterType", "letterType or templateId is required");
            }
            template = templates
                    .findByTenantIdAndLetterTypeAndIsDefaultTrue(tenantId, request.letterType())
                    .orElseThrow(() -> new LetterErrors.Conflict("There is no "
                            + request.letterType().label() + " template yet; add one in Settings → Letter templates"));
        }
        if (template.isRetired()) {
            throw new LetterErrors.Conflict("The template " + template.getName() + " is retired");
        }
        return template;
    }

    private static String override(String requested, String fromTemplate) {
        if (requested == null) {
            return fromTemplate;
        }
        String v = requested.strip();
        if (v.length() > 120) {
            throw new LetterErrors.Invalid("signatoryName", "At most 120 characters");
        }
        return v.isEmpty() ? null : v;
    }

    private LetterIssue find(UUID id) {
        return issues.findByIdAndTenantId(id, TenantContext.require())
                .orElseThrow(() -> new LetterErrors.NotFound("No letter " + id));
    }

    private static String nonNull(String value) {
        return value == null ? "" : value.strip();
    }

    private static LetterIssueResponse response(LetterIssue i, String templateName, String fileName) {
        return new LetterIssueResponse(
                i.getId(),
                i.getTemplateId(),
                templateName,
                i.getLetterType(),
                i.getSubjectId(),
                i.getEmployeeId(),
                i.getDocumentId(),
                fileName,
                i.getSignatoryName(),
                i.getSignatoryTitle(),
                i.getIssuedAt(),
                i.getIssuedBy(),
                i.getEmailedAt(),
                i.getEmailedBy());
    }
}
