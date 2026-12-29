package ru.gidravpn.hydra.data.model

/**
 * «Hail Hydra» (0.8.7): пять касаний эмблемы включают багровый режим ZOLA-OS и **предлагают** включить Kill Switch
 * «Паранойя». Правило (`CHANGELOG.md` → 0.8.6): лор никогда не меняет защиту скрытно. Поэтому весь сценарий —
 * один чистый автомат, одинаковый на Android, ПК и iOS:
 *
 *  1. пять касаний → [Dialog.ASK_ENABLE]: «Включить Паранойю (Kill Switch)?» — защита пока не тронута;
 *  2. «Да» → Kill Switch включается **явно**, палитра — багровая, [Dialog.NONE];
 *  3. «Нет» → палитра всё равно багровая, Kill Switch остаётся как был, [Dialog.NONE];
 *  4. повторные пять касаний → [Dialog.ASK_DISABLE]: «Отключить Паранойю?» — но только если Kill Switch был включён
 *     самим режимом ([paranoiaOwned]); иначе режим выключается без вопросов к защите.
 *
 * Ни один переход не выключает Kill Switch без подтверждения: единственный путь `owned && askDisable → confirm`
 * выключает его, и это действие пользователя в диалоге.
 */
object HailHydra {
    /** Сколько касаний эмблемы запускают сценарий. */
    const val TAPS = 5

    /** Чистое состояние автомата: палитра и «владение» Паранойей. Сам Kill Switch хранится в настройках платформы. */
    data class State(
        /** Багровый режим включён (независимо от Kill Switch). */
        val crimson: Boolean = false,
        /** Паранойя была включена этим режимом — значит, выключать её можно только через диалог. */
        val paranoiaOwned: Boolean = false,
        /** Какой диалог показать сейчас. */
        val dialog: Dialog = Dialog.NONE,
        /** Счётчик касаний: сбрасывается через [TAP_WINDOW_MS] после последнего. */
        val taps: Int = 0,
    ) {
        val active: Boolean get() = crimson
        fun toPersistent() = Persistent(crimson, paranoiaOwned)
    }

    /** То, что платформа хранит между запусками: диалог и счётчик касаний — только в памяти. */
    data class Persistent(val crimson: Boolean = false, val paranoiaOwned: Boolean = false) {
        fun toState() = State(crimson = crimson, paranoiaOwned = paranoiaOwned)
    }

    /** Окно касаний: пять касаний должны уложиться в него, иначе счётчик начинается заново. */
    const val TAP_WINDOW_MS = 4_000L

    enum class Dialog { NONE, ASK_ENABLE, ASK_DISABLE }

    sealed interface Action {
        /** Касание эмблемы; [killSwitchOn] — текущее реальное состояние Kill Switch в настройках. */
        data class Tap(val killSwitchOn: Boolean) : Action

        /** Счётчик касаний истёк — начинается заново. */
        data object TapExpired : Action

        /** Пользователь согласился в диалоге. */
        data object Confirm : Action

        /** Пользователь отказался (или закрыл диалог). */
        data object Decline : Action

        /** Явное выключение режима из интерфейса (переключатель в Настройках). */
        data object TurnOff : Action

        /**
         * Активационная фраза или кодовое слово введено в поле ввода (0.8.7, второй вход). Открывает **тот же**
         * диалог, что и пять касаний: вне режима — [Dialog.ASK_ENABLE] (палитра — багровая, защита не тронута),
         * в режиме — [Dialog.ASK_DISABLE]. Ничего не выключает и не включает само.
         */
        data object Activate : Action
    }

    /** Результат шага: новое состояние и реальное действие с Kill Switch, которое платформа обязана выполнить. */
    data class Transition(val state: State, val effect: Effect)

    /** Что платформа делает с настройкой Kill Switch. [None] — не трогать. */
    enum class Effect { None, EnableKillSwitch, DisableKillSwitch }

    /** Чистый шаг автомата. */
    fun reduce(s: State, a: Action): Transition = when (a) {
        is Action.Tap -> when {
            s.dialog != Dialog.NONE -> Transition(s, Effect.None) // диалог открыт: касания не считаются
            s.crimson -> {
                // Режим уже включён: пять касаний предлагают его выключить.
                val n = s.taps + 1
                if (n >= TAPS) {
                    if (s.paranoiaOwned) Transition(s.copy(taps = 0, dialog = Dialog.ASK_DISABLE), Effect.None)
                    else Transition(State(crimson = false), Effect.None) // Паранойю включал не режим — защиту не трогаем
                } else Transition(s.copy(taps = n), Effect.None)
            }
            else -> {
                val n = s.taps + 1
                if (n >= TAPS) {
                    // Багровый режим включаем сразу (это только оформление), Kill Switch — после согласия.
                    Transition(State(crimson = true, dialog = Dialog.ASK_ENABLE), Effect.None)
                } else Transition(s.copy(taps = n), Effect.None)
            }
        }
        Action.TapExpired -> if (s.dialog == Dialog.NONE && s.taps != 0) Transition(s.copy(taps = 0), Effect.None) else Transition(s, Effect.None)
        Action.Confirm -> when (s.dialog) {
            Dialog.ASK_ENABLE -> Transition(State(crimson = true, paranoiaOwned = true), Effect.EnableKillSwitch)
            Dialog.ASK_DISABLE -> Transition(State(crimson = false), Effect.DisableKillSwitch)
            Dialog.NONE -> Transition(s, Effect.None)
        }
        Action.Decline -> when (s.dialog) {
            Dialog.ASK_ENABLE -> Transition(s.copy(dialog = Dialog.NONE), Effect.None) // палитра остаётся, защита как была
            Dialog.ASK_DISABLE -> Transition(s.copy(dialog = Dialog.NONE, taps = 0), Effect.None) // режим остаётся, защита как была
            Dialog.NONE -> Transition(s, Effect.None)
        }
        Action.TurnOff -> when {
            // Явное выключение из настроек: Паранойю, включённую режимом, не гасим молча — спрашиваем.
            s.paranoiaOwned && s.crimson -> Transition(s.copy(dialog = Dialog.ASK_DISABLE), Effect.None)
            s.crimson -> Transition(State(crimson = false), Effect.None)
            else -> Transition(s, Effect.None)
        }
        Action.Activate -> when {
            s.dialog != Dialog.NONE -> Transition(s, Effect.None) // диалог уже открыт
            s.crimson -> Transition(s.copy(dialog = Dialog.ASK_DISABLE), Effect.None)
            else -> Transition(State(crimson = true, dialog = Dialog.ASK_ENABLE), Effect.None)
        }
    }
}
