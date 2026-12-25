package com.cozooo.dlc_manager.client.screen

import com.sighs.apricityui.init.Document
import com.sighs.apricityui.loader.ClientLoader
import com.sighs.apricityui.loader.Loader
import com.sighs.apricityui.parser.HTML
import com.sighs.apricityui.spi.AuiServices
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.function.Predicate

class DlcUiResources internal constructor(private val page: DlcUiPage, private val resources: Resources) {
    interface Resources {
        fun exists(path: String): Boolean
        fun cachedHtml(path: String): String?
        fun reloadHtml(path: String): Boolean
        fun putHtml(path: String, html: String)
        fun bundledHtml(path: String): String?
        fun resourcePackStyles(): Map<String, String>
        fun warn(message: String)
    }

    private data class Selection(val path: String, val html: String)

    private val candidatePath = ROOT + page.id() + ".html"
    private val fallbackPath = ROOT + page.template() + ".html"
    private val candidateCss = ROOT + page.id() + ".css"
    private val fallbackCss = ROOT + page.template() + ".css"
    private val effectivePath = ROOT + "__dlc_" + page.id() + ".html"
    private var prepared = false
    private var candidateAvailable = false
    private var fallbackAvailable = false
    private var selectedCss = fallbackCss
    private var bundled: String? = null
    private var effectiveHtml: String? = null
    private var packStyles: Map<String, String> = emptyMap()
    private var selected: Selection? = null
    private var rejected: Selection? = null

    constructor(page: DlcUiPage) : this(page, AuiResources())

    fun prepare(): String {
        ensureBundled()
        candidateAvailable = resources.exists(candidatePath)
        fallbackAvailable = if (candidatePath == fallbackPath) candidateAvailable else resources.exists(fallbackPath)
        if (candidateAvailable) ensureCached(candidatePath)
        if (fallbackAvailable && candidatePath != fallbackPath) ensureCached(fallbackPath)
        selectedCss = if (resources.exists(candidateCss)) candidateCss else fallbackCss
        packStyles = resources.resourcePackStyles().toMap()
        prepared = true
        updateTemplate()
        return effectivePath
    }

    fun refresh(): Boolean {
        if (!prepared) return false
        if (selected == selectTemplate() && effectiveHtml == resources.cachedHtml(effectivePath)) return false
        return updateTemplate()
    }

    fun isValid(document: Document?): Boolean {
        if (document == null || document.body == null) {
            resources.warn("DLC UI page ${page.id()} has no document body (template $effectivePath)")
            return false
        }
        return validateIds { id -> document.getElementById(id) != null }
    }

    fun hasRequiredIds(containsId: Predicate<String>): Boolean = validateIds(containsId::test)

    private fun validateIds(containsId: (String) -> Boolean): Boolean {
        val missing = (if (page.template() == "manager") MANAGER_IDS else PAGE_IDS).filterNot(containsId)
        if (missing.isEmpty()) return true
        resources.warn("DLC UI page ${page.id()} template ${selected?.path ?: candidatePath} is missing required IDs: ${missing.joinToString(", ")}")
        return false
    }

    fun useDefault() {
        if (!prepared) prepare()
        rejected = selected
        resources.warn("DLC UI page ${page.id()} is using bundled fallback $fallbackPath")
        register(materializePackStyles(appendStylesheet(bundled!!, selectedCss)))
    }

    private fun ensureBundled() {
        if (bundled != null) return
        bundled = resources.bundledHtml(fallbackPath)
        if (bundled.isNullOrBlank()) {
            val message = "Missing bundled DLC UI template: $fallbackPath"
            resources.warn(message)
            throw IllegalStateException(message)
        }
    }

    private fun ensureCached(path: String) {
        if (resources.cachedHtml(path) == null && !resources.reloadHtml(path)) {
            resources.warn("Unable to load DLC UI template: $path")
        }
        val html = resources.cachedHtml(path)
        if (html != null && html.isBlank()) resources.warn("Empty DLC UI template: $path")
    }

    private fun selectTemplate(): Selection {
        var html = if (candidateAvailable) resources.cachedHtml(candidatePath) else null
        if (!html.isNullOrBlank()) return Selection(candidatePath, html)
        html = if (fallbackAvailable) resources.cachedHtml(fallbackPath) else null
        if (!html.isNullOrBlank()) return Selection(fallbackPath, html)
        return Selection("classpath:$fallbackPath", bundled!!)
    }

    private fun updateTemplate(): Boolean {
        val next = selectTemplate()
        if (rejected != null && rejected != next) rejected = null
        selected = next
        val html = if (rejected == null) next.html else bundled!!
        return register(materializePackStyles(appendStylesheet(html, selectedCss)))
    }

    private fun materializePackStyles(html: String): String {
        if (packStyles.isEmpty()) return html
        var copied = 0
        val result = buildString {
            for (link in LINKS.findAll(maskNonMarkup(html))) {
                val path = stylesheetPath(html.substring(link.range)) ?: continue
                val css = packStyles[path] ?: continue
                append(html, copied, link.range.first)
                append("<style>").append(CLOSE_STYLE.replace(css) { "<\\/style" }).append("</style>")
                copied = link.range.last + 1
            }
            if (copied > 0) append(html, copied, html.length)
        }
        return if (copied == 0) html else result
    }

