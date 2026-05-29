package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.context.ContextSegment;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link CreatorPrimerProvider}'s injection contract: the primer loads from the
 * classpath resource and the rendered segment mentions every Creator-tier tool the LLM
 * needs to know about. If a tool ever drops out of the primer because we edited the .md
 * without thinking, this test catches it.
 */
class CreatorPrimerProviderTest {

    private final CreatorPrimerProvider provider = new CreatorPrimerProvider();

    @Test
    void providerNameMatchesConfigKey() {
        assertEquals("creator-primer", provider.name());
    }

    @Test
    void rendersSegmentWithExpectedHeader() {
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment, "primer resource must load from classpath");
        assertEquals("creator-primer", segment.providerName());
        assertTrue(segment.content().startsWith("[creator-primer]"),
                "segment should start with the standard provider label; got: "
                        + segment.content().substring(0, Math.min(40, segment.content().length())));
    }

    @Test
    void primerNamesEveryCreatorTierTool() {
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment);
        String content = segment.content();
        // Single-building flow tools
        assertTrue(content.contains("scan_terrain"));
        assertTrue(content.contains("list_block_roles"));
        assertTrue(content.contains("propose_building"));
        assertTrue(content.contains("revise_spec"));
        assertTrue(content.contains("materialize_building"));
        assertTrue(content.contains("save_prefab"));
        // Village flow tools
        assertTrue(content.contains("search_prefabs"));
        assertTrue(content.contains("prefab_details"));
        assertTrue(content.contains("propose_village"));
        assertTrue(content.contains("materialize_village"));
        // Catalog reuse
        assertTrue(content.contains("list_saved_prefabs"));
        assertTrue(content.contains("place_prefab"));
    }

    @Test
    void primerExplainsLoadBearingConventions() {
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment);
        String content = segment.content();
        // The conventions the LLM has to know to not blow tool rounds on dead ends.
        assertTrue(content.toLowerCase().contains("near"),
                "primer should explain the village 'near' field semantics");
        assertTrue(content.toLowerCase().contains("theme") || content.toLowerCase().contains("cascade"),
                "primer should explain theme cascade");
        assertTrue(content.toLowerCase().contains("ttl") || content.toLowerCase().contains("30 min"),
                "primer should mention spec store TTL");
        assertTrue(content.toLowerCase().contains("origin"),
                "primer should explain origin defaults");
        assertTrue(content.toLowerCase().contains("invent") || content.toLowerCase().contains("block ids"),
                "primer should warn against inventing block ids");
    }
}
