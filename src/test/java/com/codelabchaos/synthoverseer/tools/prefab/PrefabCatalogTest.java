package com.codelabchaos.synthoverseer.tools.prefab;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrefabCatalogTest {

    @Test
    void loadsPackagedToolDataResource() {
        PrefabCatalog catalog = PrefabCatalog.load();

        assertTrue(catalog.all().size() > 7_000);
        assertNotNull(catalog.get("Blocksets/Blocksets_08"));
        assertNotNull(catalog.get("Unique/Default_Void/Void_Spawn_Platform"));
    }
}
