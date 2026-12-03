package com.infinevo.core.letter;

import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** A rendered letter as a download (W-124.4). Never cached: it carries salary figures. */
final class LetterFiles {

    private LetterFiles() {}

    static ResponseEntity<byte[]> body(RenderedLetter letter) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(letter.contentType()))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(letter.fileName(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(letter.bytes());
    }
}
