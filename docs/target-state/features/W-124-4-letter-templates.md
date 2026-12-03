# Feature: Letter templates and the salary revision letter

| Field | Value |
|---|---|
| **Feature ID** | W-124.4 |
| **Owner** | Claude |
| **Apps touched** | core backend (templates, filling, issue, email), payroll backend (revision letter fields), frontend (Settings, Salary tab), migration |
| **Status** | Built on `dev-claude-w124-4-letters` (stacked on `.2`); AI helper moved to `.5` |
| **Approved by** | Founder, in chat 2026-12-03 ("make a place for HR to create template or upload it", answers below) |
| **Approved on** | 2026-12-03 |

## Founder decisions (2026-12-03)

| Question | Decision |
|---|---|
| Revision letter only, or all HR letters | **One place for all HR letters.** The salary revision letter is the first letter type; offer, appointment, confirmation and the exit letters plug in later without a new screen |
| How HR makes a template | **Both**: write it in the in-app editor (with an optional letterhead background), or upload a Word `.docx` with fields |
| Delivery | HR downloads it; a copy is stored in the employee's Documents; **HR can email it** to the employee |
| Signatory | Name and title set **in each template**; HR can change them on one letter before issuing |

## 1. Problem

There is no place to keep letter templates. The exit letters are fixed text built in code (`code/backend/hrms/src/main/java/com/infinevo/hrms/exit/ExitLetterBuilder.java:19`) and printed by the browser (`code/frontend/src/hrms/exit/ExitLetter.jsx:136`). HR cannot use its own wording or letterhead, and a salary revision produces no letter.

## 2. Scope

**In scope**

| # | What |
|---|---|
| 1 | **Settings → Letter templates**: list, create, edit, copy, retire. Each template has a name, a letter type (first: `SALARY_REVISION`), a format (`EDITOR` or `WORD`), signatory name and title, and a default flag (one default per type) |
| 2 | **Editor template**: rich text with fields picked from a list (`{{employee_name}}`, `{{new_ctc}}` …), optional letterhead (PDF first page or PNG/JPG) printed behind every page, top and bottom margins so text clears the letterhead |
| 3 | **Word template**: HR uploads a `.docx` written in Word with `{{field}}` placeholders; the system checks it on upload and lists any unknown field |
| 4 | **Fields of the revision letter**: employee name, number, designation, department, date of joining; old CTC, new CTC, change in ₹ and %; effective date; issue date; company name (the address goes on the letterhead: the tenant record has none); signatory name and title; a **salary table** block (component, monthly, yearly; outside-CTC lines listed below the CTC total); a **variable pay table** (component, month, amount) and a **variable pay note** ("Bonus: up to ₹X, based on performance.") |
| 5 | **Issue a letter** from the Salary tab (a saved version, HR view): pick the template (default preselected), preview, edit signatory for this letter, then Issue. The file is stored in the employee's Documents |
| 6 | **Output**: an editor template gives a **PDF**; a Word template gives a filled **`.docx`** |
| 7 | **Email**: after issuing, HR clicks Send; the employee gets an email with a link to download the letter (expiring link from the document store, `W-21`), not an attachment |
| 8 | **AI helper**: moved to `W-124.5` with the rest of W-124's AI part (founder's order: .2, .4, .5) |

**Out of scope**: offer / appointment / confirmation letter types (their fields come with their own tickets); moving the exit letters onto templates; e-signature; bulk issue for many employees; PDF from a Word template (needs an office converter).

## 3. Flow

```
Settings → Letter templates → New → [Editor | Upload Word] → fields picked / file checked → Save (default for type)
Employee → Salary tab → version → Issue letter → template → Preview → Issue → stored in Documents → Send email (optional)
```

## 4. Backend changes

| Module | File | Change |
|---|---|---|
| core | `letter/LetterTemplate*.java` (entity, repository, service, controller) | CRUD, one default per type per tenant, retire instead of delete once used |
| core | `letter/LetterFieldProvider.java` | Interface a module implements per letter type: the field list (name, label, sample value) and the values for one subject (here a salary version) |
| core | `letter/DocxFiller.java` | Fills `{{field}}` in a `.docx` with Apache POI (already in `core/pom.xml`); joins placeholders Word split across runs; replaces a paragraph holding only `{{salary_table}}` or `{{bonus_table}}` with a table |
| core | `letter/PdfLetterRenderer.java` | Editor HTML + values → PDF, letterhead behind each page. New dependency: `openhtmltopdf` 1.2.2 (founder OK 2026-12-03) and `jsoup` for cleaning; Noto Sans bundled (OFL) for the ₹ sign, subset to Latin, punctuation and ₹ (62 KB a face) so the backend image stays under its 290 MB limit; a script outside Latin needs the full font back |
| core | `letter/LetterIssueService.java` | Fill, store in `core.document` linked to the employee, record the issue, send the email |
| core | `document/DocumentType.java` | Add `DOCX` (zip signature, like `XLSX`) |
| core | `notification` | New event `letter.issued` with a link value; default email template |
| payroll | `letter/SalaryRevisionLetterFields.java` | `LetterFieldProvider` for `SALARY_REVISION`: reads the version and the one before it |

