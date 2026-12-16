package com.infinevo.core.ai.home;

import java.util.List;

/** Response for {@code GET /api/v1/ai/home} (W-114.37). */
public record AiHomeResponse(List<AiHomeTile> tiles, int attention) {}
