package ru.gidravpn.hydra.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import ru.gidravpn.hydra.desktop.core.Uninstall
import ru.gidravpn.hydra.desktop.ui.SnapField

/** «Щелчок» (0.8.6-a2): распад кадра на пиксели проверяется по времени, без окна. */
class SnapFieldTest {
    private val s = FloatArray(4)

    @Test fun everythingIsIntactAtStartAndGoneAtTheEnd() {
        val f = SnapField(40, 30)
        assertEquals(1200, f.aliveCount(0f), "в начале ни один пиксель ещё не оторвался")
        assertEquals(0, f.aliveCount(1f), "в конце не остаётся ни одного пикселя")
    }

    @Test fun dissolveIsGradualAndMonotonic() {
        val f = SnapField(60, 40)
        var previous = f.aliveCount(0f)
        var steps = 0
        var t = 0f
        while (t < 1f) {
            val alive = f.aliveCount(t)
            assertTrue(alive <= previous, "t=$t: пиксели не возвращаются")
            if (alive < previous) steps++
            previous = alive
            t += 0.05f
        }
        assertTrue(steps >= 10, "распад идёт волной, а не весь кадр разом: $steps шагов")
    }

    @Test fun flyingPixelMovesAndFades() {
        val f = SnapField(20, 20)
        // Пиксель из середины волны: отрывается не в первый и не в последний момент.
        val i = (0 until 400).first { i -> f.detachAt(i) in 0.15f..0.3f }
        val t0 = f.detachAt(i)
        assertTrue(f.state(i, 0f, s))
        assertEquals(1f, s[2], "до отрыва пиксель цел")
        assertEquals(1f, s[3])
        assertTrue(f.state(i, t0 + SnapField.FLIGHT * 0.5f, s))
        assertTrue(s[0] != 0f || s[1] != 0f, "пиксель сместился с места")
        assertTrue(s[2] < 1f && s[2] > 0f, "уменьшается, но не исчезает мгновенно")
        assertTrue(s[3] < 1f && s[3] > 0f)
    }

    @Test fun reducedMotionDetachesEverythingAtOnce() {
        val f = SnapField(10, 10, reduced = true)
        assertEquals(100, f.aliveCount(0f))
        assertEquals(0, f.aliveCount(SnapField.DISSOLVE_END))
        assertTrue(f.aliveCount(SnapField.DISSOLVE_END / 2) < 100)
    }

    @Test fun gridIsBoundedForLargeWindows() {
        val f = SnapField.forImage(3840, 2160, reduced = false)
        assertTrue(f.cols * f.rows <= 100_000, "${f.cols}x${f.rows}")
        val tiny = SnapField.forImage(null, null, reduced = false)
        assertTrue(tiny.cols >= 1 && tiny.rows >= 1)
    }

    @Test fun linuxPackageCommandFollowsTheDistro() {
        // Признаки задаются явно: на машине теста (Ubuntu в CI) есть и dnf, и debian_version.
        val expectedPkg = Platform.pkgName
        assertEquals("apt-get remove -y $expectedPkg", Uninstall.removeCommand(debian = true, dnf = true, zypper = true), "Debian важнее dnf")
        assertEquals("dnf remove -y $expectedPkg", Uninstall.removeCommand(debian = false, dnf = true, zypper = true))
        assertEquals("zypper remove -y $expectedPkg", Uninstall.removeCommand(debian = false, dnf = false, zypper = true))
        // ALT / Simply Linux: RPM, но менеджер пакетов - apt-rpm.
        assertEquals("apt-get remove -y $expectedPkg", Uninstall.removeCommand(debian = false, dnf = false, zypper = false))
        assertFalse(Uninstall.removeCommand(debian = false, dnf = false, zypper = false).startsWith("sudo"), "права даёт pkexec, а не sudo в команде")
    }
}
