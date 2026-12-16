package com.cozooo.dlc_manager.client.selfupdate

import com.cozooo.dlc_manager.client.download.DlcCurseForgeClient
import com.cozooo.dlc_manager.client.download.DlcDownloadUtil
import com.cozooo.dlc_manager.client.download.DlcModrinthClient
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateSkipStore
import com.cozooo.dlc_manager.core.DlcVersionUtil
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcTmpPaths
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import java.util.Locale
import java.util.regex.Pattern
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.moveTo
import kotlin.io.path.name
import kotlin.io.path.outputStream

object DlcSelfUpdateService {
    const val MOD_ID: String = "dlc_manager"
    const val PROJECT_ID: String = "1424546"
    private const val MODRINTH_PROJECT_ID: String = "B05EUil9"
    private val DISPLAY_NAME_VERSION_PATTERN: Pattern = Pattern.compile(
        "^\\s*(\\d+\\.\\d+(?:\\.\\d+)?(?:-[0-9A-Za-z][0-9A-Za-z.]*)?)\\s*\\("
    )
    private val FILE_NAME_VERSION_PATTERN: Pattern = Pattern.compile("\\d+\\.\\d+(?:\\.\\d+)?")
    private val FILE_NAME_PRERELEASE_PATTERN: Pattern = Pattern.compile(
        "(?i)(?:alpha|beta|rc|pre|nightly|build)[0-9A-Za-z.]*"
    )
    private val MAJOR_VERSION_PATTERN: Pattern = Pattern.compile("(\\d+)")

    @JvmStatic
    fun checkForUpdate(): SelfUpdateResult {
        return checkForUpdate(null)
    }

    @JvmStatic
    fun checkForUpdate(targetVersion: String?): SelfUpdateResult {
        val loader = DlcPlatformServices.loaderName()
        val mcVersion = DlcPlatformServices.mcVersion()
        val currentVersion = DlcPlatformServices.modVersion(MOD_ID)
        var requestedVersion = targetVersion?.trim()
        if (!requestedVersion.isNullOrBlank().not()) {
            requestedVersion = null
        }
        if (loader.isNullOrBlank() || mcVersion.isNullOrBlank()) {
            return SelfUpdateResult.none(currentVersion)
        }
        if (requestedVersion != null && isSameVersion(currentVersion, requestedVersion)) {
            val result = SelfUpdateResult.none(currentVersion)
            result.latestVersion = requestedVersion
            result.requestedVersion = requestedVersion
            return result
        }
        return if (requestedVersion == null) {
            checkAutomaticUpdate(currentVersion, mcVersion, loader)
        } else {
            checkRequestedVersion(currentVersion, requestedVersion, mcVersion, loader)
        }
    }

    private fun checkAutomaticUpdate(currentVersion: String?, mcVersion: String?, loader: String?): SelfUpdateResult {
        val candidates = ArrayList<UpdateCandidate>()
        var fetched = false
        try {
            for (file in DlcCurseForgeClient.fetchFiles(PROJECT_ID, mcVersion, loader)) {
                UpdateCandidate.fromCurseForge(file)?.let { candidates.add(it) }
            }
            fetched = true
        } catch (_: Exception) {
        }
        var best = pickUpdateCandidate(currentVersion, candidates)
        if (best == null) {
            try {
                for (version in DlcModrinthClient.fetchVersions(MODRINTH_PROJECT_ID, mcVersion, loader)) {
                    UpdateCandidate.fromModrinth(version)?.let { candidates.add(it) }
                }
                fetched = true
            } catch (_: Exception) {
            }
            best = pickUpdateCandidate(currentVersion, candidates)
        }
        if (!fetched) {
            return SelfUpdateResult.failed(currentVersion)
        }
        if (best == null) {
            return SelfUpdateResult.none(currentVersion)
        }
        if (best.curseForgeFile != null && best.url.isNullOrBlank()) {
            try {
                DlcCurseForgeClient.resolveDownloadUrl(PROJECT_ID, best.curseForgeFile)
            } catch (_: Exception) {
            }
            best.url = best.curseForgeFile?.url
        }
        if (best.url.isNullOrBlank()) {
            return SelfUpdateResult.failed(currentVersion)
        }
        val result = SelfUpdateResult()
        result.currentVersion = currentVersion ?: ""
        result.latestVersion = best.version ?: ""
        result.downloadUrl = best.url
        result.fileName = best.fileName
        result.fileId = best.fileId
        result.displayName = best.displayName
        result.fileDate = best.fileDate
        result.hasUpdate = true
        return result
    }

