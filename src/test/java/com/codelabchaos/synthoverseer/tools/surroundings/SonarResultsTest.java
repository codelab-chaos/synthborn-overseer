package com.codelabchaos.synthoverseer.tools.surroundings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class SonarResultsTest {

    @Test
    void emitsAbsoluteCoordinatesWithOffsets() {
        SonarResults results = new SonarResults(100, 64, 200, 8);
        results.recordOpen(0, 0, 0);
        results.recordOpen(2, 1, -3);
        results.recordBoundary(3, -1, 4, "Ore_Copper");
        results.recordEntity(-2, 0, 5, "Entity");

        String json = results.toJson();

        assertTrue(json.contains("\"center\":[100,64,200]"), json);
        assertTrue(json.contains("\"open_bbox\":{\"min\":[100,64,197],\"max\":[102,65,200]}"), json);
        assertTrue(json.contains("\"open_bbox_offset\":{\"min\":[0,0,-3],\"max\":[2,1,0]}"), json);
        assertTrue(json.contains("\"boundary\":[{\"at\":[103,63,204],\"offset\":[3,-1,4],\"id\":\"Ore_Copper\"}]"), json);
        assertTrue(json.contains("\"nearby_entities\":[{\"at\":[98,64,205],\"offset\":[-2,0,5],\"kind\":\"Entity\"}]"), json);
    }
}
