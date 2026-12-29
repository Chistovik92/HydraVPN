package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.HailHydra
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.model.ZolaConsole
import ru.gidravpn.hydra.data.model.ZolaLore
import ru.gidravpn.hydra.data.model.ZolaPalette
import ru.gidravpn.hydra.data.routing.withVia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZolaLoreTest {
    private fun server(id: Long, address: String, port: Int = 443, protocolId: String = "vless", uuid: String = "u-$id") =
        ServerProfile(id = id, name = "Server $id", protocolId = protocolId, address = address, port = port, uuidOrPassword = uuid)

    @Test
    fun codeNamesAreThePlannedOnes() {
        assertEquals(
            listOf("TESSERACT-GATE", "SECTOR-LEHIGH-NL", "BUNKER-KRAUS-DE", "SIBERIA-BASE-FI", "CAMP-LEHIGH-NJ", "OUTPOST-616"),
            ZolaLore.CODENAMES,
        )
        assertEquals(ZolaLore.CODENAMES.size, ZolaLore.CODENAMES.toSet().size, "имена не повторяются")
    }

    @Test
    fun noServerIsOutpost616() {
        assertEquals("OUTPOST-616", ZolaLore.codeNameOf(null))
        assertEquals("OUTPOST-616", ZolaLore.codeNameOfKey(""))
    }

    @Test
    fun codeNameIsStableAcrossRelaunchAndImport() {
        val first = ZolaLore.codeNameOf(server(1, "node.example.com"))
        assertEquals(first, ZolaLore.codeNameOf(server(99, "node.example.com", uuid = "u-1")), "другой id после импорта — то же имя")
        assertEquals(first, ZolaLore.codeNameOf(server(1, " NODE.example.com ")), "регистр и пробелы не меняют имя")
        assertNotEquals(first, ZolaLore.codeNameOf(server(1, "other.example.com")), "другой адрес — другое имя")
        assertTrue(first in ZolaLore.CODENAMES)
    }

    @Test
    fun differentServersSpreadAcrossCodeNames() {
        val names = (1..40).map { ZolaLore.codeNameOf(server(it.toLong(), "node$it.example.com")) }
        assertTrue(names.toSet().size >= 3, "names: ${names.toSet()}")
    }

    /**
     * Общие векторы с Swift (`ZolaLoreTests.testParityVectors`): те же серверы — те же имена на Kotlin и Swift.
     * Ожидаемые значения сведены по формуле `hash(MarvelTimeline.keyOf) % 6`; вектор покрывает все шесть имён.
     */
    @Test
    fun parityVectors() {
        assertEquals("CAMP-LEHIGH-NJ", ZolaLore.codeNameOf(server(1, "node1.example.com")))
        assertEquals("TESSERACT-GATE", ZolaLore.codeNameOf(server(2, "node2.example.com")))
        assertEquals("SECTOR-LEHIGH-NL", ZolaLore.codeNameOf(server(3, "exit.example.com")))
        assertEquals("SIBERIA-BASE-FI", ZolaLore.codeNameOf(server(4, "relay.example.com")))
        assertEquals("SECTOR-LEHIGH-NL", ZolaLore.codeNameOf(server(5, "entry.example.com")))
        assertEquals("SECTOR-LEHIGH-NL", ZolaLore.codeNameOf(server(6, "edge.example.com")))
        assertEquals("BUNKER-KRAUS-DE", ZolaLore.codeNameOf(server(7, "gw.amsterdam.nl")))
        assertEquals("OUTPOST-616", ZolaLore.codeNameOf(server(8, "tokyo-01.hydra.test")))
        // Ключ — весь `keyOf`: протокол, порт и учётные данные меняют имя, регистр и пробелы — нет.
        assertEquals("SECTOR-LEHIGH-NL", ZolaLore.codeNameOf(server(1, "node1.example.com", protocolId = "trojan")))
        assertEquals("OUTPOST-616", ZolaLore.codeNameOf(server(1, "node1.example.com", port = 80)))
        assertEquals("SIBERIA-BASE-FI", ZolaLore.codeNameOf(server(1, "node1.example.com", uuid = "other")))
        assertEquals("CAMP-LEHIGH-NJ", ZolaLore.codeNameOf(server(1, "  NODE1.Example.COM ", uuid = " u-1 ")))
    }

    /** Вход «имя выбранного узла или null» — то же имя, что [ZolaLore.codeNameOf]; без узла — честный `null`. */
    @Test
    fun nodeNameIsNullWithoutNodeAndOtherwiseMatchesCodeNameOf() {
        assertNull(ZolaLore.codeNameOfNode(null))
        val s = server(3, "exit.example.com")
        assertEquals(ZolaLore.codeNameOf(s), ZolaLore.codeNameOfNode(s))
        assertEquals("SECTOR-LEHIGH-NL", ZolaLore.codeNameOfNode(s))
    }

    /** Имена расширенного канона (§3.3) — не словарь узлов: ни одно не выдаётся как имя узла. */
    @Test
    fun canonTermsAreNotNodeNames() {
        assertEquals(listOf("HELICARRIER", "TRISKELION", "QUADJET-CHANNEL", "SECTOR-LEHIGH"), ZolaLore.CANON_TERMS)
        for (term in ZolaLore.CANON_TERMS) assertFalse(term in ZolaLore.CODENAMES, "canon term leaked into node names: $term")
    }

    @Test
    fun secondHeadIsNoneWithoutChain() {
        val a = server(1, "a.example.com")
        val b = server(2, "b.example.com")
        assertEquals(ZolaLore.SecondHead.NONE, ZolaLore.secondHeadOf(a, listOf(a, b)))
        assertEquals(ZolaLore.SecondHead.NONE, ZolaLore.secondHeadOf(null, listOf(a, b)))
        assertFalse(ZolaLore.secondHeadOf(a, listOf(a, b)).exists)
    }

    @Test
    fun secondHeadIsTheRealChainNode() {
        val exit = withVia(server(3, "exit.example.com"), "node-2")
        val relay = withVia(server(2, "relay.example.com"), "node-1")
        val entry = server(1, "entry.example.com")
        val all = listOf(exit, relay, entry)
        val head = ZolaLore.secondHeadOf(exit, all)
        assertTrue(head.exists)
        assertEquals(2L, head.node?.id)
        assertEquals(2, head.chainDepth)
        assertEquals("node-2", ZolaLore.viaLabelOf(exit))
        assertNull(ZolaLore.viaLabelOf(entry))
    }

    @Test
    fun chainToMissingNodeIsHonestlyNoBackup() {
        val orphan = withVia(server(1, "a.example.com"), "node-7")
        assertEquals(ZolaLore.SecondHead.NONE, ZolaLore.secondHeadOf(orphan, listOf(orphan)), "узел цепочки удалён — резерва нет")
    }

}

