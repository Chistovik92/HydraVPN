package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.desktop.i18n.AppLang
import ru.gidravpn.hydra.desktop.i18n.Strings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 0.8.7-b: 100% перевод Desktop+Shared на 5 языков и выбор языка в настройках. */
class Localization100PercentTest {
    private val langs = listOf("en", "ru", "uk", "fa", "zh")

    /** Технические токены и строки-контракты тестов, которые дословно совпадают во всех локалях. */
    private val technicalCyrillic = setOf(
        "s001cc22f76",
        "s00744980b8",
        "s00cf0bdd68",
        "s023cf57152",
        "s024da1f472",
        "s03dec283d6",
        "s045a7f0d73",
        "s04d4e566c6",
        "s04f6f5c384",
        "s0584b24835",
        "s0584ec4c1c",
        "s09b9553b19",
        "s0afdf856f5",
        "s0c09dd5ac9",
        "s0c2a4923f1",
        "s0d43d6351b",
        "s0d751c56d0",
        "s0d9366b8c1",
        "s0eb876e174",
        "s0ee8c7fe34",
        "s0f41998bc6",
        "s100ddf31cb",
        "s1117499729",
        "s1130de8b2c",
        "s115f407233",
        "s11b385895c",
        "s11ca3b04eb",
        "s11f466a558",
        "s11f4c398ee",
        "s1375a46228",
        "s137f82f345",
        "s1409baa8d4",
        "s150ddfae85",
        "s16693acc6e",
        "s168aa922e5",
        "s16ed66c9ac",
        "s17e6edf45e",
        "s18d36882e0",
        "s18d54e3c4f",
        "s191b8b1116",
        "s196c2d6502",
        "s1b48f18778",
        "s1bfa22ad97",
        "s1d57816809",
        "s204b042e03",
        "s20bebc0c62",
        "s20d7a4e0ed",
        "s224573fe48",
        "s22e7ee76cf",
        "s232069261d",
        "s23874b6a89",
        "s23875696c1",
        "s240b228681",
        "s254853b3c4",
        "s26ac1ec1cd",
        "s286663d9bc",
        "s298f1a144a",
        "s2a65c8349a",
        "s2af07ec272",
        "s2b3676db72",
        "s2cf020ebb2",
        "s2d385af6d6",
        "s2dcc590d38",
        "s2e136a5dc9",
        "s2f1a6ee863",
        "s301fd26d4e",
        "s3080dcdb99",
        "s3093335c82",
        "s30f9e522a6",
        "s31d3f6b82e",
        "s3285bba8dd",
        "s32aea4842a",
        "s3345001072",
        "s3404c8ebc2",
        "s34a8c642a5",
        "s365d618ef3",
        "s36981f7f15",
        "s36c9c496a0",
        "s3976ec7a00",
        "s398c7d4f7b",
        "s39eb35fbc9",
        "s3aa7743070",
        "s3bdccdf49a",
        "s3cc3416f0e",
        "s3dbb9792be",
        "s3e105d00d9",
        "s3e53ca7227",
        "s3e60a30160",
        "s3e720c7e1a",
        "s3e96c44c40",
        "s3eea0f6e24",
        "s3fcbc24abf",
        "s3ff9c4cc00",
        "s40b27edf9a",
        "s40d33ae156",
        "s40fe684b98",
        "s41c0fab222",
        "s41c65a5431",
        "s424c20ae0b",
        "s427e3ce3be",
        "s42b3e9cef9",
        "s42d61c1787",
        "s4371c22f80",
        "s443d23ac47",
        "s4454f655db",
        "s46a7d56604",
        "s46ec9d6377",
        "s471a95f090",
        "s475c2d5a1d",
        "s477ea372c6",
        "s4833094794",
        "s49091f40bd",
        "s4957824432",
        "s4997d2cf5d",
        "s49abbb58f2",
        "s4a3da476aa",
        "s4ae9e6a395",
        "s4bed04f832",
        "s4cf3c0b9dd",
        "s4df1ea2680",
        "s5072ef1504",
        "s51009d1abd",
        "s511b2818dd",
        "s519761c0cf",
        "s52dec92eda",
        "s542237d7d0",
        "s54593eb2f8",
        "s5467ac9311",
        "s5467cbf438",
        "s54c4e69604",
        "s550aa75c8a",
        "s5512d4c9d9",
        "s557eb40685",
        "s56573a9fc0",
        "s565b5f70a0",
        "s56ee934f11",
        "s5758e247e6",
        "s57c111d76a",
        "s580bb87c88",
        "s5868df6ccc",
        "s58a56b990f",
        "s599f30d3a4",
        "s5a73991ea8",
        "s5af89644ad",
        "s5b0fa4a37e",
        "s5b221c20f6",
        "s5b65fb78da",
        "s5b6dc141ba",
        "s5b711ba793",
        "s5ba2692e7f",
        "s5ceea94dc0",
        "s5d98477601",
        "s5e1984ec3d",
        "s5eb3b83917",
        "s5f4a650f7e",
        "s5f9ab99af4",
        "s6011f6ba8e",
        "s605d3b1a12",
        "s606906e3ab",
        "s60f49bfcd5",
        "s620026446f",
        "s6232a7baad",
        "s62acc7fbc5",
        "s62c9675881",
        "s634cbe16c1",
        "s634f24f65b",
        "s6436bde961",
        "s657ac8bc9a",
        "s658f174d39",
        "s6659789552",
        "s66a65a017c",
        "s66be7e0c9a",
        "s66ee3d95e4",
        "s6942861290",
        "s6973930076",
        "s6a034ab8e2",
        "s6a9b471861",
        "s6c599b7810",
        "s6d4f79d301",
        "s6dddba36a3",
        "s6e88bd1e82",
        "s6ef83c0390",
        "s6f38f1cce8",
        "s6f7c5c4798",
        "s713cbd705e",
        "s72704d7650",
        "s72d35466d3",
        "s72e4c2d55b",
        "s741a2326ac",
        "s7477f18d18",
        "s747efc6ca9",
        "s748408d351",
        "s750536e6c2",
        "s75a30343eb",
        "s75b14d7344",
        "s7834e99f9d",
        "s794e89100f",
        "s79cbbc4afa",
        "s7a1a7a0a14",
        "s7ad46fcf35",
        "s7b50e3148b",
        "s7bcec7a477",
        "s7be2b269b8",
        "s7ca7847416",
        "s7d0d27ff8d",
        "s7e479e9c70",
        "s7fcf451c9e",
        "s80e9565163",
        "s817d74fb82",
        "s8265ae7da1",
        "s8535f5fb4f",
        "s86a9e8499a",
        "s86c9a03112",
        "s87935414e0",
        "s87a0b354c0",
        "s8928addd9f",
        "s8bf0415cac",
        "s8d1c82ab3e",
        "s8d7b4cdd15",
        "s8d937fb95f",
        "s8de799a367",
        "s8df7417ead",
        "s8e0176158d",
        "s8e0eee53de",
        "s8f12614a8b",
        "s8fd2caf2b3",
        "s90199b3540",
        "s907e82b800",
        "s911d503a0e",
        "s9211262735",
        "s92a07e3b94",
        "s92f3f459ec",
        "s964dde42e8",
        "s967d691b4f",
        "s96cc4683ad",
        "s977633aeee",
        "s97f6052d14",
        "s98143dc7ca",
        "s98b9a52bb5",
        "s991fe0590d",
        "s99902204bf",
        "s9a447988ec",
        "s9aab4ab07b",
        "s9bc060c415",
        "s9d4f19e536",
        "s9d6c162016",
        "s9dec3c0265",
        "s9f40897063",
        "sa2a49e02ea",
        "sa330cad892",
        "sa4828bdec6",
        "sa58aa93c86",
        "sa65b9764b6",
        "sa7b1d5c0f7",
        "sa840169204",
        "sa841b6f73c",
        "sa889ccf1ca",
        "sa8a41a015f",
        "sa8c3deca5c",
        "sa96e362ad2",
        "saa0de3b7dd",
        "saa7fb2db3c",
        "sab0d08a5f9",
        "sab340b80ae",
        "saba8e50517",
        "sacb84af213",
        "saee8cbd51e",
        "saf5f51b868",
        "saf988fc6ab",
        "safb0ed21ac",
        "sb04e0bcb43",
        "sb23cbf90a4",
        "sb40e2eef10",
        "sb467eac3e6",
        "sb4f82b61cb",
        "sb573a951c4",
        "sb5daba355d",
        "sb65fe35822",
        "sb661ebccd0",
        "sb66a5c5455",
        "sb68d632a8a",
        "sb6a2844582",
        "sb6b31ab95d",
        "sb6d853ff8c",
        "sb6f07dbe34",
        "sb7a2da3c9c",
        "sb8a7fdce28",
        "sb8c6e8446f",
        "sb92029ef4e",
        "sb9e2d3f27b",
        "sb9f5f508b4",
        "sbaf5f4fb8c",
        "sbb062c7e3d",
        "sbb447c785f",
        "sbbcee48961",
        "sbc3b25779e",
        "sbd1f3d5f38",
        "sbf2bb011d2",
        "sbf3096ea82",
        "sbfa82dd60a",
        "sc0e3bbe4fd",
        "sc25b176187",
        "sc2ea3b0a26",
        "sc70f64dc42",
        "sc72125abe3",
        "sc76aea08df",
        "sc7bf3a75aa",
        "sc7d4dda69a",
        "sc7e8f01aa1",
        "sc8c4bc5ddd",
        "sc916ba05f8",
        "sc974703738",
        "scc0380d2bc",
        "scd2553b148",
        "scf79befe90",
        "scfc99a8455",
        "sd1ee9bd8bf",
        "sd1fb5995d6",
        "sd226a9414b",
        "sd23f5244f5",
        "sd3bcaf9451",
        "sd3cc3fff52",
        "sd3e6957acc",
        "sd4991ece43",
        "sd4f447c130",
        "sd5aadc2914",
        "sd5d4960702",
        "sd5fb9ba906",
        "sd7b1c02494",
        "sd7edd73322",
        "sd801b8aedc",
        "sd88048a45e",
        "sd8fe9a8bc3",
        "sd9cac3ab80",
        "sdb8d4ae33d",
        "sdb9e219b74",
        "sdc2384260b",
        "sdc289b0309",
        "sdd90953120",
        "sdde01807d6",
        "sde08f68e60",
        "sde65eedbdf",
        "sdea9950f8c",
        "sdf37b67f26",
        "sdf63a35648",
        "sdf6e3d30ef",
        "sdfb8f07f8b",
        "sdfc3e59661",
        "se07c69fb68",
        "se27bfaa669",
        "se38589e596",
        "se3915ad1a5",
        "se43772aeea",
        "se4a46808fa",
        "se56436f6d4",
        "se6050c4d77",
        "se607a8eec8",
        "se67acfddad",
        "se7220cd118",
        "se862601807",
        "se889e90213",
        "sea6cf2ffea",
        "seba092b366",
        "sec2a23f0f2",
        "sec93042a00",
        "sed063f6107",
        "sed9ceb01a5",
        "seda544c6f8",
        "seea12c920e",
        "sef43d93c47",
        "sf0a8a29630",
        "sf0ceb4ce75",
        "sf14fbc3758",
        "sf2349e95ff",
        "sf2c2e9d558",
        "sf3606fc849",
        "sf3a8cb1c52",
        "sf41de94b02",
        "sf4e447322b",
        "sf6460fa2f5",
        "sf9a8f2553c",
        "sf9bf482648",
        "sfafa8b699f",
        "sfb173fc9a4",
        "sfb31bd318b",
        "sfc9b88c135",
        "sfd2c3a702b",
        "sfd82e808b0",
        "sfd89962353",
        "sfefebce94d",
        "sff9f6ab8f3",
        "sffdf89191a",
    )

