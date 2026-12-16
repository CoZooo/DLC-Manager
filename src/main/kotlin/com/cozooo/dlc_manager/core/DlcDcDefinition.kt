package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcLanguage
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcSchemaCatalog
import java.io.IOException

object DlcDcDefinition {
    private val CATALOG = load()

    @JvmStatic
    fun catalog(): DcSchemaCatalog = CATALOG

    @JvmStatic
    fun register(profile: String): DcLanguage = register(profile, null)

    @JvmStatic
    fun register(profile: String, values: DcObject?): DcLanguage {
        val selected = CATALOG.profile(profile)
            ?: throw IllegalArgumentException("Unknown DLC Manager profile: $profile")
        return CATALOG.language(selected, values)
    }

    private fun load(): DcSchemaCatalog {
        try {
            DlcDcDefinition::class.java.getResourceAsStream("/META-INF/dlc-manager/dlc-definition.json").use { input ->
                if (input == null) throw IllegalStateException("Missing DLC Manager DC definition")
                return DcSchemaCatalog.fromJson(input)
            }
        } catch (exception: IOException) {
            throw IllegalStateException("Cannot load DLC Manager DC definition", exception)
        }
    }
}
