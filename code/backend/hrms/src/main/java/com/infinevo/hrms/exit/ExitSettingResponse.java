package com.infinevo.hrms.exit;

/** The letters' signatory (W-103.2). */
public record ExitSettingResponse(String signatoryName, String signatoryTitle) {

    static ExitSettingResponse from(ExitSetting setting) {
        return new ExitSettingResponse(setting.getSignatoryName(), setting.getSignatoryTitle());
    }
}
