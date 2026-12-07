package com.infinevo.core.approval;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Gives the inbox a readable title for the requests of one flow type. {@code core} cannot read a module's tables, so a
 * module that owns the subject implements this; without one, a step's title stays its item ref or the flow type.
 */
public interface ApprovalSummaryProvider {

    /** The flow type this provider titles. */
    ApprovalFlowType flowType();

    /**
     * The title for each subject id, read in one batch for the page. An id the map does not hold keeps the default
     * title.
     */
    Map<UUID, String> summaries(UUID tenantId, Collection<UUID> subjectIds);
}
