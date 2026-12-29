package ru.gidravpn.hydra.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Сторож единого словаря кодовых имён ZOLA (указание владельца 29.12.2026: «слей все словари в один»).
 *
 * До 0.8.7 словарей было два — `ZolaLore` для главной/шапки/карточки и `LoreCodenames` для терминала `/status` —
 * и один и тот же узел назывался по-разному в разных местах. Этот тест не даёт второму словарю вернуться: он ищет
 * по **содержимому** исходников все файлы, где перечислены сразу несколько слов словаря строками в кавычках
 * (список имён, а не одиночное упоминание), и требует, чтобы таких файлов было ровно два — сам словарь
 * в `ZolaLore.kt` и его зеркало в `ZolaLore.swift`, по одному на язык. Счёт по тексту, а не по именам констант:
 * константу легко переименовать, а список слов спрятать нельзя. Тестовые исходники не проверяются — там имена
 * перечисляют законно (эталоны и векторы).
 *
 * Рабочая папка тестов — каталог модуля `desktop`; корень репозитория — на уровень выше.
 */
class ZolaDictionaryGuardTest {
    private val root: File = File("..").canonicalFile

    /** Единственные файлы, где словарь узлов перечислен списком: Kotlin и его зеркало Swift. */
    private val dictionaryFiles = listOf(
        "ios/Packages/HydraKit/Sources/HydraKit/ZolaLore.swift",
        "shared/src/commonMain/kotlin/ru/gidravpn/hydra/data/model/ZolaLore.kt",
    )

    /** Слова словаря узлов в порядке словаря. */
    private val dictionaryWords = listOf(
        "TESSERACT-GATE", "SECTOR-LEHIGH-NL", "BUNKER-KRAUS-DE", "SIBERIA-BASE-FI", "CAMP-LEHIGH-NJ", "OUTPOST-616",
    )

    /** Каталоги исходников всех платформ, где может появиться словарь. */
    private val sourceDirs = listOf(
        "shared/src/commonMain", "shared/src/androidMain", "shared/src/desktopMain",
        "desktop/src/main", "desktop/src/desktopMain",
        "app/src/main",
        "ios/Packages/HydraKit/Sources",
    )

    private fun sourceFiles(): List<File> = sourceDirs
        .flatMap { dir -> File(root, dir).takeIf { it.exists() }?.walkTopDown()?.toList().orEmpty() }
        .filter { it.isFile && it.extension in setOf("kt", "swift", "kts") }

    /** Файлы, где в кавычках встречаются не меньше [minHits] разных слов словаря → какие именно слова. */
    private fun filesListingDictionaryWords(minHits: Int): Map<String, List<String>> = sourceFiles()
        .mapNotNull { f ->
            val text = f.readText()
            val hits = dictionaryWords.filter { "\"$it\"" in text }
            if (hits.size >= minHits) f.relativeTo(root).invariantSeparatorsPath to hits else null
        }
        .toMap().toSortedMap()

    /** Второй словарь — это список из нескольких имён: он обязан перечислить хотя бы два слова словаря. */
    @Test fun exactlyOneNodeDictionaryPerLanguage() {
        assertEquals(
            dictionaryFiles,
            filesListingDictionaryWords(minHits = 2).keys.toList(),
            "найден второй словарь кодовых имён: список имён должен жить только в ZolaLore.kt и его зеркале ZolaLore.swift; " +
                "в остальных местах — ZolaLore.codeNameOf / CODENAMES",
        )
    }

    /** Сам словарь полный и в одинаковом порядке в обоих языках. */
    @Test fun bothDictionariesListEveryWordInTheSameOrder() {
        val lists = filesListingDictionaryWords(minHits = 2)
        for (file in dictionaryFiles) assertEquals(dictionaryWords, lists[file], "словарь неполный или в другом порядке: $file")
    }

    /** Ничего не пропустили: корень найден, исходники читаются, оба словаря — в области проверки. */
    @Test fun scanCoversEveryPlatform() {
        assertTrue(File(root, "shared/src/commonMain/kotlin/ru/gidravpn/hydra/data/model/ZolaLore.kt").isFile, "корень репозитория не найден: $root")
        val files = sourceFiles().map { it.relativeTo(root).invariantSeparatorsPath }
        assertTrue(files.size > 50, "исходники не найдены: ${files.size} файлов")
        for (f in dictionaryFiles) assertTrue(f in files, "файл словаря вне области проверки: $f")
        for (d in listOf("app/src/main", "ios/Packages/HydraKit/Sources", "desktop/src/main")) {
            assertTrue(files.any { it.startsWith(d) }, "каталог не просканирован: $d")
        }
    }
}
