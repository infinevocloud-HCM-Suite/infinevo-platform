package com.infinevo.payroll.challan;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** {@link TdsForm} as the {@code form} column's {@code '138'} / {@code '140'} (V308). */
@Converter
public class TdsFormConverter implements AttributeConverter<TdsForm, String> {

    @Override
    public String convertToDatabaseColumn(TdsForm form) {
        return form == null ? null : form.code();
    }

    @Override
    public TdsForm convertToEntityAttribute(String code) {
        return code == null ? null : TdsForm.parse(code);
    }
}