class ZolaConsoleTest {
    @Test
    fun stateEventIsTvaMonitorWithRealState() {
        val lines = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.State("CONNECTED", "node1"))
        assertEquals(listOf(ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "STATUS → CONNECTED · node1")), lines)
        val noServer = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.State("DISCONNECTED", null))
        assertEquals("STATUS → DISCONNECTED", noServer.single().text)
    }

    @Test
    fun logEventIsQuotedVerbatimAndGetsInsightWhenImportant() {
        val plain = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Log("[12:00:00] inbound/tun: started"))
        assertEquals(1, plain.size)
        assertEquals(ZolaConsole.Tag.ZOLA_AI, plain[0].tag)
        assertEquals("[12:00:00] inbound/tun: started", plain[0].text, "строка журнала приводится дословно")
    }

    @Test
    fun killSwitchLogProducesInsight() {
        val lines = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Log("Kill Switch: трафик заблокирован"))
        assertEquals(2, lines.size)
        assertEquals(ZolaConsole.Tag.INSIGHT, lines[1].tag)
        assertTrue(lines[1].text.startsWith("kill switch"), lines[1].text)
        assertNotNull(ZolaConsole.insightOf("Туннель разорван: сеть недоступна"))
        assertNotNull(ZolaConsole.insightOf("Переподключение не удалось: попытки исчерпаны"))
        assertNull(ZolaConsole.insightOf("inbound/tun: started"))
    }

    @Test
    fun emptyLogLineIsIgnored() {
        assertEquals(emptyList(), ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Log("   ")))
    }

    @Test
    fun serversAndSelectedEvents() {
        assertEquals("REGISTRY · 3 node(s)", ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Servers(3)).single().text)
        assertEquals("SELECT · exit", ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Selected("exit")).single().text)
        assertEquals("SELECT · —", ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Selected(null)).single().text)
    }

    @Test
    fun tapeIsBounded() {
        var lines = emptyList<ZolaConsole.Line>()
        repeat(ZolaConsole.MAX_LINES + 10) { lines = ZolaConsole.reduce(lines, ZolaConsole.Event.Log("line $it")) }
        assertEquals(ZolaConsole.MAX_LINES, lines.size)
        assertEquals("line ${ZolaConsole.MAX_LINES + 9}", lines.last().text, "остаются самые свежие")
    }

    @Test
    fun tagsAreLabelled() {
        assertEquals("[TVA-MONITOR]", ZolaConsole.label(ZolaConsole.Tag.TVA_MONITOR))
        assertEquals("[ZOLA-AI]", ZolaConsole.label(ZolaConsole.Tag.ZOLA_AI))
        assertEquals("[INSIGHT]", ZolaConsole.label(ZolaConsole.Tag.INSIGHT))
    }

    @Test
    fun reduceIsPure() {
        val a = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.State("CONNECTED", null))
        val b = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.State("CONNECTED", null))
        assertEquals(a, b)
    }
}