    private fun stylesheetPath(tag: String): String? {
        val rel = attribute(tag, REL) ?: return null
        if ("stylesheet" !in rel.lowercase().trim().split(WHITESPACE)) return null
        val href = attribute(tag, HREF) ?: return null
        return Loader.resolve(effectivePath, href)
    }

    private fun register(html: String): Boolean {
        if (effectiveHtml == html && resources.cachedHtml(effectivePath) == html) return false
        effectiveHtml = html
        resources.putHtml(effectivePath, html)
        return true
    }

    private fun appendStylesheet(html: String, cssPath: String): String {
        val markup = maskNonMarkup(html)
        val matches = LINKS.findAll(markup)
            .map { it.range }
            .filter { stylesheetPath(html.substring(it)) == cssPath }
            .toList()
        if (matches.isNotEmpty() && cssPath == fallbackCss) return html
        val source = if (matches.isEmpty()) html else buildString(html.length) {
            var pos = 0
            for (range in matches) {
                append(html, pos, range.first)
                pos = range.last + 1
            }
            append(html, pos, html.length)
        }
        val link = "\n    <link rel=\"stylesheet\" href=\"/$cssPath\">\n"
        val masked = if (matches.isEmpty()) markup else maskNonMarkup(source)
        val close = CLOSE_BODY.find(masked) ?: CLOSE_HEAD.find(masked) ?: return source + link
        return source.replaceRange(close.range.first, close.range.first, link)
    }

    private class AuiResources : Resources {
        override fun exists(path: String): Boolean = try {
            ClientLoader.getResourceStream(path).use { it != null }
        } catch (exception: IOException) {
            LOGGER.warn("Unable to inspect DLC UI resource {}", path, exception)
            false
        } catch (exception: RuntimeException) {
            LOGGER.warn("Unable to inspect DLC UI resource {}", path, exception)
            false
        }

        override fun cachedHtml(path: String): String? = HTML.getTemple(path)
        override fun reloadHtml(path: String): Boolean = HTML.reload(path)
        override fun putHtml(path: String, html: String) = HTML.putTemple(path, html)

        override fun resourcePackStyles(): Map<String, String> {
            val index = ClientLoader.listFinalStaticResources()
            if (styleIndex === index) return indexedStyles
            val styles = linkedMapOf<String, String>()
            for (entry in index) {
                val path = entry.path()
                if (entry.layer() != Loader.ResourceLayer.RESOURCE_PACK || !path.endsWith(".css")
                    || !path.startsWith(ROOT) || path.substring(ROOT.length).contains('/')) continue
                try {
                    AuiServices.resources().openResource("apricity/$path").orElse(null).use { stream ->
                        if (stream != null) styles[path] = stream.readBytes().decodeToString()
                    }
                } catch (exception: IOException) {
                    LOGGER.warn("Unable to read DLC UI resource-pack stylesheet {}", path, exception)
                } catch (exception: RuntimeException) {
                    LOGGER.warn("Unable to read DLC UI resource-pack stylesheet {}", path, exception)
                }
            }
            indexedStyles = styles.toMap()
            styleIndex = index
            return indexedStyles
        }

        override fun bundledHtml(path: String): String? = try {
            DlcUiResources::class.java.classLoader.getResourceAsStream(CLASSPATH_ROOT + path).use { stream ->
                stream?.readBytes()?.decodeToString()
            }
        } catch (exception: IOException) {
            LOGGER.warn("Unable to read bundled DLC UI template {}", path, exception)
            null
        }

        override fun warn(message: String) = LOGGER.warn(message)

        companion object {
            private var styleIndex: List<Loader.StaticResourceEntry>? = null
            private var indexedStyles: Map<String, String> = emptyMap()
        }
    }

    companion object {
        private const val ROOT = "dlc_manager/ui/"
        private const val CLASSPATH_ROOT = "assets/apricityui/apricity/"
        private val LOGGER = LoggerFactory.getLogger(DlcUiResources::class.java)
        private val LINKS = Regex("""(?is)<link\b[^>]*>""")
        private val NON_MARKUP = Regex("""(?is)<!--.*?-->|<(script|style)\b[^>]*>.*?</\1\s*>""")
        private val CLOSE_HEAD = Regex("""(?i)</head\s*>""")
        private val CLOSE_BODY = Regex("""(?i)</body\s*>""")
        private val CLOSE_STYLE = Regex("(?i)</style")
        private val WHITESPACE = Regex("""\s+""")
        private val REL = attributePattern("rel")
        private val HREF = attributePattern("href")
        private val PAGE_IDS = listOf(
            "page-back", "page-title", "page-toolbar", "page-content",
            "page-leading-actions", "page-status", "page-actions"
        )
        private val MANAGER_IDS = listOf(
            "manager", "manager-sidebar", "sidebar-content", "manager-title", "category-label",
            "manager-filters", "tools-label", "manager-tools", "manager-header", "manager-connection", "manager-header-actions",
            "sidebar-toggle-slot", "manager-search", "search-actions", "manager-summary", "batch-actions",
            "manager-context", "manager-list", "manager-mode", "pending-status", "manager-actions"
        )

        private fun attributePattern(name: String) =
            Regex("""(?is)(?<![\w-])$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""")

        private fun attribute(tag: String, pattern: Regex): String? {
            val groups = pattern.find(tag)?.groups ?: return null
            return (1..3).firstNotNullOfOrNull { groups[it]?.value }
        }

        private fun maskNonMarkup(html: String): String =
            NON_MARKUP.replace(html) { " ".repeat(it.value.length) }
    }
}
