package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DisplayLayoutsTest {
    @Test
    void keyCodesComeFromTheSharedDefinition() {
        var codes = DisplayLayouts.keyCodes();
        assertEquals(1, codes.get("left"));
        assertEquals(6, codes.get("ok"));
        assertEquals(9, codes.get("delalt"));
        assertEquals(10, codes.get("star"));
    }

    @Test
    void familyChoosesItsLayoutAndAnUnknownFamilyTheDefault() {
        assertEquals("mfd", DisplayLayouts.layoutOf("mfd-titan"));
        assertEquals("easy700", DisplayLayouts.layoutOf("easy600"));
        assertEquals("easy800", DisplayLayouts.layoutOf("unknown"));
        assertEquals("easy800", DisplayLayouts.layoutOf(null));
    }

    @Test
    void deviceTableKnowsTheFamilyOfACode() {
        assertEquals("mfd-titan", DeviceTable.family(2704));
        assertTrue(DisplayLayouts.keyCodes().containsKey("esc"));
    }
}