    private fun checkRequestedVersion(currentVersion: String?, requestedVersion: String, mcVersion: String?, loader: String?): SelfUpdateResult {
        var lookupFailed = false
        var file: DlcCurseForgeClient.CurseForgeFile? = null
        try {
            file = DlcCurseForgeClient.fetchFileByIdOrVersion(PROJECT_ID, requestedVersion, mcVersion, loader)
        } catch (_: Exception) {
            lookupFailed = true
        }
        if (file != null) {
            return requestedCurseForgeResult(currentVersion, requestedVersion, file)
        }
        var version: DlcModrinthClient.ModrinthVersion? = null
        try {
            version = DlcModrinthClient.fetchVersionByIdOrVersion(MODRINTH_PROJECT_ID, requestedVersion, mcVersion, loader)
        } catch (_: Exception) {
        }
        if (version != null) {
            return requestedModrinthResult(currentVersion, requestedVersion, version)
        }
        val result = SelfUpdateResult.none(currentVersion)
        result.requestedVersion = requestedVersion
        if (lookupFailed) {
            result.checkFailed = true
        } else {
            result.missingRequestedVersion = true
        }
        return result
    }

    private fun requestedCurseForgeResult(currentVersion: String?, requestedVersion: String, file: DlcCurseForgeClient.CurseForgeFile): SelfUpdateResult {
        if (file.url.isNullOrBlank()) {
            try {
                DlcCurseForgeClient.resolveDownloadUrl(PROJECT_ID, file)
            } catch (_: Exception) {
            }
        }
        if (file.url.isNullOrBlank()) {
            val failed = SelfUpdateResult.failed(currentVersion)
            failed.requestedVersion = requestedVersion
            return failed
        }
        val latestVersion = extractVersion(file.displayName, file.fileName)
        val effectiveVersion = if (latestVersion.isNullOrBlank()) requestedVersion else latestVersion
        val result = SelfUpdateResult()
        result.currentVersion = currentVersion ?: ""
        result.latestVersion = effectiveVersion
        result.downloadUrl = file.url
        result.fileName = file.fileName
        result.fileId = file.id
        result.displayName = file.displayName
        result.fileDate = file.fileDate
        result.hasUpdate = !isSameVersion(currentVersion, effectiveVersion)
        result.requestedVersion = requestedVersion
        return result
    }

    private fun requestedModrinthResult(currentVersion: String?, requestedVersion: String, version: DlcModrinthClient.ModrinthVersion): SelfUpdateResult {
        if (version.url.isNullOrBlank()) {
            val failed = SelfUpdateResult.failed(currentVersion)
            failed.requestedVersion = requestedVersion
            return failed
        }
        val latestVersion = version.versionNumber
        val effectiveVersion = if (latestVersion.isNullOrBlank()) requestedVersion else latestVersion
        val result = SelfUpdateResult()
        result.currentVersion = currentVersion ?: ""
        result.latestVersion = effectiveVersion
        result.downloadUrl = version.url
        result.fileName = version.fileName
        result.fileId = version.versionId
        result.displayName = effectiveVersion
        result.fileDate = version.datePublished?.toString()
        result.hasUpdate = !isSameVersion(currentVersion, effectiveVersion)
        result.requestedVersion = requestedVersion
        return result
    }

