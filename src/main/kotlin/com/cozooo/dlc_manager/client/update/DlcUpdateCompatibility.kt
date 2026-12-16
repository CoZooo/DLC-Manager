package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.core.DlcDcDefinition

object DlcUpdateCompatibility {
    private val CATALOG = DlcDcDefinition.catalog()
    private val PROFILE = CATALOG.profile("update")

    fun knownFields(source: DcObject, unknown: MutableList<String>): DcObject = filter(source, emptyList(), unknown).asObject()

    private fun filter(value: DcValue, path: List<String>, unknown: MutableList<String>): DcValue {
        if (value is DcArray) {
            val result = DcArray()
            for (child in value) {
                val entryPath = if (CATALOG.category(PROFILE, path + "*") != null) path + "*" else path
                result.add(if (child.isObject || child.isArray) filter(child, entryPath, unknown) else child.deepCopy())
            }
            return result
        }
        if (value !is DcObject) return value.deepCopy()
        val result = DcObject()
        for ((key, child) in value.entrySet()) {
            val childPath = path + key
            val field = CATALOG.field(PROFILE, path, key)
            val category = CATALOG.category(PROFILE, childPath)
            if (field != null) result.put(key, child.deepCopy())
            else if (category != null) result.put(key, filter(child, childPath, unknown))
            else unknown.add(childPath.joinToString("."))
        }
        return result
    }
}
