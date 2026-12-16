package com.cozooo.dlc_manager.client.server

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcNull
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcUserPaths
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists

object DlcServerList {
    private const val STORE_FILE = "servers.dc"
    private const val PACKS_KEY = "packs"
    private const val ID_KEY = "id"
    private val entries = mutableListOf<DlcServerEntry>()
    private var lastSelectedKey: String? = null
    private var activeKey: String? = null

    @JvmStatic
    fun storePath(): Path = DlcUserPaths.configFile(STORE_FILE)

    @JvmStatic
    fun load() {
        entries.clear()
        lastSelectedKey = null
        val key = identityKey()
        activeKey = key
        val data = findProfile(key)
        if (data != null) {
            apply(data)
            return
        }
        migrateLegacy()
    }

    @JvmStatic
    fun save() {
        activeKey = identityKey()
        writeCurrent()
    }

    internal fun rememberConnection(entry: DlcServerEntry) {
        update(entry, select = true) {
            password = entry.password
            if (!entry.name.isNullOrBlank()) name = entry.name
        }
    }

    internal fun rememberRcon(entry: DlcServerEntry) {
        update(entry, select = false) {
            rconPort = entry.rconPort
            rconPassword = entry.rconPassword
        }
    }

    private inline fun update(entry: DlcServerEntry, select: Boolean, edit: DlcServerEntry.() -> Unit) {
        load()
        val key = entry.getKey()
        val existing = entries.firstOrNull { it.getKey() == key }
        if (existing == null) entries += entry else existing.edit()
        if (select) lastSelectedKey = key
        save()
    }

    private fun findProfile(key: String): DcObject? {
        val packs = DlcDcConfigIO.getArrayIgnoreCase(
            DlcDcConfigIO.read(storePath(), DlcDcConfigIO.Layout.GENERIC), PACKS_KEY
        ) ?: return null
        for (element in packs) {
            if (element is DcObject && key == DlcDcConfigIO.getStringIgnoreCase(element, ID_KEY)) {
                return element
            }
        }
        return null
    }

    private fun identityKey(): String {
        val modpack = DlcConfig.getModpack()
        if (!modpack.isNullOrBlank()) {
            return "pack:" + modpack.trim()
        }
        val root = DlcConfig.getDlcRoot()
        return "path:" + root.toAbsolutePath().normalize()
    }

    private fun migrateLegacy() {
        val legacyTmp = DlcPaths.tmpRoot().resolve("servers.dc")
        val legacyConfig = DlcPaths.managerConfigDir().resolve("servers.dc")
        val source = when {
            legacyTmp.exists() -> legacyTmp
            legacyConfig.exists() -> legacyConfig
            else -> return
        }
        val legacy = DlcDcConfigIO.read(source, DlcDcConfigIO.Layout.GENERIC) ?: return
        apply(legacy)
        if (writeCurrent()) {
            try {
                source.deleteIfExists()
            } catch (_: IOException) {
            }
        }
    }

    private fun apply(data: DcObject) {
        entries.clear()
        val servers = DlcDcConfigIO.getArrayIgnoreCase(data, "servers")
        if (servers != null) {
            for (element in servers) {
                if (element is DcObject) {
                    val entry = DlcServerEntry()
                    entry.name = DlcDcConfigIO.getStringIgnoreCase(element, "name")
                    entry.host = DlcDcConfigIO.getStringIgnoreCase(element, "host")
                    entry.port = readInt(element, "port", 0)
                    entry.password = DlcDcConfigIO.getStringIgnoreCase(element, "password")
                    entry.rconPort = readInt(element, "rconPort", 25575)
                    if (DlcDcConfigIO.getIgnoreCase(element, "rconPassword") is DcNull) {
                        entry.rconPassword = null
                    } else {
                        val rconPassword = DlcDcConfigIO.getStringIgnoreCase(element, "rconPassword")
                        if (rconPassword != null) {
                            entry.rconPassword = rconPassword
                        }
                    }
                    entries.add(entry)
                }
            }
        }
        lastSelectedKey = DlcDcConfigIO.getStringIgnoreCase(data, "lastSelected")
    }

    private fun readInt(obj: DcObject, key: String, fallback: Int): Int {
        val value = DlcDcConfigIO.getIgnoreCase(obj, key)
        if (value is DcNumber) return value.intValue()
        if (value != null && value.isScalar) {
            return value.asString().trim().toIntOrNull() ?: fallback
        }
        return fallback
    }

    private fun writeCurrent(): Boolean {
        val key = activeKey
        if (key.isNullOrBlank()) {
            return false
        }
        var root = DlcDcConfigIO.read(storePath(), DlcDcConfigIO.Layout.GENERIC)
        if (root == null) {
            root = DcObject()
        }
        var packs = DlcDcConfigIO.getArrayIgnoreCase(root, PACKS_KEY)
        if (packs == null) {
            packs = DcArray()
            root.put(PACKS_KEY, packs)
        }
        val profile = DcObject()
        profile.put(ID_KEY, key)
        val serializedServers = DcArray()
        for (entry in entries) {
            val obj = DcObject()
            entry.name?.let { obj.put("name", it) }
            entry.host?.let { obj.put("host", it) }
            obj.put("port", entry.port)
            entry.password?.let { obj.put("password", it) }
            obj.put("rconPort", entry.rconPort)
            entry.rconPassword?.let { obj.put("rconPassword", it) }
            serializedServers.add(obj)
        }
        profile.put("servers", serializedServers)
        lastSelectedKey?.let { profile.put("lastSelected", it) }
        var replaced = false
        for (i in 0 until packs.size()) {
            val element = packs[i]
            if (element is DcObject && key == DlcDcConfigIO.getStringIgnoreCase(element, ID_KEY)) {
                packs.set(i, profile)
                replaced = true
                break
            }
        }
        if (!replaced) {
            packs.add(profile)
        }
        return write(root)
    }

    private fun write(root: DcObject): Boolean {
        return try {
            storePath().parent?.createDirectories()
            DlcDcConfigIO.write(storePath(), root, DlcDcConfigIO.Layout.GENERIC)
        } catch (_: IOException) {
            false
        }
    }

    @JvmStatic
    fun getEntries(): List<DlcServerEntry> = entries.toList()

    @JvmStatic
    fun setEntries(newEntries: List<DlcServerEntry>?) {
        entries.clear()
        newEntries?.filterNotNullTo(entries)
    }

    @JvmStatic
    fun addEntry(entry: DlcServerEntry?) {
        if (entry == null) {
            return
        }
        entries.add(entry)
    }

    @JvmStatic
    fun removeEntry(key: String?) {
        if (key.isNullOrBlank()) {
            return
        }
        entries.removeIf { key == it.getKey() }
    }

    @JvmStatic
    fun getLastSelectedKey(): String? = lastSelectedKey

    @JvmStatic
    fun setLastSelectedKey(key: String?) {
        lastSelectedKey = key
    }
}
