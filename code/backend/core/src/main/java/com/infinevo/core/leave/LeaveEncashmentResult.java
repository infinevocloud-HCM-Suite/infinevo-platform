package com.infinevo.core.leave;

import java.math.BigDecimal;

/**
 * What recording a leave encashment did (W-90).
 *
 * @param requestedDays the days asked for, at scale 2
 * @param consumedDays the days now off the balance under this reference: at most the days asked for, never
 *     more than the balance held; zero when there was no allocation or nothing left
 * @param alreadyRecorded true when this reference was recorded earlier and this call wrote nothing
 */
public record LeaveEncashmentResult(BigDecimal requestedDays, BigDecimal consumedDays, boolean alreadyRecorded) {}
