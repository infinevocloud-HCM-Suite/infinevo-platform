package com.infinevo.core.letter;

import java.util.List;
import java.util.UUID;

/**
 * Letter templates (W-124.4): Settings → Letter templates. Every method reads the tenant from {@code TenantContext};
 * all logic lives in {@link LetterTemplateServiceImpl}.
 */
public interface LetterTemplateService {

    /** The letter types some module supplies, with every field each offers. */
    List<LetterTypeResponse> types();

    /** The tenant's templates, by type then name; retired ones only when asked. */
    List<LetterTemplateResponse> list(LetterType type, boolean includeRetired);

    LetterTemplateResponse get(UUID id);

    /** A template written in the editor. */
    LetterTemplateResponse createEditor(LetterTemplateRequest request);

    /** A template uploaded as a Word .docx; its fields are checked and any unknown one is named in the response. */
    LetterTemplateResponse createWord(LetterTemplateRequest request, String fileName, byte[] docx);

    /** Name, signatory, margins, default, and the body of an editor template. */
    LetterTemplateResponse update(UUID id, LetterTemplateRequest request);

    /** A new Word file for a Word template. */
    LetterTemplateResponse replaceWord(UUID id, String fileName, byte[] docx);

    /** The letterhead of an editor template: a PNG, JPG or PDF; {@code null} bytes remove it. */
    LetterTemplateResponse setLetterhead(UUID id, String fileName, byte[] content);

    /** A copy, named "Copy of …", never the default. */
    LetterTemplateResponse copy(UUID id);

    /** Retired: kept for the letters made from it, no longer offered. Loses the default. */
    LetterTemplateResponse retire(UUID id);

    /** Back in use after a retire. */
    LetterTemplateResponse restore(UUID id);

    /** Deleted - only a template no letter was made from; a used one is retired instead. */
    void delete(UUID id);

    /** The saved template filled with sample values: a PDF or a .docx. */
    RenderedLetter sample(UUID id);

    /** Unsaved editor content filled with sample values, as a PDF. */
    RenderedLetter preview(LetterPreviewRequest request);

    /** The uploaded Word file itself, for HR to download and change. */
    RenderedLetter wordFile(UUID id);
}