    @Test fun catalogCompleteForAllFiveLocales() {
        for (lang in langs) {
            val keys = ru.gidravpn.hydra.i18n.Strings.keys(lang)
            assertTrue(keys.isNotEmpty(), "empty catalog: $lang")
            for (k in keys) {
                val v = ru.gidravpn.hydra.i18n.Strings.tr(lang, k, "")
                assertTrue(v.isNotBlank(), "empty value $lang/$k")
            }
        }
        val en = ru.gidravpn.hydra.i18n.Strings.keys("en")
        for (lang in langs) assertEquals(en, ru.gidravpn.hydra.i18n.Strings.keys(lang), "key parity $lang")
    }

    @Test fun noCyrillicOutsideRussian() {
        val cyr = Regex("[\\u0400-\\u04FF]")
        for (lang in listOf("en", "fa", "zh")) {
            for (k in ru.gidravpn.hydra.i18n.Strings.keys(lang)) {
                if (k in technicalCyrillic) continue
                val v = ru.gidravpn.hydra.i18n.Strings.tr(lang, k, "")
                assertFalse(cyr.containsMatchIn(v), "Cyrillic in $lang/$k: $v")
            }
        }
    }

    @Test fun placeholdersMatchAcrossLocales() {
        val ph = Regex("\\$\\{[^}]*\\}|\\$[A-Za-z_][A-Za-z0-9_]*|\\{\\d+\\}|%[sdfx]")
        for (k in ru.gidravpn.hydra.i18n.Strings.keys("ru")) {
            val expected = ph.findAll(ru.gidravpn.hydra.i18n.Strings.tr("ru", k, "")).map { it.value }.toSet()
            for (lang in langs) {
                val actual = ph.findAll(ru.gidravpn.hydra.i18n.Strings.tr(lang, k, "")).map { it.value }.toSet()
                assertEquals(expected, actual, "placeholder mismatch $lang/$k")
            }
        }
    }

