package com.infinevo.core.letter;

import java.util.List;

/** A letter type a template can be made for, and every field it offers - common ones first (W-124.4). */
public record LetterTypeResponse(LetterType type, String label, List<LetterField> fields) {}
