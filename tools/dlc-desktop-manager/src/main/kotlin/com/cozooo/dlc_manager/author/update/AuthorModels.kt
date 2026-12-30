package com.cozooo.dlc_manager.author.update

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import java.nio.file.Path

internal class AuthorInputError(val key: String, vararg val values: String) : IllegalArgumentException(key)
internal class AuthorSourceChanged : IllegalStateException("Source changed after review")

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
internal data class PackVersion(val version: String)

@Serializable
internal data class PackFile(val blob: String, val sha256: String, val size: Long, val executable: Boolean = false)

internal data class PackChange(val path: String, val before: PackFile?, val after: PackFile?)

@Serializable
internal data class ReleaseOptions(
    val target: PackVersion,
    val platform: String = "universal",
    val changelog: Map<String, String> = emptyMap(),
    val hidden: Boolean = false,
    val updateManager: String = "",
    val overrides: Map<String, String> = emptyMap(),
    val semanticDc: Boolean = true,
    val advancedDc: String = "",
    val rehearse: Boolean = true,
)

private object PathSerializer : KSerializer<Path> {
    override val descriptor = PrimitiveSerialDescriptor("Path", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Path) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): Path = Path.of(decoder.decodeString())
}

internal class IndexedEntries<T>(element: KSerializer<T>) : KSerializer<List<T>> {
    private val entries = MapSerializer(Int.serializer(), element)
    override val descriptor = entries.descriptor
    override fun serialize(encoder: Encoder, value: List<T>) =
        entries.serialize(encoder, value.indices.associateWith(value::get))

    override fun deserialize(decoder: Decoder): List<T> {
        val decoded = entries.deserialize(decoder)
        return List(decoded.size) { decoded.getValue(it) }
    }
}

internal object StringEntries : KSerializer<Set<String>> {
    private val entries = IndexedEntries(String.serializer())
    override val descriptor = entries.descriptor
    override fun serialize(encoder: Encoder, value: Set<String>) = entries.serialize(encoder, value.toList())
    override fun deserialize(decoder: Decoder): Set<String> = entries.deserialize(decoder).toSet()
}

@Serializable
internal data class AuthorProject(
    val id: String,
    val name: String,
    @Serializable(with = PathSerializer::class) val source: Path,
    @Serializable(with = PathSerializer::class) val output: Path,
    val current: PackVersion,
    val baseline: String,
    @Serializable(with = IndexedEntries::class) val releases: List<PackRelease> = emptyList(),
    val draft: ReleaseOptions? = null,
    @Serializable(with = StringEntries::class) val held: Set<String> = emptySet(),
    val original: String = baseline,
    val revision: Long = 0,
    val draftReleaseId: String? = null,
    @Serializable(with = IndexedEntries::class) val excludes: List<String> = emptyList(),
    val watch: Boolean = true,
    val gitRoot: String? = null,
) {
    val useSourceGit: Boolean get() = gitRoot != null
    val repositoryRoot: Path get() = gitRoot?.let { Path.of(it) } ?: source
}

@Serializable
internal data class PackRelease(
    val id: String,
    val createdAt: String,
    val version: PackVersion,
    @Serializable(with = PathSerializer::class) val archive: Path,
    val sha256: String,
    val verification: String,
    val baseline: String,
    val options: ReleaseOptions? = null,
    // 玩家保留了本地文件时，安装结果和作者的基线不同。
    val installed: String = baseline,
)

internal data class PackPreview(
    val project: AuthorProject,
    val changes: List<PackChange>,
    val tree: String,
    val historical: Boolean,
    val skippedLinks: Set<String> = emptySet(),
)

internal data class PackReview(
    val preview: PackPreview,
    val options: ReleaseOptions,
    val held: Set<String>,
    val manifest: String,
)