    @JvmStatic
    fun downloadUpdate(result: SelfUpdateResult?): DownloadResult {
        if (result == null || !result.hasUpdate || result.downloadUrl.isNullOrBlank()) {
            return DownloadResult.failed("no_update")
        }
        var fileName = result.fileName
        if (fileName.isNullOrBlank()) {
            fileName = DlcDownloadUtil.extractFileNameFromUrl(result.downloadUrl)
        }
        if (fileName.isNullOrBlank()) {
            fileName = "dlc_manager-update.jar"
        }
        val dlcRoot = DlcPaths.dlcRoot()
        try {
            if (!dlcRoot.exists()) {
                dlcRoot.createDirectories()
            }
        } catch (_: IOException) {
        }
        val updateDir = DlcTmpPaths.resolve(dlcRoot, "selfupdate") ?: return DownloadResult.failed("dlc_root_missing")
        val tempFile = updateDir.resolve("$fileName.part")
        val targetFile = updateDir.resolve(fileName)
        try {
            updateDir.createDirectories()
            if (tempFile.exists()) {
                tempFile.deleteIfExists()
            }
            downloadToFile(result.downloadUrl!!, tempFile)
            tempFile.moveTo(targetFile, overwrite = true)
        } catch (_: Exception) {
            try {
                tempFile.deleteIfExists()
            } catch (_: IOException) {
            }
            return DownloadResult.failed("download_failed")
        }
        val modFilePath = DlcPlatformServices.modFilePath(MOD_ID)
        if (modFilePath == null || !modFilePath.exists() || modFilePath.isDirectory()) {
            try {
                targetFile.deleteIfExists()
            } catch (_: IOException) {
            }
            return DownloadResult.failed("mod_file_missing")
        }
        val modsDir = modFilePath.parent
        if (modsDir == null) {
            try {
                targetFile.deleteIfExists()
            } catch (_: IOException) {
            }
            return DownloadResult.failed("mod_file_missing")
        }
        val finalFile = modsDir.resolve(targetFile.name)
        try {
            val backupFile = replaceModFileNow(targetFile, finalFile, modFilePath)
            if (backupFile != null) {
                saveHistory(
                    backupFile,
                    result.currentVersion,
                    result.latestVersion,
                    modFilePath.name,
                    finalFile.name
                )
            }
        } catch (_: IOException) {
            try {
                targetFile.deleteIfExists()
            } catch (_: IOException) {
            }
            return DownloadResult.failed("download_failed")
        }
        clearSkipPromptMarker()
        clearPendingMarker()
        return DownloadResult.success(finalFile)
    }

    private fun SelfUpdateResult.skipMarker() =
        DlcUpdateSkipStore.Self(fileId.orEmpty(), latestVersion.orEmpty(), fileName.orEmpty())

    @JvmStatic
    fun skipPromptForUpdate(result: SelfUpdateResult?) {
        if (result?.hasUpdate == true) DlcUpdateSkipStore.saveSelf(result.skipMarker())
    }

    @JvmStatic
    fun isPromptSkippedForUpdate(result: SelfUpdateResult?): Boolean =
        result?.hasUpdate == true && DlcUpdateSkipStore.matchesSelf(result.skipMarker())

