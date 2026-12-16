package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcLanguage;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcSchemaCatalog;
import java.io.IOException;

public final class DlcDcDefinition {
    private static final DcSchemaCatalog CATALOG = load();

    private DlcDcDefinition() { }

    public static DcSchemaCatalog catalog() { return CATALOG; }

    public static DcLanguage register(String profile) { return register(profile, null); }

    public static DcLanguage register(String profile, DcObject values) {
        var selected = CATALOG.profile(profile);
        if (selected == null) throw new IllegalArgumentException("Unknown DLC Manager profile: " + profile);
        return CATALOG.language(selected, values);
    }

    private static DcSchemaCatalog load() {
        try (var input = DlcDcDefinition.class.getResourceAsStream("/META-INF/dlc-manager/dlc-definition.json")) {
            if (input == null) throw new IllegalStateException("Missing DLC Manager DC definition");
            return DcSchemaCatalog.fromJson(input);
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot load DLC Manager DC definition", exception);
        }
    }
}