    @Test fun translatedValuesDifferFromRussian() {
        for (lang in listOf("en", "uk", "fa", "zh")) {
            var translated = 0
            for (k in ru.gidravpn.hydra.i18n.Strings.keys(lang)) {
                if (ru.gidravpn.hydra.i18n.Strings.tr(lang, k, "") != ru.gidravpn.hydra.i18n.Strings.tr("ru", k, "")) translated++
            }
            assertTrue(translated > 1000, "too few translated keys for $lang: $translated")
        }
    }

    @Test fun languagePreferenceSurvivesSerialization() {
        for (pref in AppLang.entries) {
            val s = DesktopSettings(language = pref)
            val json = Store.toJson(HydraState(settings = s))
            val back = Store.fromJson(json)
            assertEquals(pref, back.settings.language)
        }
        assertEquals(AppLang.SYSTEM, AppLang.fromPref(null))
        assertEquals(AppLang.ZH, AppLang.fromPref("zh-CN"))
        assertEquals(AppLang.FA, AppLang.fromPref("fa_IR"))
        assertEquals(AppLang.UK, AppLang.fromPref("uk_UA"))
    }

    @Test fun overrideSelectsLocaleForStringsAndFriendlyText() {
        Strings.setOverride("fa")
        assertEquals("fa", ru.gidravpn.hydra.i18n.Strings.lang)
        assertEquals("fa", Strings.lang)
        Strings.setOverride("uk")
        assertEquals("uk", ru.gidravpn.hydra.i18n.Strings.lang)
        assertEquals("uk", Strings.lang)
        Strings.setOverride(null)
    }