    @JvmStatic
    fun applyPendingUpdate(): Boolean {
        val marker = getMarkerPath() ?: return false
        val record = DlcDcFormatUtil.readRecord(marker) ?: return false
        val pending = resolveStoredPath(record.text("pendingFile")) ?: return false
        val target = resolveStoredPath(record.text("targetFile")) ?: return false
        if (!pending.exists()) {
            return false
        }
        return try {
            val targetDir = target.parent ?: return false
            val dlcRoot = DlcPaths.dlcRoot()
            try {
                if (!dlcRoot.exists()) {
                    dlcRoot.createDirectories()
                }
            } catch (_: IOException) {
            }
            val backupDir = DlcTmpPaths.resolve(dlcRoot, "selfupdate") ?: return false
            backupDir.createDirectories()
            if (target.exists()) {
                val backupName = target.name + "." + System.currentTimeMillis() + ".bak"
                target.moveTo(backupDir.resolve(backupName), overwrite = true)
            }
            if (pending.parent != targetDir) {
                val newTarget = targetDir.resolve(pending.name)
                pending.copyTo(newTarget, overwrite = true)
                pending.deleteIfExists()
            }
            marker.deleteIfExists()
            true
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun rollbackToPrevious(): Boolean {
        val history = loadHistory()
        if (history == null || history.backupFile.isNullOrBlank()) {
            return false
        }
        val backup = DlcPaths.parsePathLenient(history.backupFile) ?: return false
        if (!backup.exists()) {
            return false
        }
        val current = DlcPlatformServices.modFilePath(MOD_ID)
        if (current == null || !current.exists()) {
            return false
        }
        val dlcRoot = DlcPaths.dlcRoot()
        return try {
            if (!dlcRoot.exists()) {
                dlcRoot.createDirectories()
            }
            val backupDir = DlcTmpPaths.resolve(dlcRoot, "selfupdate") ?: return false
            backupDir.createDirectories()
            val modsDir = current.parent ?: return false
            if (!history.newFileName.isNullOrBlank()) {
                val newFile = modsDir.resolve(history.newFileName)
                if (newFile.exists()) {
                    newFile.deleteIfExists()
                }
            }
            if (current.exists()) {
                val backupName = current.name + "." + System.currentTimeMillis() + ".bak"
                current.moveTo(backupDir.resolve(backupName), overwrite = true)
            }
            val restoreName = if (history.oldFileName.isNullOrBlank()) {
                var backupName = backup.name
                if (backupName.endsWith(".bak")) {
                    backupName = backupName.substring(0, backupName.length - 4)
                    val lastDot = backupName.lastIndexOf('.')
                    if (lastDot > 0) {
                        val tail = backupName.substring(lastDot + 1)
                        if (tail.chars().allMatch(Character::isDigit)) {
                            backupName = backupName.substring(0, lastDot)
                        }
                    }
                }
                backupName
            } else {
                history.oldFileName
            }
            modsDir.createDirectories()
            val target = modsDir.resolve(restoreName)
            backup.moveTo(target, overwrite = true)
            clearHistory()
            true
        } catch (_: IOException) {
            false
        }
    }

    @JvmStatic
    fun loadHistory(): SelfUpdateHistory? {
        val record = DlcDcFormatUtil.readRecord(getHistoryPath()) ?: return null
        val backup = record.text("backupFile")
        val relative = backup?.takeIf(String::isNotBlank)?.let(DlcPaths::parsePathLenient)?.takeUnless(Path::isAbsolute)
        return SelfUpdateHistory(
            oldVersion = record.text("oldVersion"),
            newVersion = record.text("newVersion"),
            backupFile = relative?.let { DlcPaths.dlcRoot().resolve(it).toString() } ?: backup,
            oldFileName = record.text("oldFileName"),
            newFileName = record.text("newFileName"),
            appliedAt = record.text("appliedAt"),
        )
    }

    @JvmStatic
    fun clearHistory() {
        val path = getHistoryPath() ?: return
        try {
            path.deleteIfExists()
        } catch (_: IOException) {
        }
    }

    @Throws(IOException::class)
    private fun replaceModFileNow(downloadedFile: Path, finalFile: Path, currentModFile: Path): Path? {
        val dlcRoot = DlcPaths.dlcRoot()
        if (!dlcRoot.exists()) {
            dlcRoot.createDirectories()
        }
        val backupDir = DlcTmpPaths.resolve(dlcRoot, "selfupdate") ?: throw IOException("dlc_root_missing")
        backupDir.createDirectories()
        var backupPath: Path? = null
        if (currentModFile.exists()) {
            val backupName = currentModFile.name + "." + System.currentTimeMillis() + ".bak"
            backupPath = backupDir.resolve(backupName)
            currentModFile.moveTo(backupPath, overwrite = true)
        }
        if (downloadedFile != finalFile) {
            downloadedFile.copyTo(finalFile, overwrite = true)
            downloadedFile.deleteIfExists()
        }
        return backupPath
    }

    private fun saveHistory(backupFile: Path, oldVersion: String?, newVersion: String?, oldFileName: String?, newFileName: String?) {
        val path = getHistoryPath() ?: return
        val root = DlcPaths.dlcRoot()
        DlcDcFormatUtil.editRecord(path) {
            this["oldVersion"] = oldVersion.orEmpty()
            this["newVersion"] = newVersion.orEmpty()
            this["backupFile"] = (if (backupFile.startsWith(root)) root.relativize(backupFile) else backupFile.fileName).toString()
            this["oldFileName"] = oldFileName.orEmpty()
            this["newFileName"] = newFileName.orEmpty()
            this["appliedAt"] = Instant.now().toString()
        }
    }

    private fun getHistoryPath(): Path? {
        val dlcRoot = DlcPaths.dlcRoot()
        val dir = DlcTmpPaths.resolve(dlcRoot, "selfupdate") ?: return null
        return DlcDcFormatUtil.resolveConfigPath(dir, "self_update_history")
    }

    private fun clearPendingMarker() {
        try {
            getMarkerPath()?.deleteIfExists()
        } catch (_: IOException) {
        }
    }

    private fun clearSkipPromptMarker() {
        DlcUpdateSkipStore.removeSection(DlcUpdateSkipStore.SECTION_SELF_UPDATE)
    }

    private fun resolveStoredPath(value: String?): Path? {
        val raw = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val path = DlcPaths.parsePathLenient(raw) ?: return null
        return if (path.isAbsolute) path else DlcPlatformServices.gameDir().resolve(path).normalize()
    }

    private fun getMarkerPath(): Path? {
        val configDir = DlcPlatformServices.configDir()
        val dir = configDir.resolve("dlc_manager")
        return DlcDcFormatUtil.resolveConfigPath(dir, "self_update")
    }

    @Throws(IOException::class)
    private fun downloadToFile(url: String, target: Path) {
        var connection: HttpURLConnection? = null
        try {
            connection = URI.create(url).toURL().openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 20000
            connection.readTimeout = 180000
            connection.setRequestProperty("User-Agent", "DLC-Manager")
            connection.connect()
            if (connection.responseCode >= 400) {
                throw IOException("http " + connection.responseCode)
            }
            target.toAbsolutePath().normalize().parent?.createDirectories()
            BufferedInputStream(connection.inputStream).use { input ->
                target.outputStream().use { output: OutputStream ->
                    val buffer = ByteArray(8192)
                    var len = input.read(buffer)
                    while (len >= 0) {
                        output.write(buffer, 0, len)
                        len = input.read(buffer)
                    }
                }
            }
        } finally {
            connection?.disconnect()
        }
    }

    @JvmStatic
    fun isUpdateAvailable(currentVersion: String?, latestVersion: String?, file: DlcCurseForgeClient.CurseForgeFile?): Boolean {
        if (currentVersion.isNullOrBlank()) {
            return true
        }
        val current = currentVersion.trim()
        if (!latestVersion.isNullOrBlank()) {
            var channel: DlcVersionUtil.Channel? = releaseTypeChannel(file?.releaseType ?: 0)
            if (channel == null) {
                channel = versionChannel(latestVersion)
            }
            return shouldOfferUpdate(current, latestVersion, channel)
        }
        val fileName = file?.fileName ?: ""
        val display = file?.displayName ?: ""
        if (fileName.contains(current) || display.contains(current)) {
            return false
        }
        return true
    }

    @JvmStatic
    fun isMajorVersionChanged(currentVersion: String?, latestVersion: String?): Boolean {
        val currentMajor = extractMajorVersion(currentVersion) ?: return false
        val latestMajor = extractMajorVersion(latestVersion) ?: return false
        return currentMajor != latestMajor
    }

    private fun extractMajorVersion(version: String?): Int? {
        if (version.isNullOrBlank()) {
            return null
        }
        val matcher = MAJOR_VERSION_PATTERN.matcher(version.trim())
        if (!matcher.find()) {
            return null
        }
        return try {
            matcher.group(1).toInt()
        } catch (_: NumberFormatException) {
            null
        }
    }

    @JvmStatic
    fun pickUpdateCandidate(currentVersion: String?, candidates: List<UpdateCandidate>?): UpdateCandidate? {
        if (candidates == null) {
            return null
        }
        var best: UpdateCandidate? = null
        for (candidate in candidates) {
            if (!shouldOfferUpdate(currentVersion, candidate.version, candidate.channel)) {
                continue
            }
            val currentBest = best
            if (currentBest == null || isBetterCandidate(candidate, currentBest)) {
                best = candidate
            }
        }
        return best
    }

    private fun isBetterCandidate(candidate: UpdateCandidate, currentBest: UpdateCandidate): Boolean {
        val candidateVersion = candidate.version ?: ""
        val bestVersion = currentBest.version ?: ""
        val comparison = try {
            DlcUpdateService.compareVersions(candidateVersion, bestVersion)
        } catch (_: Exception) {
            candidateVersion.compareTo(bestVersion, ignoreCase = true)
        }
        if (comparison != 0) {
            return comparison > 0
        }
        return isAfterInstant(candidate.fileDate, currentBest.fileDate)
    }

    @JvmStatic
    fun shouldOfferUpdate(currentVersion: String?, candidateVersion: String?, candidateChannel: DlcVersionUtil.Channel?): Boolean {
        if (candidateVersion.isNullOrBlank()) {
            return false
        }
        if (currentVersion.isNullOrBlank()) {
            return true
        }
        val current = currentVersion.trim()
        val candidate = candidateVersion.trim()
        if (candidate.equals(current, ignoreCase = true)) {
            return false
        }
        if (!isSameMajorSeries(current, candidate)) {
            return false
        }
        if (!isChannelAllowed(versionChannel(current), candidateChannel)) {
            return false
        }
        return try {
            DlcUpdateService.compareVersions(current, candidate) < 0
        } catch (_: Exception) {
            false
        }
    }

    @JvmStatic
    fun isSameMajorSeries(left: String?, right: String?): Boolean {
        val leftMajor = extractMajorVersion(left) ?: return false
        val rightMajor = extractMajorVersion(right) ?: return false
        return leftMajor == rightMajor
    }

    @JvmStatic
    fun versionChannel(version: String?): DlcVersionUtil.Channel {
        return DlcVersionUtil.channelOf(version)
    }

    @JvmStatic
    fun releaseTypeChannel(releaseType: Int): DlcVersionUtil.Channel? {
        return when (releaseType) {
            3 -> DlcVersionUtil.Channel.ALPHA
            2 -> DlcVersionUtil.Channel.BETA
            1 -> DlcVersionUtil.Channel.STABLE
            else -> null
        }
    }

    @JvmStatic
    fun releaseChannelOf(versionType: String?): DlcVersionUtil.Channel? {
        return DlcVersionUtil.channelByName(versionType)
    }

    @JvmStatic
    fun isChannelAllowed(currentChannel: DlcVersionUtil.Channel?, candidateChannel: DlcVersionUtil.Channel?): Boolean {
        val current = currentChannel ?: DlcVersionUtil.Channel.STABLE
        val candidate = candidateChannel ?: DlcVersionUtil.Channel.STABLE
        return current.accepts(candidate)
    }

    private fun isAfterInstant(candidate: String?, current: String?): Boolean {
        val candidateTime = parseInstantOrNull(candidate) ?: return false
        val currentTime = parseInstantOrNull(current) ?: return true
        return candidateTime.isAfter(currentTime)
    }

    private fun parseInstantOrNull(value: String?): Instant? {
        if (value.isNullOrBlank()) {
            return null
        }
        return try {
            Instant.parse(value.trim())
        } catch (_: Exception) {
            null
        }
    }

    class UpdateCandidate(
        @JvmField val version: String?,
        @JvmField val channel: DlcVersionUtil.Channel?,
        @JvmField val fileName: String?,
        @JvmField val displayName: String?,
        @JvmField val fileId: String?,
        @JvmField val fileDate: String?,
        @JvmField var url: String?
    ) {
        @JvmField var curseForgeFile: DlcCurseForgeClient.CurseForgeFile? = null

        companion object {
            @JvmStatic
            fun fromCurseForge(file: DlcCurseForgeClient.CurseForgeFile?): UpdateCandidate? {
                if (file == null) {
                    return null
                }
                val version = extractPublishedVersion(file.displayName, file.fileName)
                var channel: DlcVersionUtil.Channel? = releaseTypeChannel(file.releaseType)
                if (channel == null) {
                    channel = versionChannel(version)
                }
                val candidate = UpdateCandidate(version, channel, file.fileName, file.displayName, file.id, file.fileDate, file.url)
                candidate.curseForgeFile = file
                return candidate
            }

            @JvmStatic
            fun fromModrinth(version: DlcModrinthClient.ModrinthVersion?): UpdateCandidate? {
                if (version == null) {
                    return null
                }
                var versionText = version.versionNumber
                if (versionText.isNullOrBlank()) {
                    versionText = extractPublishedVersion(null, version.fileName)
                }
                var channel: DlcVersionUtil.Channel? = releaseChannelOf(version.versionType)
                if (channel == null) {
                    channel = versionChannel(versionText)
                }
                return UpdateCandidate(versionText, channel, version.fileName, versionText, version.versionId, version.datePublished?.toString(), version.url)
            }
        }
    }

    private fun isSameVersion(left: String?, right: String?): Boolean {
        if (left.isNullOrBlank() || right.isNullOrBlank()) {
            return false
        }
        return try {
            DlcUpdateService.compareVersions(left, right) == 0
        } catch (_: Exception) {
            left.trim().equals(right.trim(), ignoreCase = true)
        }
    }

    private fun extractVersion(displayName: String?, fileName: String?): String? {
        return extractPublishedVersion(displayName, fileName)
    }

    @JvmStatic
    fun extractPublishedVersion(displayName: String?, fileName: String?): String? {
        var candidate: String? = null
        if (fileName != null) {
            candidate = matchPublishedFileName(fileName)
        }
        if (candidate.isNullOrBlank() && displayName != null) {
            candidate = matchDisplayNameVersion(displayName)
        }
        return candidate
    }

    private fun matchDisplayNameVersion(displayName: String?): String? {
        return matchFirstVersionByPattern(displayName, DISPLAY_NAME_VERSION_PATTERN)
    }

    private fun matchPublishedFileName(fileName: String?): String? {
        if (fileName.isNullOrBlank()) {
            return null
        }
        var name = fileName.trim()
        if (name.lowercase(Locale.ROOT).endsWith(".jar")) {
            name = name.substring(0, name.length - 4)
        }
        val tokens = name.split("-")
        for (i in tokens.indices) {
            val token = tokens[i]
            if (!FILE_NAME_VERSION_PATTERN.matcher(token).matches()) {
                continue
            }
            if (i + 1 < tokens.size && FILE_NAME_PRERELEASE_PATTERN.matcher(tokens[i + 1]).matches()) {
                return "$token-${tokens[i + 1]}"
            }
            return token
        }
        return null
    }

    private fun matchFirstVersionByPattern(source: String?, pattern: Pattern): String? {
        if (source.isNullOrBlank()) {
            return null
        }
        val matcher = pattern.matcher(source)
        return if (matcher.find()) matcher.group(1) else null
    }

    class SelfUpdateResult {
        @JvmField var hasUpdate: Boolean = false
        @JvmField var currentVersion: String? = null
        @JvmField var latestVersion: String? = null
        @JvmField var requestedVersion: String? = null
        @JvmField var checkFailed = false
        @JvmField var missingRequestedVersion: Boolean = false
        @JvmField var fileId: String? = null
        @JvmField var fileName: String? = null
        @JvmField var displayName: String? = null
        @JvmField var fileDate: String? = null
        @JvmField var downloadUrl: String? = null

        companion object {
            @JvmStatic
            fun none(currentVersion: String?): SelfUpdateResult {
                val result = SelfUpdateResult()
                result.hasUpdate = false
                result.currentVersion = currentVersion ?: ""
                return result
            }

            @JvmStatic
            fun failed(currentVersion: String?): SelfUpdateResult {
                val result = none(currentVersion)
                result.checkFailed = true
                return result
            }
        }
    }

    class DownloadResult private constructor(
        @JvmField val success: Boolean,
        @JvmField val reason: String,
        @JvmField val file: Path?,
    ) {
        companion object {
            @JvmStatic
            fun success(file: Path?): DownloadResult {
                return DownloadResult(true, "", file)
            }

            @JvmStatic
            fun failed(reason: String): DownloadResult {
                return DownloadResult(false, reason, null)
            }
        }
    }

    data class SelfUpdateHistory(
        val oldVersion: String?,
        val newVersion: String?,
        val backupFile: String?,
        val oldFileName: String?,
        val newFileName: String?,
        val appliedAt: String?,
    )
}
