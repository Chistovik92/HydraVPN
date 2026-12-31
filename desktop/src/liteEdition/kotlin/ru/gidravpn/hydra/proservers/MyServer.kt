package ru.gidravpn.hydra.proservers

import org.json.JSONObject

/**
 * В Hydra Lite «Мои серверы» отсутствуют: заглушка нужна только для компиляции общего [ru.gidravpn.hydra.desktop.Store].
 * В Lite ветки с чтением/записью myServers не выполняются (Platform.pro == false).
 */
class MyServer private constructor() {
    val id: String get() = ""
    fun toJson(): JSONObject = JSONObject()
    companion object {
        fun fromJson(@Suppress("UNUSED_PARAMETER") o: JSONObject): MyServer? = null
    }
}
