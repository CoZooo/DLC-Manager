import groovy.json.JsonOutput
import java.util.Properties

val managerDir = requireNotNull(buildscript.sourceFile).parentFile.parentFile
val catalog = "src/main/i18n"
val desktop = project.name == "dlc-desktop-manager"

tasks.register("mergeLanguages") {
    val locales = listOf("en_US", "zh_CN")
    val shared = locales.associateWith { managerDir.resolve("$catalog/messages_$it.properties") }
    val local = if (desktop) locales.associateWith { file("$catalog/desktop_$it.properties") } else emptyMap()
    val outputDir = layout.buildDirectory.dir("generated/resources/lang")
    inputs.files(shared.values, local.values)
    outputs.dir(outputDir)

    doLast {
        fun readBundle(files: Map<String, File>): Map<String, Map<String, String>> {
            val bundle = files.mapValues { (_, file) ->
                val translations = linkedMapOf<String, String>()
                val properties = object : Properties() {
                    override fun put(key: Any, value: Any): Any? {
                        check(translations.put(key as String, value as String) == null) { "$file: 重复的语言键 $key" }
                        return null
                    }
                }
                file.reader(Charsets.UTF_8).use(properties::load)
                translations
            }
            val keys = bundle.values.flatMap { it.keys }.toSet()
            bundle.forEach { (locale, entries) ->
                check(entries.keys == keys) { "${files[locale]}: 缺少语言键 ${keys - entries.keys}" }
            }
            return bundle
        }

        val main = readBundle(shared)
        val translations = readBundle(local)
        val dir = outputDir.get().asFile.apply { mkdirs() }
        for ((locale, messages) in main) {
            val merged = translations[locale]?.let { it + messages.filterKeys { key -> key.startsWith("dlc_manager.bootstrap.") } }
                ?: messages
            dir.resolve("${locale.lowercase()}.json").writeText(JsonOutput.toJson(merged) + "\n")
        }
    }
}
