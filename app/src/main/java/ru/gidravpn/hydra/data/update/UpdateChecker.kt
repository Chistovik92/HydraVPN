package ru.gidravpn.hydra.data.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.gidravpn.hydra.update.ReleaseAsset
import ru.gidravpn.hydra.update.UpdateFeed

/**
 * Проверка обновлений — последний релиз на GitHub, основном канале распространения. С 0.7.1 приложение
 * само скачивает APK (SHA-256 сверяется) и отдаёт его системному установщику — см. [AppUpdater]; поиск релиза
 * и загрузка общие с ПК-версией (пакет `ru.gidravpn.hydra.update` из :shared).
 * С 0.8.7 Hydra-Pro (`HYDRA_PRO=true`) берёт ассеты `Hydra-*`, а Hydra (`HYDRA_PRO=false`) — `HydraLite-*`,
 * чтобы редакции не предлагали друг другу чужой APK (установка упала бы по подписи/пакету).
 */
object UpdateChecker {
    const val REPO = UpdateFeed.REPO

    /** [apk] — файл под эту сборку (full или stub); null — в релизе его нет, тогда только страница. */
    data class Release(val version: String, val pageUrl: String, val apk: ReleaseAsset?) {
        val apkUrl: String? get() = apk?.url
    }

    /** [channel] — канал из «Участвовать в бета-тестировании» (0.8.0). */
    suspend fun latest(channel: ru.gidravpn.hydra.update.UpdateChannel = ru.gidravpn.hydra.update.UpdateChannel.STABLE): Release = withContext(Dispatchers.IO) {
        parse(UpdateFeed.latest("Hydra-VPN-update-check", channel), stub = ru.gidravpn.hydra.BuildConfig.FLAVOR == "stub",
            pro = ru.gidravpn.hydra.BuildConfig.HYDRA_PRO, abis = SUPPORTED_ABIS)
    }

    private val SUPPORTED_ABIS: List<String> = android.os.Build.SUPPORTED_ABIS?.toList() ?: emptyList()

    internal fun parse(json: String, stub: Boolean = false, abis: List<String> = emptyList(), pro: Boolean = true): Release =
        parse(UpdateFeed.parse(json), stub, abis, pro)

    private fun parse(info: ru.gidravpn.hydra.update.ReleaseInfo, stub: Boolean, abis: List<String>, pro: Boolean) =
        Release(info.version, info.pageUrl, UpdateFeed.pickAndroid(info, stub, abis, pro))

    /** true, если [remote] новее [current] («0.6.23» > «0.6.22.2»); суффикс «-stub» не мешает. */
    fun isNewer(remote: String, current: String): Boolean = UpdateFeed.isNewer(remote, current)
}
