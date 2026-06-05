package com.codelabchaos.synthoverseer.tools.place;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class PlaceBlocksToolTest {

    @Test
    void schemaAdvertisesAbsoluteAnchor() {
        PlaceBlocksTool tool = new PlaceBlocksTool(new PlacementJournal());

        String schema = tool.parameterSchemaJson();
        String description = tool.description();

        assertTrue(schema.contains("\"x\":{\"type\":\"integer\""), schema);
        assertTrue(schema.contains("\"y\":{\"type\":\"integer\""), schema);
        assertTrue(schema.contains("\"z\":{\"type\":\"integer\""), schema);
        assertTrue(description.contains("Use x/y/z together for an exact absolute world anchor"), description);
        assertTrue(description.contains("When x/y/z are supplied, dx/dy/dz are ignored"), description);
    }
}
