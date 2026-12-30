package com.cozooo.dlc_manager.author.update

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal enum class BaselineKind { HEAD, TAG, BRANCH, REMOTE, COMMIT }

internal data class GitBaseline(val kind: BaselineKind, val name: String, val commit: String, val subject: String)

internal data class GitSource(val source: Path, val root: Path, val gitDir: Path, val objects: Path, val format: String)

internal data class GitHistory(val repository: GitSource?, val baselines: List<GitBaseline>)

internal object GitBaselines {
    private const val HISTORY = 50
    private const val REF_FORMAT = "%(symref)%00%(refname:lstrip=2)%00%(objecttype)%00%(objectname)%00%(subject)" +
        "%00%(*objecttype)%00%(*objectname)%00%(*subject)"

    fun repository(source: Path): GitSource? {
        if (!Files.isDirectory(source, NOFOLLOW_LINKS) || !source.isPlainDirectory()) return null
        val pack = source.toRealPath()
        val git = AuthorGit(Path.of(System.getProperty("java.io.tmpdir")))
        if (generateSequence(pack) { it.parent }.none { Files.exists(it.resolve(".git"), NOFOLLOW_LINKS) }) {
            git.command("--version", source = pack)
            return null
        }
        val paths = git.command(
            "rev-parse", "--path-format=absolute", "--show-toplevel", "--absolute-git-dir",
            "--git-path", "objects", "--show-object-format", source = pack,
        ).lines()
        require(paths.size == 4 && paths.last() in setOf("sha1", "sha256"))
        return GitSource(pack, Path.of(paths[0]).toRealPath(), Path.of(paths[1]).toRealPath(),
            Path.of(paths[2]).toRealPath(), paths[3])
    }

    fun inspect(source: Path): GitHistory {
        val repository = repository(source) ?: return GitHistory(null, emptyList())
        return GitHistory(repository, history(repository.source))
    }

    fun discover(source: Path): List<GitBaseline> = inspect(source).baselines

    private fun history(pack: Path): List<GitBaseline> {
        val git = AuthorGit(Path.of(System.getProperty("java.io.tmpdir")))
        fun query(vararg args: String, input: String = "") = git.command(*args, input = input, source = pack)
        val location = query("rev-parse", "--is-inside-work-tree", "--show-prefix", "--revs-only", "HEAD^{commit}").lines()
        if (location.first() != "true" || location.size < 3) return emptyList()
        val prefix = location[1]
        val head = gitId(location[2])
        val candidates = mutableListOf<GitBaseline>()
        val commits = query(
            "log", "--no-color", "--no-show-signature", "--no-notes", "--encoding=UTF-8",
            "--format=%H%x00%s", "--max-count=${HISTORY + 1}", head, "--",
        ).lineSequence().map { row ->
            val id = gitId(row.substringBefore('\u0000'))
            val title = row.substringAfter('\u0000').take(200)
            if (id == head) GitBaseline(BaselineKind.HEAD, "HEAD", id, title)
            else GitBaseline(BaselineKind.COMMIT, id.take(10), id, title)
        }.toList()
        candidates.addAll(commits.take(1))
        fun references(kind: BaselineKind, namespace: String) {
            val refs = query("for-each-ref", "--count=100", "--sort=-creatordate", "--format=$REF_FORMAT", namespace)
            for (row in refs.lineSequence()) {
                val fields = row.split('\u0000')
                if (fields.size != 8 || fields[0].isNotEmpty()) continue
                val type = if (fields[2] == "tag") 5 else 2
                if (fields[type] != "commit") continue
                candidates += GitBaseline(kind, fields[1], gitId(fields[type + 1]), fields[type + 2].take(200))
            }
        }
        references(BaselineKind.TAG, "refs/tags/")
        references(BaselineKind.BRANCH, "refs/heads/")
        references(BaselineKind.REMOTE, "refs/remotes/")
        candidates.addAll(commits.drop(1))
        if (prefix.isEmpty()) return candidates

        val ids = candidates.map { it.commit }.distinct()
        val input = ids.joinToString("") { "$it:$prefix\n" }
        val types = query("cat-file", "--batch-check=%(objecttype)", input = input).lines()
        val available = ids.filterIndexed { index, _ -> types[index] == "tree" }.toSet()
        return candidates.filter { it.commit in available }
    }
}
