package com.cozooo.dlc_manager.app

import com.cozooo.dlc_manager.client.pack.DlcPackArchive
import com.cozooo.dlc_manager.client.remote.DlcRedirectLoader
import com.cozooo.dlc_manager.client.update.DlcUpdateDcParser
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcDcJsonBridge
import com.cozooo.dlc_manager.core.DlcPaths
import com.google.gson.JsonParser
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.useDirectoryEntries

internal data class LauncherHeadline(
    val title: String,
    val detail: String,
    val url: String? = null,
    val prompt: String = "",
)

internal data class LauncherOverview(
    val enabled: Int?,
    val presets: Int,
    val packs: Int,
    val events: List<LauncherHeadline>,
    val notice: LauncherHeadline?,
    val version: String?,
    val dlcVersion: String?,
    val updates: List<LauncherHeadline>,
)

// The live manager loaders can create or migrate files and rely on a global game directory.
// Preview the selected directory without activating it or modifying a previous workspace.
internal fun readLauncherOverview(gameDir: Path, language: String): LauncherOverview {
    val config = gameDir.resolve("config/dlc_manager")
    val configured = DlcDcFormatUtil.readRecord(config.resolve("config.dc"))?.category("paths")?.text("dlcRoot")
    val roots = configured.orEmpty().split(',').mapNotNull { DlcPaths.parsePathLenient(it.trim()) }
        .ifEmpty { listOf(Path.of(DlcConfig.DEFAULT_DLC_ROOT)) }
        .map { gameDir.resolve(it).normalize() }.distinct()
    val root = roots.first()
    fun info(name: String) = DlcDcFormatUtil.readRecord(config.resolve(name))
        ?: DlcDcFormatUtil.readRecord(root.resolve("info").resolve(name))
    val version = info("version.dc")
    val notice = info("notice.dc")?.takeUnless { it.boolean("isNoticeEnabled") == false }?.let { record ->
        fun text(key: String): String {
            val translations = record.localized(key)
            return translations[language] ?: translations["en_us"] ?: translations.values.firstOrNull().orEmpty()
        }
        val subtitle = if (record.category("Subhead")?.boolean("enabled") == false) "" else text("Subhead")
        LauncherHeadline(text("Title"), subtitle.ifBlank { text("Contents").take(512) })
    }
    val events = roots.flatMap { listOf(it, it.resolve("info")) }
        .flatMap(DlcRedirectLoader::load)
        .filter { it.isAvailableFor(language) }
        .mapNotNull {
            val url = it.getRedirectUrl()?.trim() ?: return@mapNotNull null
            val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
            if (uri.host == null || uri.userInfo != null || uri.scheme?.lowercase() !in setOf("http", "https")) {
                return@mapNotNull null
            }
            LauncherHeadline(
                it.resolveDisplayName(language), it.resolveTip(language).ifBlank { uri.host }, url, it.resolveNotice(language),
            )
        }.distinctBy { it.url }
    val states = roots.map { it.resolve("tmp/state.dc") }.filter { it.isRegularFile(NOFOLLOW_LINKS) }
        .ifEmpty { listOf(config.resolve("state.dc")) }.mapNotNull(DlcDcFormatUtil::readRecord)
    val enabled = mutableSetOf<String>()
    for (state in states) {
        val items = state.category("DLC") ?: state.category("stateById") ?: state
        items.forEachSection { id, item -> if (item.flag("enabled")) enabled.add(id) }
    }
    val presets = roots.sumOf { dir ->
        val preset = dir.resolve("preset")
        if (!preset.isDirectory(NOFOLLOW_LINKS)) 0 else Files.walk(preset).use { paths ->
            paths.filter { it.isRegularFile(NOFOLLOW_LINKS) && DlcDcConfigIO.isDc(it) }.count().toInt()
        }
    }
    val packs = root.resolve("pack").files().count { DlcPackArchive.isArchiveFileName(it.name) }
    val updates = root.resolve("update").files().filter { it.name.endsWith(".zip", true) }
        .sortedDescending().mapNotNull { readUpdate(it, language) }
    return LauncherOverview(
        enabled.size.takeIf { states.isNotEmpty() }, presets, packs, events, notice,
        version?.text("version") ?: version?.text("base"), version?.text("dlc"), updates,
    )
}

private fun Path.files(): List<Path> = if (!isDirectory(NOFOLLOW_LINKS)) emptyList() else
    useDirectoryEntries { files -> files.filter { it.isRegularFile(NOFOLLOW_LINKS) }.toList() }

private fun readUpdate(path: Path, language: String): LauncherHeadline? = runCatching {
    ZipFile(path.toFile()).use { zip ->
        val entry = zip.entries().asSequence().firstOrNull {
            it.name.substringAfterLast('/').lowercase() in setOf("update.dc", "update.json")
        } ?: return null
        // Limit automatically read manifests even for compressed or malformed archives.
        val limit = 512 * 1024
        val bytes = zip.getInputStream(entry).use { it.readNBytes(limit + 1) }
        if (bytes.size > limit) return null
        val raw = bytes.toString(Charsets.UTF_8)
        val source = if (entry.name.endsWith(".dc", true)) {
            DlcUpdateDcParser.parse(raw)
        } else {
            DlcDcJsonBridge.fromGsonObject(JsonParser.parseString(raw).asJsonObject)
        }
        val manifest = DlcUpdateManifest.fromDcObject(source)?.takeUnless { it.isHidden } ?: return null
        val version = manifest.version ?: return null
        val title = listOfNotNull(version.dlcOld, version.dlcNew).joinToString(" → ").ifBlank { path.name }
        LauncherHeadline(title, manifest.resolveChangelog(language).take(512).ifBlank { path.name })
    }
}.getOrNull()