class HailHydraTest {
    private fun taps(s: HailHydra.State, n: Int, killSwitchOn: Boolean = false): HailHydra.State {
        var cur = s
        repeat(n) { cur = HailHydra.reduce(cur, HailHydra.Action.Tap(killSwitchOn)).state }
        return cur
    }

    @Test
    fun fiveTapsOpenDialogButNeverTouchKillSwitch() {
        val s = taps(HailHydra.State(), 5)
        assertTrue(s.crimson, "багровый режим включается сразу — это оформление")
        assertEquals(HailHydra.Dialog.ASK_ENABLE, s.dialog)
        assertFalse(s.paranoiaOwned)
    }

    @Test
    fun fourTapsDoNothing() {
        val s = taps(HailHydra.State(), 4)
        assertFalse(s.crimson)
        assertEquals(HailHydra.Dialog.NONE, s.dialog)
    }

    @Test
    fun decliningKeepsCrimsonAndLeavesProtectionAlone() {
        val asked = taps(HailHydra.State(), 5)
        val t = HailHydra.reduce(asked, HailHydra.Action.Decline)
        assertTrue(t.state.crimson)
        assertEquals(HailHydra.Effect.None, t.effect)
        assertEquals(HailHydra.Dialog.NONE, t.state.dialog)
        assertFalse(t.state.paranoiaOwned)
    }

    @Test
    fun confirmingEnablesKillSwitchExplicitly() {
        val asked = taps(HailHydra.State(), 5)
        val t = HailHydra.reduce(asked, HailHydra.Action.Confirm)
        assertEquals(HailHydra.Effect.EnableKillSwitch, t.effect)
        assertTrue(t.state.crimson)
        assertTrue(t.state.paranoiaOwned)
    }

    @Test
    fun secondFiveTapsAskBeforeDisablingOwnedParanoia() {
        val on = HailHydra.reduce(taps(HailHydra.State(), 5), HailHydra.Action.Confirm).state
        val asked = taps(on, 5)
        assertEquals(HailHydra.Dialog.ASK_DISABLE, asked.dialog)
        // Отказ: режим остаётся, Kill Switch остаётся.
        val declined = HailHydra.reduce(asked, HailHydra.Action.Decline)
        assertTrue(declined.state.crimson)
        assertTrue(declined.state.paranoiaOwned)
        assertEquals(HailHydra.Effect.None, declined.effect)
        // Согласие: режим выключен, Kill Switch выключен явным действием.
        val confirmed = HailHydra.reduce(asked, HailHydra.Action.Confirm)
        assertFalse(confirmed.state.crimson)
        assertFalse(confirmed.state.paranoiaOwned)
        assertEquals(HailHydra.Effect.DisableKillSwitch, confirmed.effect)
    }

    @Test
    fun turningOffUnownedCrimsonNeverDisablesKillSwitch() {
        // Пользователь отказался от Паранойи, потом сам включил Kill Switch в настройках — режим им не владеет.
        val declined = HailHydra.reduce(taps(HailHydra.State(), 5), HailHydra.Action.Decline).state
        val off = HailHydra.reduce(declined, HailHydra.Action.TurnOff)
        assertFalse(off.state.crimson)
        assertEquals(HailHydra.Effect.None, off.effect)
        // И через пять касаний тоже.
        val again = taps(declined, 5, killSwitchOn = true)
        assertFalse(again.crimson)
        assertEquals(HailHydra.Dialog.NONE, again.dialog)
    }

