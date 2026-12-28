package ru.gidravpn.hydra.data

import ru.gidravpn.hydra.data.model.AccessCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Эталон общий с `AccessCodeTests` в Swift (HydraKit): те же идентификаторы — те же коды на обеих платформах. */
class AccessCodeTest {

    private val samples = listOf(
        "A1B2C3D4-E5F6-7890-ABCD-EF0123456789",
        "00000000-0000-0000-0000-000000000000",
        "0B7C3C1E-7A3F-4C7A-9C2E-1A2B3C4D5E6F",
        "FEDCBA98-7654-3210-FEDC-BA9876543210",
    )

    @Test
    fun knownVectorsSharedWithSwift() {
        // Значения закреплены после первого прогона — Kotlin и Swift обязаны совпасть.
        assertEquals("SHIELD-Q24Y-3VZX", AccessCode.of("A1B2C3D4-E5F6-7890-ABCD-EF0123456789"))
        assertEquals("SHIELD-CVGF-BRZP", AccessCode.of("00000000-0000-0000-0000-000000000000"))
        assertEquals("SHIELD-33XZ-UK9V", AccessCode.of("0B7C3C1E-7A3F-4C7A-9C2E-1A2B3C4D5E6F"))
        assertEquals("SHIELD-USBE-TNFU", AccessCode.of("FEDCBA98-7654-3210-FEDC-BA9876543210"))
        assertEquals(4, samples.map(AccessCode::of).toSet().size, "разные идентификаторы — разные коды")
        assertEquals("SHIELD-XXXX-XXXX", AccessCode.EMPTY_INPUT_CODE)
    }

    @Test
    fun formatIsShieldTwoGroupsOfFour() {
        for (s in samples + "x") {
            val code = AccessCode.of(s)
            assertTrue(Regex("^SHIELD-[A-Z0-9]{4}-[A-Z0-9]{4}$").matches(code), "code=$code")
        }
    }

    @Test
    fun charsetHasNoAmbiguousCharacters() {
        assertEquals(32, AccessCode.ALPHABET.length)
        for (ch in "01OI") assertFalse(AccessCode.ALPHABET.contains(ch), "ambiguous $ch")
        for (s in samples + "x" + "y") {
            for (ch in AccessCode.of(s).removePrefix("SHIELD-")) {
                if (ch == '-') continue
                assertTrue(AccessCode.ALPHABET.contains(ch), "char $ch not in alphabet")
            }
        }
    }

    @Test
    fun stableForSameInput() {
        assertEquals(AccessCode.of(samples[0]), AccessCode.of(samples[0]))
        assertEquals(AccessCode.of(samples[0]), AccessCode.of("  ${samples[0]}  "), "пробелы по краям не меняют код")
        assertEquals(AccessCode.of(samples[0]).hashCode(), AccessCode.of(samples[0]).hashCode())
    }

    @Test
    fun differentInputsSpread() {
        val codes = (1..200).map { AccessCode.of("install-$it") }
        // 8 символов по 32-буквенному алфавиту: 200 кодов должны быть почти все разными.
        assertTrue(codes.toSet().size >= 190, "unique=${codes.toSet().size}")
        assertNotEquals(AccessCode.of(samples[0]), AccessCode.of(samples[1]))
    }

    @Test
    fun emptyInputGoesToPlaceholder() {
        assertEquals("SHIELD-XXXX-XXXX", AccessCode.of(""))
        assertEquals("SHIELD-XXXX-XXXX", AccessCode.of("   "))
    }
}
