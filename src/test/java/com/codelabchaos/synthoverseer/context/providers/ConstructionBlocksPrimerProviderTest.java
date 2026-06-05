package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.context.ContextSegment;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConstructionBlocksPrimerProviderTest {

    private final ConstructionBlocksPrimerProvider provider = new ConstructionBlocksPrimerProvider();

    @Test
    void providerNameMatchesConfigKey() {
        assertEquals("construction-blocks-primer", provider.name());
    }

    @Test
    void rendersSegmentWithExpectedHeader() {
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment, "primer resource must load from classpath");
        assertEquals("construction-blocks-primer", segment.providerName());
        assertTrue(segment.content().startsWith("[construction-blocks-primer]"));
    }

    @Test
    void primerNamesBlockBuilderToolsAndSafetyRules() {
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment);
        String content = segment.content();
        assertTrue(content.contains("list_builder_commands"));
        assertTrue(content.contains("run_builder_command"));
        assertTrue(content.contains("place_blocks"));
        assertTrue(content.contains("block set"));
        assertTrue(content.contains("pos1"));
        assertTrue(content.contains("pos2"));
        assertTrue(content.contains("deselect"));
        assertTrue(content.contains("copy"));
        assertTrue(content.contains("paste"));
        assertTrue(content.contains("undo"));
        assertTrue(content.toLowerCase().contains("stale selections"));
    }
}
