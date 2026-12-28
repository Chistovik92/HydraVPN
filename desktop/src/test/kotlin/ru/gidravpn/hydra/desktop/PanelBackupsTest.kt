package ru.gidravpn.hydra.desktop

import ru.gidravpn.hydra.proservers.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PanelBackupsTest {
    @Test fun allPanelBackupsAreListedAndValidated() {
        val out = """
            x-ui-20261023-183005.db
            s-ui-20261024-183005.db
            pasarguard-20261025-183005.db
            remnawave-20261026-183005.sql
            remnawave-20261025-183005.db
            pasarguard-../../etc.db
        """.trimIndent()
        assertEquals(listOf("x-ui-20261023-183005.db"), PanelBackups.parse(out, PanelKind.XUI3).map { it.file })
        assertEquals(listOf("pasarguard-20261025-183005.db"), PanelBackups.parse(out, PanelKind.PASARGUARD).map { it.file })
        assertEquals(listOf("remnawave-20261026-183005.sql"), PanelBackups.parse(out, PanelKind.REMNAWAVE).map { it.file })
        for (kind in listOf(PanelKind.XUI3, PanelKind.XUI, PanelKind.SUI, PanelKind.PASARGUARD, PanelKind.REMNAWAVE, PanelKind.HIDDIFY)) assertTrue(PanelBackups.supports(kind))
        assertFalse(PanelBackups.supports(PanelKind.NEXORA) || PanelBackups.supports(PanelKind.WDTT))
        assertFailsWith<IllegalArgumentException> { PanelBackups.restoreSteps(PanelKind.HIDDIFY, "x-ui-20261023-183005.db") }
        assertFalse(PanelBackups.validFile("remnawave-../../etc.sql"))
    }

    @Test fun hiddifyBackupsAreThePanelsOwnJsonFiles() {
        // копии делает сама панель: hiddify-panel-cli backup → ГГГГ_ММ_ДД__ЧЧ_ММ_СС.json в /opt/hiddify-manager/data/backup
        val list = PanelBackups.hiddifyListCommand()
        assertTrue(list.contains("ls -1 /opt/hiddify-manager/data/backup") && list.contains("hiddify-") && list.contains(".json"), list)
        assertEquals(PanelBackups.hiddifyListCommand(), PanelBackups.listCommand(PanelKind.HIDDIFY))
        assertEquals(PanelBackups.listCommand(), PanelBackups.listCommand(PanelKind.XUI3))
        assertEquals(listOf("hiddify-20261024-183005.json", "hiddify-20261023-183005.json"),
            PanelBackups.parse("hiddify-20261023-183005.json\nhiddify-20261024-183005.json\nhiddify-../../etc.json\nx-ui-20261023-183005.db\n", PanelKind.HIDDIFY).map { it.file })
        assertEquals(emptyList(), PanelBackups.parse("hiddify-20261023-183005.json", PanelKind.XUI3))
        assertEquals(emptyList(), PanelBackups.parse("2026_10_23__18_30_05.json", PanelKind.HIDDIFY))   // имя панели без перевода не подходит
        assertEquals("2026_10_23__18_30_05.json", PanelBackups.hiddifyRawName("hiddify-20261023-183005.json"))
        assertFailsWith<IllegalArgumentException> { PanelBackups.hiddifyRawName("hiddify-../../etc.json") }
        assertEquals("24.10.2026 18:30:05", PanelBackups.parse("hiddify-20261024-183005.json", PanelKind.HIDDIFY).first().title)
    }

    @Test fun hiddifyRestoreUsesThePanelApiAndReturnsTheOldState() {
        val steps = PanelBackups.restoreSteps(PanelKind.HIDDIFY, "hiddify-20261023-183005.json")
        assertEquals(listOf("restore-check", "restore-safe", "restore-run", "restore-start"), steps.map { it.id })
        val check = steps[0].command!!
        assertTrue(check.contains("test -s /opt/hiddify-manager/data/backup/2026_10_23__18_30_05.json") && check.contains("has(\"admin_users\")"), check)
        // копию текущего состояния делает сама панель — её штатный сценарий; в /root/hydra-backups — с правами 600
        assertTrue(steps[1].command!!.contains("bash /opt/hiddify-manager/services/panel/backup.sh") && steps[1].command!!.contains("chmod 600 /root/hydra-backups/hiddify-before-restore.json"))
        // восстановление — REST панели (admin/backup_api.py): подготовка с токеном, затем запуск; ключ API — из current.json в конфиг curl
        val run = steps[2].command!!
        assertTrue(run.contains("hapi POST backup/restore/") && run.contains("hapi POST backup/restore/run/"), run)
        assertTrue(run.contains("settings:true,users:true,domains:true") && run.contains("token") && run.contains("http://localhost:9000/"), run)
        assertFalse(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").containsMatchIn(run), run)   // ключ — только из current.json
        assertTrue(run.contains("http://localhost:9000/"), run)
        // переустановка панели и проверка её службы; не ожила — прежнее состояние возвращается тем же способом
        val start = steps[3].command!!
        assertTrue(start.contains("hiddify-install.service") && start.contains("0-install.log") && start.contains("Finished!") && start.contains("systemctl is-active --quiet hiddify-panel"), start)
        assertTrue(start.contains("restore-rolled-back") && start.contains("restore-manual") && start.contains("hiddify-before-restore.json"), start)
        assertTrue(steps[3].accept(ru.gidravpn.hydra.proservers.ExecResult(0, "restore-ok")))
        assertFalse(steps[3].accept(ru.gidravpn.hydra.proservers.ExecResult(1, "restore-rolled-back")))
        assertTrue(steps[3].failHint.contains("hiddify-before-restore.json"))
    }

    @Test fun pasarguardRestoreChecksSqliteAndCanRollBack() {
        val steps = PanelBackups.restoreSteps(PanelKind.PASARGUARD, "pasarguard-20261025-183005.db")
        assertTrue(steps[0].command!!.contains("PRAGMA integrity_check"))
        assertTrue(steps[1].command!!.contains("sqlite3 ${ServerOps.PANEL_DBS["pasarguard"]} \".backup"))
        assertTrue(steps[2].command!!.contains("docker compose -p pasarguard stop"))
        assertTrue(steps.last().command!!.contains("restore-rolled-back"))
    }

    /** PasarGuard: контейнер остановлен — откат обязан поднять его снова; база подменяется атомарно, как у SQLite-панелей. */
    @Test fun pasarguardRestoreNeverLeavesThePanelStopped() {
        val steps = PanelBackups.restoreSteps(PanelKind.PASARGUARD, "pasarguard-20261025-183005.db")
        val up = "cd ${PasarGuardPanel.DIR} && docker compose -p pasarguard up -d"
        assertEquals("cd ${PasarGuardPanel.DIR} && docker compose -p pasarguard stop pasarguard", steps[2].command)
        assertEquals("$up; true", steps[2].rollback)
        // подмена атомарна, как у SQLite-панелей: копия — во временный файл рядом с базей, затем один mv
        assertTrue(assertNotNull(steps[3].command).contains("mv -f \$tmp ${ServerOps.PANEL_DBS["pasarguard"]}"), steps[3].command)
        assertNull(steps[3].rollback, "откат упавшего шага Installer не вызывает — подмена атомарна и в нём не нуждается")
    }

    /**
     * x-ui, 3x-ui, s-ui (0.8.7, аудит): после «Остановить панель» откат не был описан, а подмена писала копию прямо в базу.
     * Если места не хватало, cp падал на половине, Installer откатывал только выполненные шаги (подмены среди них нет)
     * и запускал панель с наполовину подменённой базой. Теперь: остановлена — запускается снова; подмена — через временный
     * файл и один mv, при сбое прежняя база не тронута.
     */
    @Test fun sqliteRestoreNeverLeavesThePanelStopped() {
        for (kind in listOf(PanelKind.XUI3, PanelKind.XUI, PanelKind.SUI)) {
            val steps = PanelBackups.restoreSteps(kind, "${PanelBackups.key(kind)}-20261023-183005.db")
            assertEquals(listOf("restore-check", "restore-safe", "restore-stop", "restore-copy", "restore-start"), steps.map { it.id }, "$kind")
            val db = OtherPanels.dbPath(kind); val svc = OtherPanels.serviceOf(kind)
            assertEquals("systemctl stop $svc", steps[2].command, "$kind")
            assertEquals("systemctl start $svc; true", steps[2].rollback, "$kind: панель остановлена — откат обязан запустить её снова")
            // копия — во временный файл рядом с базой, затем один mv; cp не пишет в рабочую базу
            assertEquals("tmp=$db.hydra-restore && trap 'rm -f \$tmp' EXIT && cp ${ServerOps.BACKUP_DIR}/${PanelBackups.key(kind)}-20261023-183005.db \$tmp && " +
                "chmod 600 \$tmp && rm -f $db-wal $db-shm && mv -f \$tmp $db", steps[3].command, "$kind")
            assertTrue(steps.last().command!!.contains("restore-rolled-back"), "$kind")
        }
    }

    @Test fun remnawaveRestoreUsesPostgresAndReturnsOldVolume() {
        val steps = PanelBackups.restoreSteps(PanelKind.REMNAWAVE, "remnawave-20261026-183005.sql")
        assertTrue(steps[0].command!!.contains("PostgreSQL database dump complete"))
        assertTrue(steps[1].command!!.contains("pg_dump -U postgres postgres"))
        val restore = steps[3]
        assertTrue(restore.command!!.contains("psql -v ON_ERROR_STOP=1"))
        assertNotNull(restore.rollback)
        assertTrue(restore.rollback!!.contains("mv /root/hydra-backups/remnawave-before-restore.volume"))
        assertTrue(steps.last().command!!.contains("restore-rolled-back"))
    }
}
