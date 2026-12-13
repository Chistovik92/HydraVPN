package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.MarvelTimeline
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.routing.chainOf
import ru.gidravpn.hydra.data.routing.viaOf
import ru.gidravpn.hydra.data.routing.withVia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarvelTimelineTest {
    private fun server(id: Long, address: String, port: Int = 443, protocolId: String = "vless", uuid: String = "u-$id") =
        ServerProfile(id = id, name = "Server $id", protocolId = protocolId, address = address, port = port, uuidOrPassword = uuid)

    /** Эталон общий с `MarvelTimelineTests` в Swift (HydraKit): те же ключи — те же номера на обеих платформах. */
    @Test
    fun knownTimelines() {
        assertEquals("9997", MarvelTimeline.earthOf(server(1, "node1.example.com")))
        assertEquals("199999", MarvelTimeline.earthOf(server(2, "node2.example.com")))
        assertEquals("982", MarvelTimeline.earthOf(server(3, "exit.example.com", protocolId = "hysteria2", uuid = "")))
        assertEquals(0xe40c292cL, MarvelTimeline.hash("a"), "FNV-1a 32 бита")
        assertEquals("EARTH-9997", MarvelTimeline.labelOf(server(1, "node1.example.com")))
    }

    @Test
    fun differentServersGetDifferentTimelines() {
        val universes = (1..40).map { MarvelTimeline.earthOf(server(it.toLong(), "node$it.example.com")) }
        // 40 разных серверов по 13 вселенным: совпадения неизбежны, но номер не один и тот же у всех.
        assertTrue(universes.toSet().size >= 10, "universes: ${universes.toSet()}")
    }

    @Test
    fun timelineIsStableAcrossRelaunchAndImport() {
        val first = MarvelTimeline.earthOf(server(1, "node.example.com"))
        // Тот же сервер после повторного импорта: другой id (учётные данные те же).
        val again = MarvelTimeline.earthOf(server(99, "node.example.com", uuid = "u-1"))
        assertEquals(first, again)
        assertEquals(first, MarvelTimeline.earthOf(server(1, " NODE.example.com ")), "регистр и пробелы адреса не меняют вселенную")
        // Другой адрес — другая вселенная.
        assertTrue(first != MarvelTimeline.earthOf(server(1, "other.example.com")), "другой адрес — другая вселенная")
    }

    @Test
    fun changedEndpointIsAnotherTimeline() {
        val a = MarvelTimeline.earthOf(server(1, "a.example.com"))
        val b = MarvelTimeline.earthOf(server(1, "b.example.com"))
        assertTrue(a != b, "a=$a b=$b")
    }

    @Test
    fun noServerIsEarth616AndServersNeverGetIt() {
        assertEquals("616", MarvelTimeline.earthOf(null))
        assertEquals("EARTH-616", MarvelTimeline.labelOf(null))
        assertTrue("616" !in MarvelTimeline.UNIVERSES)
    }

    @Test
    fun universeListHasNoDuplicates() {
        assertEquals(MarvelTimeline.UNIVERSES.size, MarvelTimeline.UNIVERSES.toSet().size)
    }

    @Test
    fun chainIsOrderedFromFirstHopToExit() {
        val exit = withVia(server(3, "exit.example.com"), "node-2")
        val relay = withVia(server(2, "relay.example.com"), "node-1")
        val entry = server(1, "entry.example.com")
        val all = listOf(exit, relay, entry)
        assertEquals(listOf(2L, 1L), chainOf(exit) { id -> all.firstOrNull { it.id == id } }.map { it.id })
        assertEquals(emptyList(), chainOf(entry) { id -> all.firstOrNull { it.id == id } })
    }

    @Test
    fun chainStopsOnLoopAndUnknownNode() {
        val a = withVia(server(1, "a.example.com"), "node-2")
        val b = withVia(server(2, "b.example.com"), "node-1")
        val all = listOf(a, b)
        assertEquals(listOf(2L), chainOf(a) { id -> all.firstOrNull { it.id == id } }.map { it.id })
        assertEquals(emptyList(), chainOf(withVia(a, "node-7")) { id -> all.firstOrNull { it.id == id } })
        assertEquals(emptyList(), chainOf(withVia(a, "dpi")) { id -> all.firstOrNull { it.id == id } })
        assertEquals("node-2", viaOf(a))
        assertEquals(null, viaOf(withVia(a, null)))
    }
}
