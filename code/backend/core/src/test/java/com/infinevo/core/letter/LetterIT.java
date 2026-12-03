package com.infinevo.core.letter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

import com.infinevo.core.document.DocumentKind;
import com.infinevo.core.document.DocumentService;
import com.infinevo.core.document.EmployeeDocumentQuery;
import com.infinevo.core.employee.EmployeeDocumentView;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.core.notification.NotificationService;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;

/**
 * W-124.4 against Postgres and Azurite: templates in both formats, one default per type, issuing into the
 * employee's documents, emailing a link, retire and delete, and tenant isolation.
 */
@SpringBootTest(classes = LetterTestApp.class)
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            LetterTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class LetterIT extends AbstractIntegrationTest {

    private static final String BODY = "<p>Dear {{employee_name}} ({{employee_number}}),</p>"
            + "<p>From {{issue_date}} your CTC is <b>{{new_ctc}}</b>.</p><p>{{salary_table}}</p>"
            + "<p>{{signatory_name}}, {{signatory_title}}, {{company_name}}</p><script>alert(1)</script>";

    @Autowired
    private LetterTemplateService templates;

    @Autowired
    private LetterIssueService letters;

    @Autowired
    private DocumentService documents;

    @Autowired
    private NotificationService notifications;

    @Autowired
    private EmployeeDocumentQuery employeeDocuments;

    @Autowired
    private LetterTestApp.FakeRevisionFields subjects;

    private UUID tenant;
    private UUID employee;
    private UUID version;

    @BeforeEach
    void setUp() throws Exception {
        tenant = LetterTestSchema.insertTenant("Acme Letters " + UUID.randomUUID());
        employee = LetterTestSchema.insertEmployee(tenant, "P021", "asha@acme.test");
        version = UUID.randomUUID();
        subjects.subjects.put(version, employee);
        clearInvocations(notifications);
        TenantContext.set(tenant);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("HR, the payroll officer and the admins hold both letter actions; an employee holds neither")
    void grants() throws Exception {
        for (String role : List.of("hr", "payroll-officer", "tenant-admin")) {
            assertThat(LetterTestSchema.roleHolds(tenant, role, "core.letter_template.manage"))
                    .as(role)
                    .isTrue();
            assertThat(LetterTestSchema.roleHolds(tenant, role, "core.letter.issue"))
                    .as(role)
                    .isTrue();
        }
        assertThat(LetterTestSchema.roleHolds(tenant, "employee", "core.letter.issue"))
                .isFalse();
    }

    @Test
    @DisplayName("Editor template: cleaned, first one is the default, a second default takes over, names unique")
    void editorTemplates() {
        LetterTemplateResponse first = templates.createEditor(request("Revision", BODY, null));

        assertThat(first.isDefault()).isTrue();
        assertThat(first.bodyHtml()).doesNotContain("script");
        assertThat(first.fieldsUsed()).contains("employee_name", "new_ctc", "salary_table");
        assertThat(first.unknownFields()).isEmpty();

        LetterTemplateResponse second =
                templates.createEditor(request("Revision short", "<p>{{new_ctc}} {{bogus}}</p>", true));
        assertThat(second.isDefault()).isTrue();
        assertThat(second.unknownFields()).containsExactly("bogus");
        assertThat(templates.get(first.id()).isDefault()).isFalse();

        assertThatThrownBy(() -> templates.createEditor(request("revision", BODY, null)))
                .isInstanceOf(LetterErrors.Invalid.class)
                .hasMessageContaining("Another template is called");

        LetterTemplateResponse copy = templates.copy(first.id());
        assertThat(copy.name()).isEqualTo("Copy of Revision");
        assertThat(copy.isDefault()).isFalse();

        LetterTemplateResponse retired = templates.retire(second.id());
        assertThat(retired.retired()).isTrue();
        assertThat(retired.isDefault()).isFalse();
        assertThat(templates.list(LetterType.SALARY_REVISION, false))
                .extracting(LetterTemplateResponse::name)
                .containsExactly("Copy of Revision", "Revision");
    }

    @Test
    @DisplayName("Issue from the default editor template: a PDF in the employee's documents; Send emails a link")
    void issueAndSend() throws Exception {
        templates.createEditor(request("Revision", BODY, null));

        // W-124.5: the plan the AI helper's card is built from names the same template, employee and signatory.
        LetterIssuePlan plan =
                letters.plan(new LetterIssueRequest(null, LetterType.SALARY_REVISION, version, "Ravi Rao", null));
        assertThat(plan.templateName()).isEqualTo("Revision");
        assertThat(plan.employeeId()).isEqualTo(employee);
        assertThat(plan.employeeLabel()).isEqualTo("Asha Verma (P021)");
        assertThat(plan.signatoryName()).isEqualTo("Ravi Rao");
        assertThat(plan.signatoryTitle()).isEqualTo("Head of HR");

        LetterIssueResponse issued =
                letters.issue(new LetterIssueRequest(null, LetterType.SALARY_REVISION, version, "Ravi Rao", null));

        assertThat(issued.employeeId()).isEqualTo(employee);
        assertThat(issued.fileName()).isEqualTo("Salary revision 2026-04-01 - P021 Asha Verma.pdf");
        assertThat(issued.signatoryName()).isEqualTo("Ravi Rao");
        assertThat(issued.signatoryTitle()).isEqualTo("Head of HR");
        assertThat(LetterTestSchema.documentKind(issued.documentId())).isEqualTo("HR_LETTER");
        assertThat(documents.get(issued.documentId()).employeeId()).isEqualTo(employee);
        assertThat(employeeDocuments.list(employee))
                .extracting(EmployeeDocumentView::id, EmployeeDocumentView::kind)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(issued.documentId(), DocumentKind.HR_LETTER));

        String text = pdfText(read(issued.documentId()));
        assertThat(text)
                .contains("Dear Asha Verma (P021)", "3 December 2026", "₹ 7,20,000", "Total CTC")
                .contains("Ravi Rao, Head of HR, Acme Letters")
                .doesNotContain("{{");

        assertThat(letters.list(LetterType.SALARY_REVISION, version))
                .extracting(LetterIssueResponse::id)
                .containsExactly(issued.id());

        LetterIssueResponse sent = letters.send(issued.id());
        assertThat(sent.emailedAt()).isNotNull();
        assertThat(letters.get(issued.id()).emailedAt())
                .isCloseTo(
                        sent.emailedAt(),
                        org.assertj.core.api.Assertions.within(1, java.time.temporal.ChronoUnit.SECONDS));
        assertThat(letters.get(issued.id()).fileName()).isEqualTo(issued.fileName());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> data = ArgumentCaptor.forClass(Map.class);
        verify(notifications).compose(eq(NotificationEvent.LETTER_ISSUED), eq(employee), data.capture());
        assertThat(data.getValue())
                .containsEntry("employee_name", "Asha Verma")
                .containsEntry("letter_name", "salary revision letter")
                .containsKey("expires_at");
        assertThat((String) data.getValue().get("link")).isNotBlank();

        LetterTemplateResponse used =
                templates.list(LetterType.SALARY_REVISION, false).get(0);
        assertThat(used.used()).isTrue();
        assertThatThrownBy(() -> templates.delete(used.id()))
                .isInstanceOf(LetterErrors.Conflict.class)
                .hasMessageContaining("retire it instead");
    }

    @Test
    @DisplayName("Word template: fields found on upload, the letter is a filled .docx")
    void wordTemplate() throws Exception {
        LetterTemplateResponse word = templates.createWord(
                new LetterTemplateRequest(
                        LetterType.SALARY_REVISION, "Revision (Word)", null, null, null, "Priya Nair", "HR", null),
                "revision.docx",
                docx("Dear {{employee_first_name}}, your CTC is {{new_ctc}}.", "{{salary_table}}"));

        assertThat(word.format()).isEqualTo(LetterFormat.WORD);
        assertThat(word.wordFileName()).isEqualTo("revision.docx");
        assertThat(word.fieldsUsed()).containsExactly("employee_first_name", "new_ctc", "salary_table");

        LetterIssueResponse issued =
                letters.issue(new LetterIssueRequest(word.id(), LetterType.SALARY_REVISION, version, null, null));
        assertThat(issued.fileName()).endsWith(".docx");
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(read(issued.documentId())))) {
            assertThat(doc.getParagraphs().get(0).getText()).isEqualTo("Dear Asha, your CTC is ₹ 7,20,000.");
            assertThat(doc.getTables()).hasSize(1);
        }

        assertThatThrownBy(() -> templates.createWord(
                        new LetterTemplateRequest(
                                LetterType.SALARY_REVISION, "Macro", null, null, null, null, null, null),
                        "revision.docm",
                        docx("x")))
                .isInstanceOf(LetterErrors.Invalid.class);
    }

    @Test
    @DisplayName(
            "Another tenant sees none of it; an unknown subject, a missing work email and an unknown field refused")
    void refusalsAndIsolation() throws Exception {
        LetterTemplateResponse mine = templates.createEditor(request("Revision", BODY, null));
        UUID other = LetterTestSchema.insertTenant("Globex Letters " + UUID.randomUUID());
        TenantContext.set(other);
        assertThat(templates.list(null, true)).isEmpty();
        assertThatThrownBy(() -> templates.get(mine.id())).isInstanceOf(LetterErrors.NotFound.class);
        TenantContext.set(tenant);

        assertThatThrownBy(() -> letters.issue(
                        new LetterIssueRequest(null, LetterType.SALARY_REVISION, UUID.randomUUID(), null, null)))
                .isInstanceOf(LetterErrors.NotFound.class);

        UUID noEmail = LetterTestSchema.insertEmployee(tenant, "P099", null);
        UUID noEmailVersion = UUID.randomUUID();
        subjects.subjects.put(noEmailVersion, noEmail);
        LetterIssueResponse issued =
                letters.issue(new LetterIssueRequest(null, LetterType.SALARY_REVISION, noEmailVersion, null, null));
        assertThatThrownBy(() -> letters.send(issued.id()))
                .isInstanceOf(LetterErrors.Conflict.class)
                .hasMessageContaining("no work email");

        assertThatThrownBy(() -> templates.preview(new LetterPreviewRequest(
                        LetterType.SALARY_REVISION, "<p>{{nope}}</p>", null, null, null, null, null)))
                .isInstanceOf(LetterErrors.Invalid.class)
                .hasMessageContaining("nope");
        assertThat(templates
                        .preview(new LetterPreviewRequest(
                                LetterType.SALARY_REVISION, BODY, 30, 20, null, null, mine.id()))
                        .contentType())
                .isEqualTo(RenderedLetter.PDF);
    }

    private static LetterTemplateRequest request(String name, String body, Boolean isDefault) {
        return new LetterTemplateRequest(
                LetterType.SALARY_REVISION, name, body, null, null, "Priya Nair", "Head of HR", isDefault);
    }

    private byte[] read(UUID documentId) throws Exception {
        try (InputStream in = documents.open(documentId).content()) {
            return in.readAllBytes();
        }
    }

    private static String pdfText(byte[] pdf) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        }
    }

    private static byte[] docx(String... paragraphs) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            for (String text : paragraphs) {
                XWPFParagraph p = doc.createParagraph();
                p.createRun().setText(text);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }
}
