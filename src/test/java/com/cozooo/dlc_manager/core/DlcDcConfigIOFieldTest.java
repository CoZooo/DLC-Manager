package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcDcConfigIOFieldTest {
    @Test
    void getIgnoreCasePrefersExactKeyBeforeCaseInsensitiveMatch() {
        DcObject object = new DcObject();
        object.put("Name", "upper");
        object.put("name", "exact");

        assertEquals("exact", DlcDcConfigIO.getStringIgnoreCase(object, "name"));
    }

    @Test
    void readsTypedValuesIgnoringCase() {
        DcObject object = new DcObject();
        DcObject child = new DcObject();
        DcArray array = new DcArray();
        array.add("value");
        object.put("Child", child);
        object.put("Items", array);
        object.put("Enabled", true);
        object.put("Title", "Hello");

        assertSame(child, DlcDcConfigIO.getObjectIgnoreCase(object, "child"));
        assertSame(array, DlcDcConfigIO.getArrayIgnoreCase(object, "items"));
        assertEquals("Hello", DlcDcConfigIO.getStringIgnoreCase(object, "title"));
        assertEquals(true, DlcDcConfigIO.getBooleanIgnoreCase(object, "enabled"));
        assertTrue(DlcDcConfigIO.getBooleanIgnoreCase(object, "missing", true));
        assertFalse(DlcDcConfigIO.getBooleanIgnoreCase(object, "missing", false));
    }

    @Test
    void returnsNullForMissingOrWrongTypedValues() {
        DcObject object = new DcObject();
        object.put("flag", "true");

        assertNull(DlcDcConfigIO.getIgnoreCase(null, "flag"));
        assertNull(DlcDcConfigIO.getIgnoreCase(object, null));
        assertNull(DlcDcConfigIO.getBooleanIgnoreCase(object, "flag"));
        assertNull(DlcDcConfigIO.getObjectIgnoreCase(object, "flag"));
        assertFalse(DlcDcConfigIO.hasIgnoreCase(object, "missing"));
    }

    @Test
    void removeIgnoreCaseRemovesMatchingKey() {
        DcObject object = new DcObject();
        object.put("Priority", "curseforge");

        DlcDcConfigIO.removeIgnoreCase(object, "priority");

        assertFalse(object.has("Priority"));
    }

    @Test
    void normalizesLanguageKeysWithRootLocale() {
        assertEquals("zh_cn", DlcDcConfigIO.normalizeLangKey("ZH_CN"));
        assertNull(DlcDcConfigIO.normalizeLangKey(null));
    }
}
