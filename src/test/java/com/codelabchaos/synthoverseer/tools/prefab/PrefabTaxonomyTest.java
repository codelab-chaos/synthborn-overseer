package com.codelabchaos.synthoverseer.tools.prefab;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrefabTaxonomyTest {

    @Test
    void classifiesPeacefulGrasslandCottage() {
        PrefabCatalog.Entry entry = entry(
                "Monuments/Incidental/Grasslands/Houses/Cottage_001",
                "Monuments",
                "Incidental/Grasslands/Houses",
                "BlockWoodOakLog",
                "BlockStoneBrick");

        PrefabTaxonomy.Tags tags = PrefabTaxonomy.classify(entry);

        assertEquals("peaceful", tags.safety());
        assertTrue(tags.roles().contains("dwelling"));
        assertTrue(tags.themes().contains("grasslands"));
        assertTrue(tags.themes().contains("wood"));
    }

    @Test
    void classifiesDangerousTrapAsHazard() {
        PrefabCatalog.Entry entry = entry(
                "Dungeon/Crypt/Trap/Spike_Trap_001",
                "Dungeon",
                "Crypt/Trap",
                "BlockStoneBrick");

        PrefabTaxonomy.Tags tags = PrefabTaxonomy.classify(entry);

        assertEquals("dangerous", tags.safety());
        assertTrue(tags.roles().contains("hazard"));
        assertTrue(tags.roles().contains("adventure_site"));
        assertTrue(tags.themes().contains("underground"));
    }

    private static PrefabCatalog.Entry entry(String id, String category, String subcategory, String... topBlocks) {
        List<PrefabCatalog.TopBlock> blocks = java.util.Arrays.stream(topBlocks)
                .map(name -> new PrefabCatalog.TopBlock(name, 10))
                .toList();
        return new PrefabCatalog.Entry(
                id,
                category,
                subcategory,
                new int[]{0, 0, 0},
                10,
                new PrefabCatalog.Footprint(new int[]{0, 0, 0}, new int[]{4, 4, 4}, new int[]{5, 5, 5}),
                blocks);
    }
}
