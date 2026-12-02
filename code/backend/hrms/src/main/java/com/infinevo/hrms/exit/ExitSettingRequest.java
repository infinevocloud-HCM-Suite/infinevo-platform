package com.infinevo.hrms.exit;

/** The letters' signatory (W-103.2). A blank name prints no name line; a blank title is HR. */
public record ExitSettingRequest(String signatoryName, String signatoryTitle) {}
