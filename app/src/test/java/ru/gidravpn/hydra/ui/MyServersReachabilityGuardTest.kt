package ru.gidravpn.hydra.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Сторож доступности экрана «Мои серверы» (баг 0.8.7, найден перед выпуском 0.8.7-a).
 *
 * При разделении изданий из общего `HydraRoot` потерялась ветка `if (myServers) MyServersScreen(…)`: иконка ставила
 * флаг, который никто не читал. Экран не открывался ни в одной сборке Hydra Pro, а R8 в release-сборке законно
 * выбрасывал недостижимый модуль панелей целиком — юнит-тесты оставались зелёными, потому что навигацию на экран
 * не проверял никто. Compose-UI-инфраструктуры в модуле нет, поэтому сторож читает исходники (как
 * `ZolaDictionaryGuardTest` на ПК) и требует три вещи:
 *
 * 1. общий `HydraRoot` открывает экран и закрывает его по «Назад»;
 * 2. в каждом издании экран есть с одной и той же сигнатурой — общий код зовёт их одинаково;
 * 3. в Hydra (Lite) это заглушка без действий, и вход в неё закрыт проверкой `HYDRA_PRO`.
 *
 * Содержимое APK при этом дополнительно проверяет `scripts/release.sh` (после R8 имён классов уже нет).
 *
 * Рабочая папка тестов — каталог модуля `app` (Gradle задаёт её для каждого варианта).
 */
class MyServersReachabilityGuardTest {

    private val moduleDir: File = sequenceOf(File("."), File("app"))
        .map { it.canonicalFile }
        .first { File(it, "src/main/java/ru/gidravpn/hydra/ui/HydraRoot.kt").isFile }

    private fun read(rel: String): String = File(moduleDir, rel).readText()

    private val root = "src/main/java/ru/gidravpn/hydra/ui/HydraRoot.kt"
    private val proScreen = "src/pro/java/ru/gidravpn/hydra/ui/screens/MyServersScreen.kt"
    private val liteScreen = "src/lite/java/ru/gidravpn/hydra/ui/screens/MyServersScreen.kt"

    @Test fun sharedRootOpensTheScreenAndClosesItOnBack() {
        val src = read(root)
        val opens = "if (myServers) MyServersScreen(vm, onBack = { myServers = false })"
        assertTrue(
            "HydraRoot должен показывать MyServersScreen, когда myServers = true (ветка потерялась при разделении изданий)",
            opens in src,
        )
        assertFalse("флаг myServers обязан читаться, а не только записываться", "var myServers" !in src)
    }

    @Test fun eachEditionProvidesTheScreenWithTheSameSignature() {
        val signature = Regex("""fun MyServersScreen\(\s*vm:\s*MainViewModel,\s*onBack:\s*\(\)\s*->\s*Unit""")
        for (f in listOf(proScreen, liteScreen)) {
            assertTrue("$f: нет экрана MyServersScreen(vm, onBack)", signature.containsMatchIn(read(f)))
        }
    }

    @Test fun liteEditionOnlyHasANoOpStub() {
        val line = read(liteScreen).lineSequence().first { it.startsWith("fun MyServersScreen(") }
        assertTrue("В Hydra (Lite) экран должен быть заглушкой `= Unit`: $line", line.trimEnd().endsWith("= Unit"))
        assertTrue("В app/src/lite не должно быть кода панелей", "proservers" !in read(liteScreen))
    }

    @Test fun entryIsGatedByEdition() {
        val src = read(root)
        val setFlag = "onMyServers = { if (BuildConfig.HYDRA_PRO) myServers = true }"
        assertTrue("флаг myServers ставится только в Hydra Pro: $setFlag", setFlag in src)
        assertTrue("BuildConfig должен быть импортирован в HydraRoot", "import ru.gidravpn.hydra.BuildConfig" in src)
    }

    @Test fun proScreenIsTheRealOne() {
        val pro = read(proScreen)
        assertTrue("экран Hydra Pro использует модуль панелей", "ru.gidravpn.hydra.proservers" in pro)
        assertEquals("в app/src/pro ровно один экран MyServersScreen", 1, Regex("""^fun MyServersScreen\(""", RegexOption.MULTILINE).findAll(pro).count())
    }
}