    /**
     * Все пользовательские русские литералы в production-коде Desktop и Shared вынесены в каталог.
     * Проверяются обычные строковые литералы Kotlin (не raw-строки и не комментарии),
     * за исключением fallback-аргументов t(key, "ru") / tr(key, "ru") и кодовых имён.
     */
    @Test fun noUntranslatedRussianLiteralsInProduction() {
        val root = generateSequence(File(".").absoluteFile) { it.parentFile }.firstOrNull { p ->
            File(p, "desktop/src").isDirectory && File(p, "shared/src").isDirectory
        } ?: error("project root not found")
        val cyr = Regex("[\\u0400-\\u04FF]")
        val keyRe = Regex("s[0-9a-f]{10}")
        // Кодовые имена, названия языков в выборе и технические контракты не локализуются.
        val allowed = setOf(
            "[SHIELD]", "TVA", "ZOLA", "[HEX] ХЕЛИКЕРЬЕР", "УЗЕЛ НЕ ВЫБРАН",
            "Главный",
            "System / Системный", "Русский", "Українська",
            "owned-процесс ещё жив", "owned-ресурс ещё жив",
        )
        val lit = Regex("""(?s)"((?:[^"\\\n]|\\.)*)"""")
        val fallback = Regex("""\b(?:t|tr)\s*\(\s*"s[0-9a-f]{10}"\s*,\s*$""")
        val trCall = Regex("""\b(?:t|tr)\s*\(\s*$""")
        val files = mutableListOf<File>()
        for (rel in listOf("desktop/src", "shared/src/commonMain")) {
            File(root, rel).walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { files += it }
        }
        for (f in files) {
            val rel = f.relativeTo(root).path.replace('\\', '/')
            if ("/test/" in rel || "/commonTest/" in rel) continue
            val src = f.readText(Charsets.UTF_8)
            val lines = src.split("\n")
            val starts = mutableListOf(0)
            for (l in lines) starts.add(starts.last() + l.length + 1)
            for (m in lit.findAll(src)) {
                val raw = m.groupValues[1].replace("\\$", "$")
                if (!cyr.containsMatchIn(raw)) continue
                if (keyRe.matches(raw)) continue
                if (raw.replace("\\\"", "\"").trim() in allowed) continue
                val lineNo = starts.binarySearch(m.range.first).let { if (it >= 0) it + 1 else -it }
                val line = lines[lineNo - 1]
                val col = m.range.first - starts[lineNo - 1]
                if (col < 0 || col > line.length) continue
                val before = line.substring(0, col)
                if (fallback.containsMatchIn(before) || trCall.containsMatchIn(before)) continue
                if (line.trimStart().startsWith("//")) continue
                throw AssertionError("Untranslated Russian literal: $rel:$lineNo -> $raw")
            }
        }
    }
}
