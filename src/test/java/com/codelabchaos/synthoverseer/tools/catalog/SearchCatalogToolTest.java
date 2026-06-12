package com.codelabchaos.synthoverseer.tools.catalog;

import com.codelabchaos.synthoverseer.lang.LabelResource;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchCatalogToolTest {

    @Test
    void findsPlayerFacingName() throws Exception {
        SearchCatalogTool tool = new SearchCatalogTool(new LabelResource());

        String result = tool.execute(null, Map.of("query", "plant fiber"));

        assertTrue(result.contains("\"id\":\"Ingredient_Fibre\""), result);
        assertTrue(result.contains("\"label\":\"Plant Fiber\""), result);
    }

    @Test
    void findsBenchByNaturalName() throws Exception {
        SearchCatalogTool tool = new SearchCatalogTool(new LabelResource());

        String result = tool.execute(null, Map.of("query", "anvil", "kind", "bench"));

        assertTrue(result.contains("\"id\":\"Bench_Weapon\""), result);
        assertTrue(result.contains("Blacksmith's Anvil"), result);
    }

    @Test
    void kindFilterNarrowsTools() throws Exception {
        SearchCatalogTool tool = new SearchCatalogTool(new LabelResource());

        String result = tool.execute(null, Map.of("query", "copper hatchet", "kind", "tool"));

        assertTrue(result.contains("\"id\":\"Tool_Hatchet_Copper\""), result);
        assertTrue(result.contains("\"kind\":\"tool\""), result);
    }
}
