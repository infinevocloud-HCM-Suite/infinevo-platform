package com.infinevo.core.ai.home;

import com.infinevo.core.ai.AiToolContext;
import java.util.List;

/**
 * SPI for modules to contribute role-specific home tiles with optional live counts to {@code GET /api/v1/ai/home}
 * (W-114.37). Each provider checks the caller's permissions itself.
 */
public interface AiHomeTileProvider {

    List<AiHomeTile> tilesFor(AiToolContext context);
}
