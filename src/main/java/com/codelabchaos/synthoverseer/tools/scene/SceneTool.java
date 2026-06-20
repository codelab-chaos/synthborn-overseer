package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.tools.Tool;

/**
 * Marker for the Overseer Lua/script skill tool group. These tools are cheaper against the
 * per-turn budget because they encourage reusable scripts instead of many one-off calls.
 */
interface SceneTool extends Tool {
    @Override
    default double budgetCost() {
        return 0.5D;
    }
}