    @Test
    fun turningOffOwnedCrimsonFromSettingsAsksFirst() {
        val on = HailHydra.reduce(taps(HailHydra.State(), 5), HailHydra.Action.Confirm).state
        val t = HailHydra.reduce(on, HailHydra.Action.TurnOff)
        assertEquals(HailHydra.Dialog.ASK_DISABLE, t.state.dialog)
        assertEquals(HailHydra.Effect.None, t.effect, "без согласия Kill Switch не трогаем")
    }

    @Test
    fun tapsExpireAndTapsWhileDialogOpenAreIgnored() {
        val three = taps(HailHydra.State(), 3)
        assertEquals(3, three.taps)
        val expired = HailHydra.reduce(three, HailHydra.Action.TapExpired).state
        assertEquals(0, expired.taps)
        assertFalse(expired.crimson)
        val asked = taps(HailHydra.State(), 5)
        val ignored = HailHydra.reduce(asked, HailHydra.Action.Tap(false)).state
        assertEquals(asked, ignored)
    }

    @Test
    fun confirmWithoutDialogIsNoop() {
        val t = HailHydra.reduce(HailHydra.State(), HailHydra.Action.Confirm)
        assertEquals(HailHydra.State(), t.state)
        assertEquals(HailHydra.Effect.None, t.effect)
    }

    @Test
    fun activationPhraseOpensTheSameDialogAndNeverTouchesProtection() {
        // Вне режима: тот же диалог, что после пяти касаний; палитра — багровая, Kill Switch не тронут.
        val off = HailHydra.reduce(HailHydra.State(taps = 2), HailHydra.Action.Activate)
        assertEquals(HailHydra.State(crimson = true, dialog = HailHydra.Dialog.ASK_ENABLE), off.state)
        assertEquals(HailHydra.Effect.None, off.effect)
        // В режиме: предлагается выключение — тоже только через диалог.
        val on = HailHydra.reduce(HailHydra.State(crimson = true, paranoiaOwned = true), HailHydra.Action.Activate)
        assertEquals(HailHydra.Dialog.ASK_DISABLE, on.state.dialog)
        assertTrue(on.state.crimson)
        assertEquals(HailHydra.Effect.None, on.effect)
        // Открытый диалог фраза не заменяет.
        val open = HailHydra.State(crimson = true, dialog = HailHydra.Dialog.ASK_ENABLE)
        assertEquals(open, HailHydra.reduce(open, HailHydra.Action.Activate).state)
    }

    @Test
    fun journalEventIsRealLineWithoutConsecutiveDuplicates() {
        val one = ZolaConsole.reduce(emptyList(), ZolaConsole.Event.Journal(" [QUADJET] ПОДПИСКА \"A\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: 3 "))
        assertEquals(listOf(ZolaConsole.Line(ZolaConsole.Tag.TVA_MONITOR, "[QUADJET] ПОДПИСКА \"A\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: 3")), one)
        assertEquals(one, ZolaConsole.reduce(one, ZolaConsole.Event.Journal("[QUADJET] ПОДПИСКА \"A\" :: СИНХРОНИЗИРОВАНА :: УЗЛОВ: 3")), "повтор подряд не дублируется")
        assertEquals(2, ZolaConsole.reduce(one, ZolaConsole.Event.Journal("[INSIGHT] GEO-БАЗА geoip :: ОБНОВЛЕНА :: ЗАПИСЕЙ: 5")).size)
        assertEquals(one, ZolaConsole.reduce(one, ZolaConsole.Event.Journal("   ")), "пустая строка — не событие")
    }
}

class ZolaPaletteTest {
    @Test
    fun crimsonOnlyOnZolaTheme() {
        assertTrue(ZolaPalette.isCrimson("AMBIENT", hailHydraOn = true))
        assertFalse(ZolaPalette.isCrimson("AMBIENT", hailHydraOn = false))
        assertFalse(ZolaPalette.isCrimson("STEALTH", hailHydraOn = true), "Red Skull — самостоятельная тема")
        assertFalse(ZolaPalette.isCrimson("AMOLED", hailHydraOn = true))
        assertFalse(ZolaPalette.isCrimson("MATERIAL_YOU", hailHydraOn = true))
    }

    @Test
    fun zolaIsAmbient() {
        assertTrue(ZolaPalette.isZola("AMBIENT"))
        assertFalse(ZolaPalette.isZola("STEALTH"))
    }

    @Test
    fun crimsonUsesMarvelPaletteDanger() {
        assertEquals(0xFFFF2A3CL, ZolaPalette.CRIMSON_ACCENT)
        assertEquals(0xFF00E5FFL, ZolaPalette.CRIMSON_SECONDARY)
    }

}
