package ru.gidravpn.hydra

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Сторож 100% локалізації Android-ресурсів (вимога власника: «должно быть переведено на 100%»).
// Перевіряє всі файли strings*.xml у main/pro/lite для 5 мов: en, ru, uk, fa, zh-rCN.
// 1. повне покриття ключів; 2. відсутність порожніх значень; 3. паритет плейсхолдерів;
// 4. відсутність російських дублів у values-uk; 5. відсутність російського тексту в fa/zh/base/lite.
// Робоча папка тестів — каталог модуля app (Gradle задає її для кожного варіанта).
class Localization100PercentTest {

    private val moduleDir: File = sequenceOf(File("."), File("app"))
        .map { it.canonicalFile }
        .first { File(it, "src/main/res/values/strings.xml").isFile }

    private val locales = listOf("values", "values-ru", "values-uk", "values-fa", "values-zh-rCN")
    private val stringTag = Regex("""<string\s+name="([^"]+)"([^>]*)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
    private val placeholders = Regex("""%(?:\d+\$)?[sd]""")
    private val cyrillic = Regex("""[\u0400-\u04FF]""")

    /** Дозволені винятки: власні назви мов у перемикачі мови, лор/власні назви. */
    private val russianWhitelist = mapOf(
        "set_language_sub" to setOf("Русский", "Українська"),
        "eng_wdtt_desc" to setOf("ВКонтакте"),
    )

    /** Власні назви, назви протоколів і технічні абревіатури, що не перекладаються. */
    private val properNounKeys = setOf(
        "theme_ambient", "theme_stealth", "theme_amoled", "theme_material_you",
        "zola_console_title", "zola_hail_title", "dpi_g_youtube", "dpi_g_discord",
        "dpi_g_telegram", "dpi_g_cloudflare", "dpi_g_googlevideo", "dpi_g_turkiye",
        "dpi_t_proxy", "icon_hydra_one", "icon_hydra_two", "icon_hydra_three",
        "rt_set_ipv6", "field_uuid", "rule_ip_cidr", "eng_singbox", "eng_xray",
        "eng_awg", "eng_ppp", "eng_olcrtc", "eng_openflux", "slip_engine", "eng_wdtt",
    )

    private data class Entry(val file: String, val attrs: String, val raw: String) {
        val value: String get() = raw
            .replace("\\'", "'")
            .replace("\\\"", "\"")
            .replace("\\n", "\n")
    }

    private fun parse(source: String, locale: String): Map<String, Entry> {
        val dir = File(moduleDir, "src/$source/res/$locale")
        if (!dir.isDirectory) return emptyMap()
        val result = LinkedHashMap<String, Entry>()
        dir.listFiles()?.filter { it.name.startsWith("strings") && it.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                stringTag.findAll(text).forEach { m ->
                    val key = m.groupValues[1]
                    val previous = result[key]
                    assertFalse(
                        "Duplicate key '$key' in $source/$locale (${previous?.file} and ${file.name})",
                        previous != null,
                    )
                    result[key] = Entry(file.name, m.groupValues[2], m.groupValues[3])
                }
            }
        return result
    }

    private fun russianWords(value: String): List<String> {
        val cleaned = russianWhitelist.entries.fold(value) { acc, (_, allowed) ->
            allowed.fold(acc) { s, word -> s.replace(word, "") }
        }
        return cyrillic.findAll(cleaned).map { it.value }.toList()
    }

    @Test fun allDeclaredLocalesHave100PercentKeyCoverage() {
        for (source in listOf("main", "pro", "lite")) {
            val base = parse(source, "values")
            if (base.isEmpty()) continue
            // translatable="false" ключі не потребують перекладів (назви брендів, WDTT тощо).
            val translatable = base.filterValues { !it.attrs.contains("translatable=\"false\"") }.keys.sorted()
            for (locale in locales) {
                val actual = parse(source, locale)
                assertEquals(
                    "$source/$locale must have exactly the same translatable string keys as values",
                    translatable,
                    actual.filterValues { !it.attrs.contains("translatable=\"false\"") }.keys.sorted(),
                )
                actual.forEach { (key, entry) ->
                    val baseEntry = base[key]
                    assertTrue(
                        "$source/$locale '$key' (${entry.file}) must not be empty",
                        entry.value.isNotBlank(),
                    )
                    if (baseEntry != null) assertEquals(
                        "$source/$locale '$key' placeholder mismatch with values",
                        placeholders.findAll(baseEntry.value).map { it.value }.sorted().toList(),
                        placeholders.findAll(entry.value).map { it.value }.sorted().toList(),
                    )
                    if (locale != "values" && key in translatable && key !in properNounKeys && baseEntry != null) {
                        assertFalse(
                            "$source/$locale '$key' (${entry.file}) must be translated, not copied from values",
                            entry.value == baseEntry.value,
                        )
                    }
                }
            }
        }
    }

    @Test fun ukrainianHasNoRussianCopyPasteDuplicates() {
        for (source in listOf("main", "pro")) {
            val en = parse(source, "values")
            val ru = parse(source, "values-ru")
            val uk = parse(source, "values-uk")
            ru.forEach { (key, ruEntry) ->
                val ukEntry = uk[key] ?: return@forEach
                val enValue = en[key]?.value
                // Російські технічні терміни, що збігаються з англійською (VPN, UUID…), не є дублями.
                if (enValue != null && ruEntry.value == enValue) return@forEach
                assertFalse(
                    "$source/values-uk '$key' (${ukEntry.file}) is still Russian: '${ukEntry.value}'",
                    ukEntry.value == ruEntry.value && cyrillic.containsMatchIn(ukEntry.value),
                )
            }
        }
    }

    @Test fun nonRussianLocalesAndBaseHaveNoRussianUiText() {
        for (source in listOf("main", "pro", "lite")) {
            for (locale in listOf("values", "values-fa", "values-zh-rCN")) {
                parse(source, locale).forEach { (key, entry) ->
                    val words = russianWords(entry.value)
                    assertTrue(
                        "$source/$locale '$key' (${entry.file}) contains Russian text: ${words.joinToString()}",
                        words.isEmpty(),
                    )
                }
            }
        }
    }
}