Values are escaped before they go into the editor HTML; the editor stores sanitised HTML only (no script, no external URLs). Field names are lowercase snake, as in `TemplateRenderer` (`code/backend/core/src/main/java/com/infinevo/core/notification/TemplateRenderer.java:24`). A missing value stops the issue with a named error, as notifications do.

Permissions: `core.letter_template.manage` (Settings screen), `core.letter.issue` (issue and send). Granted to HR, the payroll officer and the two admin roles (V302). Codes are three parts, as `reference.action` requires.

## 5. Frontend changes

| Area | Change |
|---|---|
| Settings → Letter templates | List with type, format, default, last used; editor page (rich text, field picker, letterhead upload, margins, signatory, live preview with sample values); Word upload with the field check result |
| Salary tab (HR) | **Issue letter** on a saved version; preview drawer; list of letters issued for that version with Download and Send |
| Employee Documents tab | Issued letters show as documents (existing tab) |

## 6. Database changes

| Migration | Tables | Tenant-aware? | Reversible? |
|---|---|---|---|
| V302 | `core.letter_template` (type, name, format, body HTML or document id, letterhead document id, margins, signatory, default, retired) | yes, `tenant_id` + RLS | drop table |
| same | `core.letter_issue` (template, type, subject id, employee, document id, issued by/at, emailed at) | yes, `tenant_id` + RLS | drop table |
| same | permission codes `core.letter_template.manage`, `core.letter.issue` | catalogue | delete rows |

## 7. Tests

| Type | Covers |
|---|---|
| Unit | `DocxFiller`: split runs, unknown field reported, table blocks; HTML sanitising; one default per type |
| Unit | `SalaryRevisionLetterFields`: old/new CTC, change %, outside-CTC lines, bonus months |
| Integration | Create both formats, issue for a version, file in Documents, email event with link, tenant isolation |
| Frontend | Editor field insert and preview; upload check message; Issue letter drawer |

## 8. Verification

Issue a revision letter for a test employee from both an editor and a Word template; open the PDF and the `.docx`; confirm the copy in Documents and the email link.

## 9. Risks

| Risk | Mitigation |
|---|---|
| New PDF library | `openhtmltopdf` (LGPL, pure Java); used only for editor letters. Alternative if refused: editor letters print from the browser like the exit letters, and the stored copy is a `.docx` |
| Word splits `{{field}}` across runs | Filler joins runs inside a paragraph before replacing; upload check reports fields it cannot find |
| Salary figures in email | Email carries an expiring link, not the file |
| Uploaded `.docx` is a zip | Size cap; only `word/` parts are read; macros (`.docm`) refused |

## 10. As built (2026-12-03)

| Item | Where |
|---|---|
| Migrations | `V302__letter_templates.sql` (tables, kinds `HR_LETTER` and `LETTER_TEMPLATE`, actions), `V303__letter_issued_notification.sql` (`LETTER_ISSUED`) |
| Core | `code/backend/core/src/main/java/com/infinevo/core/letter/` |
| Payroll fields | `code/backend/payroll/src/main/java/com/infinevo/payroll/salary/SalaryRevisionLetterFields.java` |
| `.docx` | Accepted only for the two letter kinds (`DocumentServiceImpl`), never through `allowed-types` |
| Documents tab | Lists `HR_LETTER` with the employee's documents (`EmployeeDocumentQuery`); the employee sees it under My documents |
| Screens | `frontend/src/core/letters/` (Settings → Letter templates), `frontend/src/payroll/salary/IssueLetterDrawer.jsx` (Letter on a salary version) |
| Editor | No new frontend package: a small editor in `LetterEditor.jsx`; a new template starts from a first draft |

## 11. Rollback

Revert the code and drop the two tables; issued letters stay in `core.document` as plain files.
