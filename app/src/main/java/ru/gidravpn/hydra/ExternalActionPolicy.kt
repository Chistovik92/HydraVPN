package ru.gidravpn.hydra

/** Действия, которые exported MainActivity не должна выполнять без явного согласия. */
internal enum class ExternalConfirmation {
    NONE,
    TOGGLE,
    IMPORT,
}

/** Чистое решение для intent-фильтров MainActivity, без зависимости от Android UI. */
internal object ExternalActionPolicy {
    fun confirmationFor(action: String?): ExternalConfirmation = when (action) {
        MainActivity.ACTION_TOGGLE -> ExternalConfirmation.TOGGLE
        "android.intent.action.SEND" -> ExternalConfirmation.IMPORT
        else -> ExternalConfirmation.NONE
    }
}
