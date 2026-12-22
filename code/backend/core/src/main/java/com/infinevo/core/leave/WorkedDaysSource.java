package com.infinevo.core.leave;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * Source used to evaluate continuous worked days for EL accrual (W-130).
 */
public enum WorkedDaysSource {
    ATTENDANCE("attendance"),
    TIMESHEET("timesheet"),
    LEAVE_CALENDAR("leaveCalendar");

    private final String jsonValue;

    WorkedDaysSource(String jsonValue) {
        this.jsonValue = jsonValue;
    }

    @JsonValue
    public String getJsonValue() {
        return jsonValue;
    }

    @JsonCreator
    public static WorkedDaysSource fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        for (WorkedDaysSource value : values()) {
            if (value.jsonValue.equalsIgnoreCase(trimmed) || value.name().equalsIgnoreCase(trimmed)) {
                return value;
            }
        }
        throw new IllegalArgumentException(
                "Unknown workedDaysSource: '" + raw + "'. Supported: attendance, timesheet, leaveCalendar");
    }

    @Converter(autoApply = true)
    public static class JpaConverter implements AttributeConverter<WorkedDaysSource, String> {
        @Override
        public String convertToDatabaseColumn(WorkedDaysSource attribute) {
            return attribute != null ? attribute.name() : null;
        }

        @Override
        public WorkedDaysSource convertToEntityAttribute(String dbData) {
            return dbData != null ? WorkedDaysSource.fromString(dbData) : null;
        }
    }
}
