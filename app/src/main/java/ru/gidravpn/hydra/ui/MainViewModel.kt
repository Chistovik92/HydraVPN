package ru.gidravpn.hydra.ui

import android.app.Application
import android.content.Intent
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ru.gidravpn.hydra.data.model.DnsProvider
import ru.gidravpn.hydra.data.model.HailHydra
import ru.gidravpn.hydra.data.model.LorePhrases
import ru.gidravpn.hydra.data.model.ZolaConsole
import ru.gidravpn.hydra.data.model.Engine
import ru.gidravpn.hydra.data.model.GeoRoutingMode
import ru.gidravpn.hydra.data.model.NetworkRule
import ru.gidravpn.hydra.data.model.Protocol
import ru.gidravpn.hydra.data.model.DomainProfile
import ru.gidravpn.hydra.data.model.DomainProfiles
import ru.gidravpn.hydra.data.model.ServerProfile
import ru.gidravpn.hydra.data.subscription.WdttArgs
import java.io.File
import ru.gidravpn.hydra.data.model.SplitTunnel
import ru.gidravpn.hydra.data.model.SplitTunnelMode
import ru.gidravpn.hydra.data.net.PingMeasurer
import ru.gidravpn.hydra.data.model.Subscription
import ru.gidravpn.hydra.data.repository.EngineRepository
import ru.gidravpn.hydra.data.repository.RoutingRepository
import ru.gidravpn.hydra.data.repository.ServerRepository
import ru.gidravpn.hydra.data.repository.SplitTunnelRepository
import ru.gidravpn.hydra.data.repository.ThemeRepository
import ru.gidravpn.hydra.data.repository.VpnSettingsRepository
import ru.gidravpn.hydra.data.dpi.DpiProbe
import ru.gidravpn.hydra.data.geo.GeoKind
import ru.gidravpn.hydra.data.geo.GeoRuntime
import ru.gidravpn.hydra.data.geo.GeoSettings
import ru.gidravpn.hydra.data.geo.GeoStore
import ru.gidravpn.hydra.data.subscription.GeoAssets
import ru.gidravpn.hydra.data.dpi.DpiEngine
import ru.gidravpn.hydra.data.dpi.DpiSettings
import ru.gidravpn.hydra.data.subscription.ByeDpiLink
import ru.gidravpn.hydra.data.dpi.DpiStrategies
import ru.gidravpn.hydra.data.routing.RouteConfig
import ru.gidravpn.hydra.data.routing.RouteRule
import ru.gidravpn.hydra.data.routing.withVia
import ru.gidravpn.hydra.ui.theme.ThemeMode
import ru.gidravpn.hydra.vpn.core.ByeDpiSidecar
import ru.gidravpn.hydra.vpn.dns.DnsProxyRuntime
import ru.gidravpn.hydra.vpn.HydraVpnService
import ru.gidravpn.hydra.vpn.VpnState
import ru.gidravpn.hydra.vpn.core.ConnectionState
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

class MainViewModel(app: Application) : AndroidViewModel(app) {
    /**
     * Все корутины вьюмодели идут через safeLaunch: у viewModelScope нет своего
     * обработчика, и любое исключение из Room/DataStore (переполненный диск,
     * повреждённая база) роняло процесс прямо из фонового сохранения настройки.
     * Теперь оно попадает в журнал, а приложение продолжает работать.
     */
    private fun safeLaunch(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit,
    ) = viewModelScope.launch(context) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            VpnState.log("Ошибка: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private val repo = ServerRepository(app)
    private val splitRepo = SplitTunnelRepository(app)
    private val themeRepo = ThemeRepository(app)
    private val engineRepo = EngineRepository(app)
    private val vpnSettingsRepo = VpnSettingsRepository(app)
    private val routingRepo = RoutingRepository(app)

    val themeMode: StateFlow<ThemeMode> = themeRepo.mode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.AMBIENT)

    // ----- 0.8.7: «Hail Hydra» (ZOLA-OS) -----

    private val _hailHydra = MutableStateFlow(HailHydra.State())
    val hailHydra: StateFlow<HailHydra.State> = _hailHydra.asStateFlow()
    private var tapExpiryJob: kotlinx.coroutines.Job? = null

    /** init-блок — в конце класса (после объявлений killSwitch/logs/state/servers): см. initHailHydra(). */
    private fun initHailHydra() {
        // 1) Сохранённое состояние «Hail Hydra» (кримсон + владение Паранойей); диалог и счётчик — только в памяти.
        safeLaunch {
            themeRepo.hailHydra.collect { saved ->
                val cur = _hailHydra.value
                val next = saved.toState().copy(dialog = cur.dialog, taps = cur.taps)
                if (next != cur) _hailHydra.value = next
            }
        }
        // 2) Пользователь сам выключил Kill Switch в настройках (реальный переход true → false по данным DataStore,
        //    а не синтетическое начальное значение StateFlow) — режим больше Паранойей не «владеет».
        safeLaunch {
            var prev: Boolean? = null
            vpnSettingsRepo.killSwitch.collect { on ->
                val before = prev
                prev = on
                if (before == true && !on && _hailHydra.value.paranoiaOwned) {
                    _hailHydra.value = _hailHydra.value.copy(paranoiaOwned = false)
                    themeRepo.setHailHydra(_hailHydra.value.toPersistent())
                }
            }
        }
    }

    /** Пять касаний эмблемы ZOLA-OS: багровый режим + явное предложение включить Kill Switch «Паранойя». */
    fun onZolaEmblemTap() {
        val before = _hailHydra.value.crimson
        val t = HailHydra.reduce(_hailHydra.value, HailHydra.Action.Tap(killSwitch.value))
        applyHailHydra(t)
        tapExpiryJob?.cancel()
        if (t.state.taps > 0 && t.state.dialog == HailHydra.Dialog.NONE) {
            tapExpiryJob = safeLaunch {
                kotlinx.coroutines.delay(HailHydra.TAP_WINDOW_MS)
                applyHailHydra(HailHydra.reduce(_hailHydra.value, HailHydra.Action.TapExpired))
            }
        }
        // В журнал — только реальная смена режима (включён/выключен), а не каждое касание.
        if (t.state.crimson != before) {
            VpnState.log(if (t.state.crimson) "ZOLA-OS: Hail Hydra — багровый режим включён" else "ZOLA-OS: Hail Hydra — багровый режим выключен")
        }
    }

    fun confirmHailHydra() {
        val t = HailHydra.reduce(_hailHydra.value, HailHydra.Action.Confirm)
        applyHailHydra(t)
        if (t.effect == HailHydra.Effect.EnableKillSwitch) {
            setKillSwitch(true)
            VpnState.log("ZOLA-OS: Kill Switch «Паранойя» включён пользователем")
        } else if (t.effect == HailHydra.Effect.DisableKillSwitch) {
            setKillSwitch(false)
            VpnState.log("ZOLA-OS: Kill Switch «Паранойя» отключён пользователем")
        }
    }

    fun declineHailHydra() = applyHailHydra(HailHydra.reduce(_hailHydra.value, HailHydra.Action.Decline))

    /** Явное выключение багрового режима из настроек или с главного экрана; Паранойю без спроса не трогает. */
    fun turnOffHailHydra() = applyHailHydra(HailHydra.reduce(_hailHydra.value, HailHydra.Action.TurnOff))

    /**
     * Второй вход (0.8.7): активационная фраза или кодовое слово в поле ввода. Только распознаёт ввод и открывает
     * **тот же явный диалог**, что и пять касаний эмблемы; ничего не включает. Вне темы Zola — сигнал игнорируется.
     */
    fun onLoreInput(text: String) {
        if (!LorePhrases.isActivationPhrase(text)) return
        safeLaunch {
            if (!ru.gidravpn.hydra.data.model.ZolaPalette.isZola(themeMode.value.name)) return@safeLaunch
            applyHailHydra(HailHydra.reduce(_hailHydra.value, HailHydra.Action.Activate))
        }
    }

    private fun applyHailHydra(t: HailHydra.Transition) {
        _hailHydra.value = t.state
        safeLaunch { themeRepo.setHailHydra(t.state.toPersistent()) }
    }

    // ----- 0.8.7: живая консоль ZOLA-OS (только реальные события) -----

    private val _zolaConsole = MutableStateFlow<List<ZolaConsole.Line>>(emptyList())
    val zolaConsole: StateFlow<List<ZolaConsole.Line>> = _zolaConsole.asStateFlow()

    /** init-блок — в конце класса: см. initZolaConsole(). */
    private fun initZolaConsole() {
        // Лента консоли кормится только реальными потоками: журналом VpnState, сменой состояния и списком серверов.
        // Новые строки журнала ищем по содержимому, а не по размеру: журнал ограничен 500 строк и может быть очищен.
        safeLaunch {
            var prev: List<String> = emptyList()
            logs.collect { list ->
                val fresh = when {
                    prev.isEmpty() -> emptyList() // первый снимок — не событие, а история
                    list.size >= prev.size && list.subList(0, prev.size) == prev -> list.subList(prev.size, list.size)
                    else -> emptyList() // журнал очищен или усечён — новых строк нет
                }
                prev = list
                if (fresh.isNotEmpty()) {
                    _zolaConsole.update { cur -> fresh.fold(cur) { acc, line -> ZolaConsole.reduce(acc, ZolaConsole.Event.Log(line)) } }
                }
            }
        }
        safeLaunch {
            var prev: ConnectionState? = null
            state.collect { s ->
                if (prev != null && prev != s) {
                    _zolaConsole.update { ZolaConsole.reduce(it, ZolaConsole.Event.State(s.name, activeServer.value?.name)) }
                }
                prev = s
            }
        }
        safeLaunch {
            var prevCount = -1
            servers.collect { list ->
                if (prevCount >= 0 && list.size != prevCount) {
                    _zolaConsole.update { ZolaConsole.reduce(it, ZolaConsole.Event.Servers(list.size)) }
                }
                prevCount = list.size
            }
        }
    }

    /**
     * «Журнал наблюдений» дока — те же реальные события, что кормят бегущую строку (`LoreDock.kt`): синхронизация
     * подписки, итог обновления geo-баз и проверки обновлений. Отдельный init-блок в конце класса: `importMessage`
     * и `refreshingSubs` объявлены ниже [initZolaConsole] и в момент его работы ещё не созданы.
     */
    private fun initZolaJournal() {
        safeLaunch {
            importMessage
                .drop(1)
                .filter { !it.isNullOrBlank() && refreshingSubs.value.isNotEmpty() }
                .collect { msg -> journal(msg!!) }
        }
        safeLaunch {
            val app = getApplication<Application>()
            geoUi.map { it.message }.distinctUntilChanged().collect { msg ->
                if (!msg.isNullOrBlank()) journal(app.getString(ru.gidravpn.hydra.R.string.dock_geo_update, msg))
            }
        }
        safeLaunch {
            val app = getApplication<Application>()
            var prev: UpdateUi? = null
            update.collect { u ->
                val changed = u != prev
                prev = u
                if (!changed) return@collect
                val text = when (u) {
                    UpdateUi.UpToDate -> app.getString(ru.gidravpn.hydra.R.string.dock_update_up_to_date)
                    is UpdateUi.Available -> app.getString(ru.gidravpn.hydra.R.string.dock_update_available, u.release.version)
                    is UpdateUi.Failed -> app.getString(ru.gidravpn.hydra.R.string.dock_update_failed, u.reason)
                    UpdateUi.Checking, UpdateUi.Idle -> null
                }
                if (text != null) {
                    journal(app.getString(ru.gidravpn.hydra.R.string.dock_update_check, updateChannel.value.name.lowercase(), text))
                }
            }
        }
    }

    /** Дописать реальную строку «Журнала наблюдений» в консоль (лента ограничена [ZolaConsole.MAX_LINES]). */
    private fun journal(line: String) {
        _zolaConsole.update { ZolaConsole.reduce(it, ZolaConsole.Event.Journal(line)) }
    }

    /** Выбранный ярлык рабочего стола: по умолчанию базовый, либо «следовать за темой», либо один из вариантов. */
    val launcherIcon: StateFlow<LauncherIconChoice> = themeRepo.launcherIcon
        .stateIn(viewModelScope, SharingStarted.Eagerly, LauncherIconChoice.AMBIENT)

    fun setThemeMode(mode: ThemeMode) = safeLaunch {
        themeRepo.setMode(mode)
        // No-op, если ярлык не следует за темой и alias уже нужный.
        LauncherIcon.apply(getApplication(), launcherIcon.value, mode)
    }

    fun setLauncherIcon(choice: LauncherIconChoice) = safeLaunch {
        themeRepo.setLauncherIcon(choice)
        LauncherIcon.apply(getApplication(), choice, themeMode.value)
    }

    // Хотспот-прокси (Фаза 6f)
    private val hotspotRepo = ru.gidravpn.hydra.data.repository.HotspotRepository(app)
    val hotspot: StateFlow<ru.gidravpn.hydra.data.model.HotspotSettings> = hotspotRepo.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.HotspotSettings())
    fun setHotspotEnabled(enabled: Boolean) = safeLaunch { hotspotRepo.setEnabled(enabled) }
    fun setHotspotPort(port: Int) = safeLaunch { hotspotRepo.setPort(port) }
    fun setHotspotCredentials(user: String, password: String) =
        safeLaunch { hotspotRepo.setCredentials(user, password) }
    fun regenerateHotspotPassword() = safeLaunch { hotspotRepo.regeneratePassword() }

    /** Xray Core вместо sing-box для VLESS/VMess/Trojan/SS (см. NativeCoreFactory). */
    val preferXray: StateFlow<Boolean> = engineRepo.preferXray
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setPreferXray(enabled: Boolean) = safeLaunch { engineRepo.setPreferXray(enabled) }

    /** Тумблеры ядер (0.6.22), по умолчанию все включены. */
    val engineToggles: StateFlow<ru.gidravpn.hydra.data.model.EngineToggles> = engineRepo.toggles
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.EngineToggles())

    fun setEngineEnabled(kind: ru.gidravpn.hydra.data.model.EngineToggles.Kind, enabled: Boolean) =
        safeLaunch { engineRepo.setEnabled(kind, enabled) }

    // ----- Фаза 6b: безопасность соединения -----

    val killSwitch: StateFlow<Boolean> = vpnSettingsRepo.killSwitch
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setKillSwitch(enabled: Boolean) = safeLaunch { vpnSettingsRepo.setKillSwitch(enabled) }

    val autoReconnect: StateFlow<Boolean> = vpnSettingsRepo.autoReconnect
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setAutoReconnect(enabled: Boolean) = safeLaunch { vpnSettingsRepo.setAutoReconnect(enabled) }

    val appThroughVpn: StateFlow<Boolean> = vpnSettingsRepo.appThroughVpn
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setAppThroughVpn(enabled: Boolean) = safeLaunch { vpnSettingsRepo.setAppThroughVpn(enabled) }

    val autoConnectOnAppStart: StateFlow<Boolean> = vpnSettingsRepo.autoConnectOnAppStart
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setAutoConnectOnAppStart(enabled: Boolean) = safeLaunch { vpnSettingsRepo.setAutoConnectOnAppStart(enabled) }

    val autoConnectOnBoot: StateFlow<Boolean> = vpnSettingsRepo.autoConnectOnBoot
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun setAutoConnectOnBoot(enabled: Boolean) = safeLaunch { vpnSettingsRepo.setAutoConnectOnBoot(enabled) }

    // ----- Фаза 6c: DNS и geoip-маршрутизация -----

    val dnsProvider: StateFlow<DnsProvider> = routingRepo.dnsProvider
        .stateIn(viewModelScope, SharingStarted.Eagerly, DnsProvider.CLOUDFLARE)
    fun setDnsProvider(provider: DnsProvider) = safeLaunch { routingRepo.setDnsProvider(provider) }

    // ----- Блокировка рекламы (0.8.7): отдельный экран, см. AdBlockScreen -----

    val dnsAdblock: StateFlow<Boolean> = routingRepo.dnsAdblock.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val adblockMode: StateFlow<ru.gidravpn.hydra.data.model.AdBlockMode> = routingRepo.adblockMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.AdBlockMode.RULE_SET)

    /**
     * Переключение при подключённом туннеле пересобирает конфиг и переподключает его тем же путём,
     * что и правки split tunneling ([reapplySplitIfConnected]). Если переподключение не удалось,
     * старый туннель продолжает работать без правила — и экран покажет «правил ещё нет
     * в работающем соединении» (статус берётся из [VpnState.adBlockActive], а не из переключателя).
     */
    fun setDnsAdblock(enabled: Boolean) = safeLaunch {
        val was = routingRepo.dnsAdblock.firstOrNull() ?: false
        if (was == enabled) return@safeLaunch
        routingRepo.setDnsAdblock(enabled)
        VpnState.log(if (enabled) "Блокировка рекламы включена" else "Блокировка рекламы выключена")
        reapplySplitIfConnected()
    }

    /**
     * Переключение режима блокировки (rule_set ↔ «Полный фильтр (dnsproxy)», 0.8.7). При активном
     * туннеле переподключает его тем же путём, что и [setDnsAdblock], чтобы правило сменилось.
     */
    fun setAdblockMode(mode: ru.gidravpn.hydra.data.model.AdBlockMode) = safeLaunch {
        val was = routingRepo.adblockMode.firstOrNull() ?: ru.gidravpn.hydra.data.model.AdBlockMode.RULE_SET
        if (was == mode) return@safeLaunch
        routingRepo.setAdblockMode(mode)
        VpnState.log("Режим блокировки рекламы: ${if (mode == ru.gidravpn.hydra.data.model.AdBlockMode.DNSPROXY) "Полный фильтр (dnsproxy)" else "rule_set (sing-box)"}")
        reapplySplitIfConnected()
    }



    val dnsCustomAddress: StateFlow<String> = routingRepo.dnsCustomAddress
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    fun setDnsCustomAddress(address: String) = safeLaunch { routingRepo.setDnsCustomAddress(address) }

    val geoRoutingMode: StateFlow<GeoRoutingMode> = routingRepo.geoRoutingMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, GeoRoutingMode.OFF)
    fun setGeoRoutingMode(mode: GeoRoutingMode) = safeLaunch { routingRepo.setGeoRoutingMode(mode) }

    val geoCountries: StateFlow<Set<String>> = routingRepo.geoCountries
        .stateIn(viewModelScope, SharingStarted.Eagerly, setOf("ru"))
    fun toggleGeoCountry(code: String) = safeLaunch {
        val current = geoCountries.value
        routingRepo.setGeoCountries(if (code in current) current - code else current + code)
    }

    /** Страны с IP-базой и (подмножество) с доменной — для экрана выбора. */
    val geoAvailable: List<String> by lazy { ru.gidravpn.hydra.data.subscription.GeoAssets.availableCountries(getApplication()) }
    val geoWithDomains: Set<String> by lazy { ru.gidravpn.hydra.data.subscription.GeoAssets.countriesWithDomains(getApplication()) }

    val mtu: StateFlow<ru.gidravpn.hydra.data.model.MtuPreset> = routingRepo.mtu
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.MtuPreset.AUTO)
    fun setMtu(preset: ru.gidravpn.hydra.data.model.MtuPreset) = safeLaunch { routingRepo.setMtu(preset) }

    val tlsFragment: StateFlow<ru.gidravpn.hydra.data.model.TlsFragmentMode> = routingRepo.tlsFragment
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.TlsFragmentMode.OFF)
    fun setTlsFragment(mode: ru.gidravpn.hydra.data.model.TlsFragmentMode) =
        safeLaunch { routingRepo.setTlsFragment(mode) }

    // ----- Фаза 8: IPv6, профили маршрутизации, приватность, обновления -----

    private val privacyRepo = ru.gidravpn.hydra.data.repository.PrivacyRepository(app)
    private val profilesRepo = ru.gidravpn.hydra.data.repository.RoutingProfilesRepository(app)

    val ipv6Mode: StateFlow<ru.gidravpn.hydra.data.model.Ipv6Mode> = routingRepo.ipv6Mode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.Ipv6Mode.BLOCK)
    fun setIpv6Mode(mode: ru.gidravpn.hydra.data.model.Ipv6Mode) = safeLaunch { routingRepo.setIpv6Mode(mode) }

    val routingProfiles: StateFlow<List<ru.gidravpn.hydra.data.repository.RoutingProfilesRepository.Profile>> =
        profilesRepo.profiles.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun saveRoutingProfile(name: String) = safeLaunch {
        if (name.isBlank()) return@safeLaunch
        profilesRepo.saveCurrent(name)
        VpnState.log("Профиль маршрутизации «${name.trim()}» сохранён")
    }
    /** Применить профиль; при поднятом туннеле — переподключение, как при правке split-правил. */
    fun applyRoutingProfile(p: ru.gidravpn.hydra.data.repository.RoutingProfilesRepository.Profile) = safeLaunch {
        profilesRepo.apply(p)
        VpnState.log("Профиль маршрутизации «${p.name}» применён")
        reapplySplitIfConnected()
    }
    fun deleteRoutingProfile(name: String) = safeLaunch { profilesRepo.delete(name) }

    val appLock: StateFlow<Boolean?> = privacyRepo.appLock.map<Boolean, Boolean?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun setAppLock(enabled: Boolean) = safeLaunch { privacyRepo.setAppLock(enabled) }

    val hideSecrets: StateFlow<Boolean> = privacyRepo.hideSecrets
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setHideSecrets(enabled: Boolean) = safeLaunch { privacyRepo.setHideSecrets(enabled) }

    val updateCheckEnabled: StateFlow<Boolean> = privacyRepo.updateCheck
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setUpdateCheck(enabled: Boolean) = safeLaunch { privacyRepo.setUpdateCheck(enabled) }

    val updateChannel: StateFlow<ru.gidravpn.hydra.update.UpdateChannel> = privacyRepo.updateChannel
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.update.UpdateChannel.STABLE)
    /** Смена канала сразу проверяет обновления этого канала. */
    fun setUpdateChannel(c: ru.gidravpn.hydra.update.UpdateChannel) = safeLaunch {
        privacyRepo.setUpdateChannel(c)
        checkForUpdates(manual = true)
    }

    /** Состояние проверки обновлений для экрана «О приложении» и плашки на главном. */
    sealed interface UpdateUi {
        data object Idle : UpdateUi
        data object Checking : UpdateUi
        data object UpToDate : UpdateUi
        data class Available(val release: ru.gidravpn.hydra.data.update.UpdateChecker.Release) : UpdateUi
        data class Failed(val reason: String) : UpdateUi
    }
    private val _update = MutableStateFlow<UpdateUi>(UpdateUi.Idle)
    val update: StateFlow<UpdateUi> = _update.asStateFlow()
    fun dismissUpdate() { _update.value = UpdateUi.Idle }
    /** Идёт загрузка обновления: 0..1; null — не идёт. */
    private val _updateProgress = MutableStateFlow<Float?>(null)
    val updateProgress: StateFlow<Float?> = _updateProgress.asStateFlow()

    /** Скачать APK (SHA-256 сверяется) и открыть системный установщик. */
    fun installUpdate(release: ru.gidravpn.hydra.data.update.UpdateChecker.Release) = safeLaunch {
        if (_updateProgress.value != null) return@safeLaunch
        val app = getApplication<Application>()
        _updateProgress.value = 0f
        try {
            when (ru.gidravpn.hydra.data.update.AppUpdater.downloadAndInstall(app, release) { _updateProgress.value = it }) {
                ru.gidravpn.hydra.data.update.AppUpdater.Result.NEEDS_PERMISSION ->
                    _importMessage.value = app.getString(ru.gidravpn.hydra.R.string.upd_need_permission)
                ru.gidravpn.hydra.data.update.AppUpdater.Result.NO_FILE ->
                    _importMessage.value = app.getString(ru.gidravpn.hydra.R.string.upd_no_file)
                ru.gidravpn.hydra.data.update.AppUpdater.Result.INSTALLER_OPENED -> {}
            }
        } catch (e: Exception) {
            _importMessage.value = app.getString(ru.gidravpn.hydra.R.string.upd_install_failed, e.message ?: e.javaClass.simpleName)
        } finally {
            _updateProgress.value = null
        }
    }


    /** [manual] — по кнопке; иначе не чаще раза в сутки и только если проверка включена. */
    fun checkForUpdates(manual: Boolean) = safeLaunch {
        if (!manual) {
            if (privacyRepo.updateCheck.first() != true) return@safeLaunch
            val last = privacyRepo.lastUpdateCheck.first()
            if (System.currentTimeMillis() - last < 24 * 3_600_000L) return@safeLaunch
        }
        _update.value = UpdateUi.Checking
        val channel = privacyRepo.updateChannel.first()
        _update.value = runCatching { ru.gidravpn.hydra.data.update.UpdateChecker.latest(channel) }.fold(
            onSuccess = { r ->
                privacyRepo.markUpdateChecked(System.currentTimeMillis())
                if (ru.gidravpn.hydra.data.update.UpdateChecker.isNewer(r.version, ru.gidravpn.hydra.BuildConfig.VERSION_NAME))
                    UpdateUi.Available(r)
                else if (manual) UpdateUi.UpToDate else UpdateUi.Idle
            },
            onFailure = { if (manual) UpdateUi.Failed(it.message ?: it.javaClass.simpleName) else UpdateUi.Idle },
        )
    }

    /** Системный Always-on VPN: (включён, блокировка без VPN) — из работающего сервиса. */
    val alwaysOn = VpnState.alwaysOn

    val servers: StateFlow<List<ServerProfile>> = repo.allServers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val subscriptions: StateFlow<List<Subscription>> = repo.allSubscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val splitTunnel: StateFlow<SplitTunnel> = splitRepo.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SplitTunnel())

    private var splitReapplyJob: kotlinx.coroutines.Job? = null

    /**
     * Настройки split tunneling читаются при подъёме туннеля. Если VPN уже включён,
     * без перезапуска изменение выглядело как «не работает» — поэтому после серии
     * правок (дебаунс 1,2 с) туннель перезапускается на текущем сервере.
     */
    private fun reapplySplitIfConnected() {
        splitReapplyJob?.cancel()
        splitReapplyJob = safeLaunch {
            kotlinx.coroutines.delay(1200)
            if (state.value != ConnectionState.CONNECTED) return@safeLaunch
            val server = selectedServer.value ?: return@safeLaunch
            VpnState.log("Split tunneling: настройки изменены — переподключение")
            startTunnelWith(server)
        }
    }

    fun setSplitMode(mode: SplitTunnelMode) = safeLaunch {
        splitRepo.setMode(mode)
        VpnState.log("Split tunneling: режим ${mode.name}")
        reapplySplitIfConnected()
    }

    /**
     * Пресет «Российские приложения напрямую» (0.7.11): режим «все, кроме выбранных» и в исключения — установленные банки и
     * госуслуги ([RuAppsPreset]). Уже выбранное не трогаем. [onDone] получает число найденных приложений (0 — режим не менялся).
     */
    fun applyRuAppsPreset(installed: List<String>, onDone: (Int) -> Unit) = safeLaunch {
        val found = ru.gidravpn.hydra.data.model.RuAppsPreset.presentIn(installed)
        if (found.isNotEmpty()) {
            splitRepo.setPackages(splitRepo.settings.first().packages + found)
            splitRepo.setMode(SplitTunnelMode.EXCLUDE)
            VpnState.log("Split tunneling: пресет «Российские приложения напрямую» — ${found.size} шт.")
            reapplySplitIfConnected()
        }
        onDone(found.size)
    }

    // ----- 0.7.13: обход DPI, правила «что → через какой выход», цепочки -----

    val routeConfig: StateFlow<RouteConfig> = routingRepo.routeConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RouteConfig())

    /**
     * Изменения настроек хранилища маршрутизации — по очереди и по данным из самого хранилища, а не из кэшей
     * [routeConfig] / [geoSettings]: `WhileSubscribed`-кэш до первого подписчика держит значения по умолчанию, и пресет
     * «Заблокированное в РФ → обход DPI», нажатый до открытия экрана geo-баз, перезаписывал сохранённые настройки.
     */
    private val routingEdits = kotlinx.coroutines.sync.Mutex()

    private fun updateRoutes(change: (RouteConfig) -> RouteConfig) = safeLaunch {
        routingEdits.withLock { routingRepo.setRouteConfig(change(routingRepo.routeConfig.first())) }
        reapplySplitIfConnected()
    }

    fun setDpi(change: (DpiSettings) -> DpiSettings) = updateRoutes { it.copy(dpi = change(it.dpi)) }
    /** TG WS через Cloudflare (0.8.5): домен CfProxy и домены своих Worker'ов. */
    fun setTgWsCloudflare(cf: ru.gidravpn.hydra.data.tgws.TgWsCloudflare) = updateRoutes { it.copy(tgws = cf) }
    /** Настройки подбора стратегии (0.7.15): пауза, число запросов, параллельность, таймаут, списки доменов, свои стратегии. */
    fun setProbe(change: (ru.gidravpn.hydra.data.dpi.DpiProbeSettings) -> ru.gidravpn.hydra.data.dpi.DpiProbeSettings) = setDpi { it.copy(probe = change(it.probe)) }
    fun addRouteRule(rule: RouteRule) = updateRoutes { it.copy(rules = it.rules + rule) }
    fun removeRouteRule(rule: RouteRule) = updateRoutes { it.copy(rules = it.rules - rule) }
    fun addRouteGroup(g: ru.gidravpn.hydra.data.routing.RouteGroup) = updateRoutes { it.copy(groups = it.groups.filterNot { x -> x.tag == g.tag } + g) }
    fun removeRouteGroup(g: ru.gidravpn.hydra.data.routing.RouteGroup) = updateRoutes { it.copy(groups = it.groups - g) }

    /**
     * Пресет «Заблокированное в РФ → обход DPI»: правила geosite/geoip набора ru-blocked на выход «dpi» и включённый обход DPI.
     * Наборы берутся у runetfreedom (в других источниках их нет) — они добавляются как свои источники geo-баз и скачиваются сразу.
     */
    fun applyBlockedRuPreset() = safeLaunch {
        routingEdits.withLock {
            routingRepo.setGeoSettings(routingRepo.geoSettings.first().withRuBlockedSources())
            routingRepo.setRouteConfig(routingRepo.routeConfig.first().let {
                it.copy(
                    dpi = it.dpi.copy(enabled = true),
                    rules = (it.rules + listOf(
                        RouteRule(ru.gidravpn.hydra.data.routing.RouteKind.GEOSITE, GeoSettings.RU_BLOCKED, ru.gidravpn.hydra.data.routing.RouteTarget.DPI),
                        RouteRule(ru.gidravpn.hydra.data.routing.RouteKind.GEOIP, GeoSettings.RU_BLOCKED, ru.gidravpn.hydra.data.routing.RouteTarget.DPI),
                    )).distinct(),
                )
            })
        }
        updateGeoNow()
    }

    /** Пресет «Telegram через WebSocket» (0.7.14): подсети Telegram → выход «tgws»; повторное нажатие снимает. */
    fun toggleTgWsPreset() {
        val rules = ru.gidravpn.hydra.data.tgws.TgWsPreset.rules()
        updateRoutes {
            if (ru.gidravpn.hydra.data.tgws.TgWsPreset.isApplied(it.rules)) it.copy(rules = it.rules - rules.toSet())
            else it.copy(rules = (it.rules + rules).distinct())
        }
    }

    /** «Пустить этот сервер через …»: `dpi`, `node-<id>` или null. */
    fun setServerVia(server: ServerProfile, via: String?) = safeLaunch {
        repo.save(withVia(server, via))
        reapplySplitIfConnected()
    }

    /** Профиль «Обход DPI» (без VPN): трафик выходит напрямую, но «порезанным» движком [engine]. */
    fun addByeDpiProfile(strategy: String, engine: DpiEngine = routeConfig.value.dpi.engine) = safeLaunch {
        repo.save(ByeDpiLink.profile("Обход DPI", strategy, engine))
        VpnState.log("Добавлен профиль «Обход DPI»")
    }

    /** Состояние мастера подбора: [baseline] — как открывается всё без обхода, [results] — лучшие на данный момент. */
    data class DpiProbeUi(
        val running: Boolean = false, val done: Int = 0, val total: Int = 0,
        val baseline: DpiProbe.Result? = null, val results: List<DpiProbe.Result> = emptyList(),
        val finished: Boolean = false, val error: String? = null,
        /** Группы, заблокированные по IP: не открываются ни с одной стратегией и не отвечают даже по TCP. */
        val ipBlocked: Set<String> = emptySet(),
        /** Группы, чьи домены не разрешаются в IP-адреса. */
        val unresolved: Set<String> = emptySet(),
        /** Группы, где DNS отдаёт только «пустые» адреса — провайдер подменяет DNS. */
        val dnsHijack: Set<String> = emptySet(),
        /** 0.8.6: ни один адрес сайта из системного DNS не совпадает с ответом публичного DNS — провайдер может подменять DNS (`check_dns_spoof`). */
        val dnsMismatch: Set<String> = emptySet(),
        /** Группы, где закрытый по HTTPS сайт по обычному HTTP отвечает редиректом на чужой домен — DPI подменяет ответ. */
        val httpRedirect: Set<String> = emptySet(),
        /** 0.8.6 (blockcheck2): закрытый сайт открывается с чужим адресом — блокировка по IP, а не по имени (`check_dpi_ip_block`). */
        val ipSubstituted: Set<String> = emptySet(),
        /** 0.8.6: адреса отвечают, чистый домен до них доходит, а закрытый — нет даже с чужим адресом — блокировка по имени (SNI). */
        val sniBlock: Set<String> = emptySet(),
        /** 0.8.6: закрытый без обхода сайт открывается по принудительному TLS 1.2 / TLS 1.3. */
        val tls12Opens: Set<String> = emptySet(), val tls13Opens: Set<String> = emptySet(),
        /** 0.8.6: эталонный сайт не открывается без обхода — проверка подмены IP пропущена. */
        val cleanUnavailable: Boolean = false,
        /** 0.8.6: проверки, которых не умеет платформа. */
        val unavailable: Set<DpiProbe.Protocol> = emptySet(),
        /** Движок, на котором найдены [results]: его получают «Использовать» и «Сохранить профилем», даже если движок в настройках уже сменили. */
        val engine: DpiEngine = DpiEngine.BYEDPI,
    )
    private val _probe = MutableStateFlow(DpiProbeUi())
    val dpiProbe = _probe.asStateFlow()
    private var probeJob: kotlinx.coroutines.Job? = null

    /**
     * Мастер подбора обхода: [groups] — что разблокировать (ключи [DpiStrategies.SITES]), [extraSite] — свой сайт,
     * [level] — уровень скана (blockcheck2 `SCANLEVEL`, 0.8.6): быстро — первые [DpiProbe.QUICK], стандартно — все готовые,
     * принудительно — все со сканом TTL и без остановки на первой удаче; [protocol] — как обращаться к сайтам.
     * Лучшие результаты копятся в [dpiProbe].
     */
    fun probeDpi(extraSite: String, level: ru.gidravpn.hydra.data.dpi.DpiScanLevel, protocol: DpiProbe.Protocol) {
        if (probeJob?.isActive == true) return
        probeJob = safeLaunch {
            val ctx = getApplication<Application>()
            val dpi = routeConfig.value.dpi
            val ps = dpi.probe
            // Списки и стратегии — из настроек подбора (0.7.15): встроенные и свои списки доменов, свой список стратегий.
            val sites = LinkedHashMap(ps.selectedSites())
            extraSite.trim().takeIf { it.isNotEmpty() }?.let { sites["custom"] = listOf(it) }
            if (sites.isEmpty()) sites["general"] = DpiStrategies.SITES.getValue("general")
            val own = ps.strategyLines().takeIf { ps.customStrategiesOn && it.isNotEmpty() }
            val list = own ?: DpiStrategies.list(dpi.engine, level)
            _probe.value = DpiProbeUi(running = true, total = list.size, engine = dpi.engine)
            val port = DpiSettings.PROBE_PORT
            try {
                val res = DpiProbe.run(list, sites, port,
                    timeoutMs = ps.timeoutSec * 1000, concurrency = ps.parallel, requests = ps.requests, delayMs = ps.delaySec * 1000L, sni = dpi.fakeSni,
                    engine = dpi.engine, level = level, protocol = protocol, cleanHost = ps.cleanHost,
                    start = { args -> ru.gidravpn.hydra.vpn.core.SocksProcess(ctx, dpi.engine.label, ByeDpiSidecar.binary(dpi.engine), args, port).also { it.start() } },
                    onBaseline = { b -> _probe.value = _probe.value.copy(baseline = b) },
                    onResult = { i, n, r ->
                        // Копим все результаты (не только тройку лучших): в окне их можно просмотреть целиком и выбрать любой.
                        _probe.value = _probe.value.copy(done = i, total = n, results = (_probe.value.results + r).sortedByDescending { it.ratio })
                    },
                    // Диагноз (0.8.6, логика blockcheck2): DNS, HTTP-редирект, TLS 1.2/1.3, блокировка по IP, неразрешающиеся домены, подмена IP.
                    onDiagnosed = { d -> _probe.value = _probe.value.copy(
                        ipBlocked = d.ipBlocked, unresolved = d.unresolved, dnsHijack = d.dnsHijack, dnsMismatch = d.dnsMismatch, httpRedirect = d.httpRedirect,
                        ipSubstituted = d.ipSubstituted, sniBlock = d.sniBlock, tls12Opens = d.tls12Opens, tls13Opens = d.tls13Opens,
                        cleanUnavailable = d.cleanUnavailable, unavailable = d.unavailable,
                        // Движок не запустился — это не «сайты закрыты».
                        error = d.engineFailed?.let { e -> getApplication<Application>().getString(ru.gidravpn.hydra.R.string.dpi_wiz_engine_failed, e) } ?: _probe.value.error,
                    ) })
                _probe.value = _probe.value.copy(running = false, finished = true, results = res)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _probe.value = DpiProbeUi(error = e.message ?: e.javaClass.simpleName, engine = dpi.engine)
            }
        }
    }

    /** Применить найденную стратегию: она станет стратегией обхода «напрямую» и будет включён сам обход. [engine] — движок, на котором она найдена. */
    fun useDpiStrategy(strategy: String, engine: DpiEngine = _probe.value.engine) = setDpi { it.copy(enabled = true, engine = engine, strategy = strategy) }

    fun cancelProbe() { probeJob?.cancel(); _probe.value = DpiProbeUi() }

    // ----- 0.7.13: geo-базы как динамический слой -----

    val geoSettings: StateFlow<GeoSettings> = routingRepo.geoSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GeoSettings())

    data class GeoUi(val busy: Boolean = false, val message: String? = null, val entries: List<GeoStore.Entry> = emptyList())
    private val _geo = MutableStateFlow(GeoUi())
    val geoUi = _geo.asStateFlow()

    fun refreshGeoEntries() {
        _geo.value = _geo.value.copy(entries = GeoAssets.store(getApplication()).entries())
    }

    fun setGeoSettings(change: (GeoSettings) -> GeoSettings) = safeLaunch {
        routingEdits.withLock { routingRepo.setGeoSettings(change(routingRepo.geoSettings.first())) }
    }

    /** Обновить сейчас; при поднятом туннеле — переподключиться, чтобы sing-box прочитал новые файлы. */
    fun updateGeoNow() {
        if (_geo.value.busy) return
        safeLaunch {
            _geo.value = _geo.value.copy(busy = true, message = null)
            val r = runCatching { GeoRuntime.update(getApplication(), onlyIfDue = false) }
            val msg = r.fold(
                onSuccess = { rep -> rep?.let { "+${it.installed} / =${it.unchanged} / ✕${it.failed}" } ?: "" },
                onFailure = { it.message ?: it.javaClass.simpleName },
            )
            _geo.value = GeoUi(false, msg, GeoAssets.store(getApplication()).entries())
            if (r.getOrNull()?.installed ?: 0 > 0) reapplySplitIfConnected()
        }
    }

    fun rollbackGeo(kind: GeoKind, name: String) = safeLaunch {
        GeoAssets.store(getApplication()).rollback(kind, name)
        refreshGeoEntries()
        reapplySplitIfConnected()
    }

    fun removeGeo(kind: GeoKind, name: String) = safeLaunch {
        GeoAssets.store(getApplication()).remove(kind, name)
        refreshGeoEntries()
        reapplySplitIfConnected()
    }

    fun toggleSplitApp(pkg: String) = safeLaunch {
        splitRepo.toggleApp(pkg)
        reapplySplitIfConnected()
    }

    fun setNetMode(mode: SplitTunnelMode) = safeLaunch { splitRepo.setNetMode(mode); reapplySplitIfConnected() }
    fun addNetRule(rule: NetworkRule) = safeLaunch { splitRepo.addNetRule(rule); reapplySplitIfConnected() }
    fun removeNetRule(rule: NetworkRule) = safeLaunch { splitRepo.removeNetRule(rule); reapplySplitIfConnected() }

    val state = VpnState.state
    val logs = VpnState.logs
    val stats = VpnState.stats
    val speed = VpnState.speed
    val activeServer = VpnState.activeServer
    val telegramProxy = VpnState.telegramProxy
    val telegramProxyError = VpnState.telegramProxyError
    val connectedSince = VpnState.connectedSince

    private val _selectedId = MutableStateFlow<Long?>(null)
    val selectedId = _selectedId.asStateFlow()

    init {
        initHailHydra()
        initZolaConsole()
        // Восстанавливаем выбор сервера между запусками — нужно и UI (чтобы
        // "Подключить" на первом экране сразу знал сервер), и autoConnectIfEnabled()
        // ниже; BootReceiver/HydraQsTileService читают то же значение напрямую
        // из VpnSettingsRepository, минуя эту viewmodel.
        safeLaunch {
            // Не перетираем выбор, если пользователь успел ткнуть сервер раньше.
            vpnSettingsRepo.lastServerId.firstOrNull()?.let { _selectedId.compareAndSet(null, it) }
        }
        safeLaunch {
            val n = repo.fixMislabeledAmnezia()
            if (n > 0) VpnState.log("Исправлен тип $n профилей: это AmneziaWG, а не WireGuard (параметры обфускации были в конфиге)")
        }
    }

    val selectedServer: StateFlow<ServerProfile?> =
        combine(servers, _selectedId) { list, id ->
            list.firstOrNull { it.id == id } ?: list.firstOrNull()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * Честный статус блокировки для экрана: по переключателю, режиму, сборке, ядру и реально работающему
     * правилу. Для «Полного фильтра (dnsproxy)» работающее правило — это готовый сайдкар (DnsProxyRuntime):
     * упавший или не запущенный — не «работает», даже если туннель поднят.
     */
    private val adBlockStatusRaw = combine(
        dnsAdblock, adblockMode, state, VpnState.activeServer, selectedServer, VpnState.adBlockActive, DnsProxyRuntime.stateFlow,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val enabled = arr[0] as Boolean
        val mode = arr[1] as ru.gidravpn.hydra.data.model.AdBlockMode
        val conn = arr[2] as ConnectionState
        val active = arr[3] as ru.gidravpn.hydra.data.model.ServerProfile?
        val selected = arr[4] as ru.gidravpn.hydra.data.model.ServerProfile?
        val activeInConfig = arr[5] as Boolean
        val sidecar = arr[6] as ru.gidravpn.hydra.vpn.dns.DnsProxyState
        adBlockStatusOf(enabled, mode, conn, active, selected, activeInConfig, sidecar)
    }

    val adBlockStatus: StateFlow<ru.gidravpn.hydra.data.model.AdBlockStatus> = adBlockStatusRaw
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.model.AdBlockStatus.OFF)

    // Событие: нужно системное согласие на VPN. Активити ловит и запускает consent.
    private val _requestPermission = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val requestPermission = _requestPermission.asSharedFlow()

    /**
     * Выбор сервера в списке. Если соединение уже активно (или устанавливается),
     * сразу переключает туннель на новый сервер — VPN-consent уже выдан, повторный
     * запрос не нужен, поэтому идём напрямую через startTunnelWith(), минуя toggle().
     */
    fun select(id: Long) {
        _selectedId.value = id
        safeLaunch { vpnSettingsRepo.setLastServerId(id) }
        if (state.value == ConnectionState.CONNECTED || state.value == ConnectionState.CONNECTING || state.value == ConnectionState.RECONNECTING) {
            servers.value.firstOrNull { it.id == id }?.let { startTunnelWith(it) }
        }
    }

    /**
     * Автоподключение при холодном старте приложения — вызывается из
     * MainActivity.onCreate() ровно один раз (savedInstanceState == null).
     * Работает только если VPN-согласие уже выдавалось раньше (VpnService.prepare
     * вернёт null): без этого пришлось бы дёргать системный consent-диалог сразу
     * при открытии приложения, что не отличить от обычного запуска пользователем.
     */
    fun autoConnectIfEnabled() = safeLaunch {
        if (vpnSettingsRepo.autoConnectOnAppStart.firstOrNull() != true) return@safeLaunch
        if (state.value != ConnectionState.DISCONNECTED) return@safeLaunch
        val id = vpnSettingsRepo.lastServerId.firstOrNull() ?: return@safeLaunch
        val server = repo.byId(id) ?: return@safeLaunch
        _selectedId.value = id
        val ctx = getApplication<Application>()
        if (VpnService.prepare(ctx) == null) startTunnelWith(server)
    }

    private var tunnelStartedAt = 0L

    fun toggle() = safeLaunch {
        // Двойной тап по «Подключить» не должен тут же отменять только что начатое подключение.
        if (state.value == ConnectionState.CONNECTING && android.os.SystemClock.elapsedRealtime() - tunnelStartedAt < 1000) return@safeLaunch
        if (state.value == ConnectionState.CONNECTED || state.value == ConnectionState.CONNECTING || state.value == ConnectionState.RECONNECTING) {
            disconnect()
        } else {
            _requestPermission.tryEmit(Unit)   // активити проверит prepare() и вызовет startTunnel()
        }
    }

    fun startTunnel() {
        val server = selectedServer.value ?: run {
            VpnState.log("Ошибка: сервер не выбран"); return
        }
        startTunnelWith(server)
    }

    private fun startTunnelWith(server: ServerProfile) {
        tunnelStartedAt = android.os.SystemClock.elapsedRealtime()
        val ctx = getApplication<Application>()

        // Протоколы с Engine.UNAVAILABLE (сейчас таких нет) не запускаем. PPTP идёт через PptpCore (нужен root).
        if (server.protocol?.engine == Engine.UNAVAILABLE) {
            VpnState.log("${server.protocol?.displayName}: протокол недоступен на Android — используйте SSTP/L2TP/WireGuard")
            return
        }

        val intent = Intent(ctx, HydraVpnService::class.java).apply {
            action = HydraVpnService.ACTION_CONNECT
            putExtra(HydraVpnService.EXTRA_SERVER_ID, server.id)
        }
        // Как в BootReceiver и в плитке: если активити уже уходит в фон
        // (переключение сервера, автоподключение), Android 12+ отвечает
        // ForegroundServiceStartNotAllowedException. Голый вызов ронял UI.
        runCatching { ctx.startForegroundService(intent) }
            .onFailure {
                VpnState.log("Ошибка: система не дала стартовать подключение — ${it.javaClass.simpleName}")
            }
    }

    fun disconnect() {
        val ctx = getApplication<Application>()
        runCatching {
            ctx.startService(Intent(ctx, HydraVpnService::class.java)
                .apply { action = HydraVpnService.ACTION_DISCONNECT })
        }.onFailure {
            VpnState.log("Ошибка: отключение не отправлено сервису — ${it.javaClass.simpleName}")
        }
    }

    // ----- 0.8.6: вкладка WDTT -----

    /** Сохранён ли гость VK Teams: клиент держит креды гостя в файле кэша ([WdttArgs.CACHE_FILE_NAME]) около 8 часов. */
    private val _wdttGuestSaved = MutableStateFlow(guestCacheFile().exists())
    val wdttGuestSaved: StateFlow<Boolean> = _wdttGuestSaved.asStateFlow()

    private fun guestCacheFile(): File = File(getApplication<Application>().filesDir, WdttArgs.CACHE_FILE_NAME)

    /** Файл мог появиться или уйти во время подключения — вкладка обновляет признак при показе. */
    fun refreshWdttGuest() { _wdttGuestSaved.value = guestCacheFile().exists() }

    fun resetWdttGuest() = safeLaunch {
        runCatching { guestCacheFile().delete() }
        _wdttGuestSaved.value = guestCacheFile().exists()
        VpnState.log(getApplication<Application>().getString(ru.gidravpn.hydra.R.string.wdtt_guest_done))
    }

    /**
     * «Подключить / Отключить» на вкладке WDTT: тот же туннель, что и с Главной, — сервер WDTT выбирается и
     * подключается без создания чего-либо ещё (гостя VK Teams регистрирует сам клиент). VPN-согласие — как у toggle().
     */
    fun wdttToggle(server: ServerProfile?) {
        if (state.value != ConnectionState.DISCONNECTED && state.value != ConnectionState.ERROR) { disconnect(); return }
        if (server == null) return
        select(server.id)
        _requestPermission.tryEmit(Unit)
    }

    /** Сохранить готовый профиль (ручная форма с 0.8.0-rc4 идёт через ссылку и importAuto, см. AddServerDialog). */
    fun addServer(profile: ServerProfile) =
        safeLaunch {
            repo.save(profile)
            VpnState.log("Сервер \"${profile.name}\" добавлен")
        }

    // ----- 0.6.18: умный импорт (ссылка / подписка / .conf / QR / фото) -----

    private val _importMessage = MutableStateFlow<String?>(null)
    val importMessage = _importMessage.asStateFlow()
    fun dismissImportMessage() { _importMessage.value = null }

    /**
     * Принимает любой текст — клиент сам решает, серверы это или подписка. Несколько
     * фрагментов (несколько QR на снимке) обрабатываются по очереди, итог — одним сообщением.
     * [subName] — необязательное имя подписки от пользователя (иначе берётся из ссылки).
     */
    fun importAuto(texts: List<String>, subName: String? = null) = safeLaunch {
        val app = getApplication<Application>()
        fun s(id: Int, vararg a: Any) = app.getString(id, *a)
        if (texts.isEmpty()) { _importMessage.value = s(ru.gidravpn.hydra.R.string.import_no_qr); return@safeLaunch }
        val lines = mutableListOf<String>()
        for (text in texts) {
            when (val r = ru.gidravpn.hydra.data.subscription.ImportDetector.classify(text)) {
                is ru.gidravpn.hydra.data.subscription.ImportDetector.Result.SubscriptionUrl -> {
                    val name = subName?.takeIf { it.isNotBlank() } ?: r.nameHint
                    runCatching { repo.addSubscription(name, r.url) }.fold(
                        onSuccess = {
                            VpnState.log("Подписка \"$name\": импортировано $it серверов")
                            lines += s(ru.gidravpn.hydra.R.string.import_done_sub, name, it)
                        },
                        onFailure = {
                            val why = it.message ?: it.javaClass.simpleName
                            VpnState.log("Ошибка: подписка \"$name\" не загружена — $why")
                            lines += s(ru.gidravpn.hydra.R.string.import_fail_sub, name, why)
                        },
                    )
                }
                is ru.gidravpn.hydra.data.subscription.ImportDetector.Result.Servers -> {
                    // Имя, заданное пользователем (мастер «Мои серверы»), главнее имени из самого .conf/ссылки.
                    val named = if (r.profiles.size == 1 && !subName.isNullOrBlank()) r.profiles.map { it.copy(name = subName) } else r.profiles
                    val n = runCatching { repo.importProfiles(named) }.getOrDefault(0)
                    VpnState.log("Импортировано серверов: $n")
                    lines += if (n == 1) s(ru.gidravpn.hydra.R.string.import_done_one, named.first().name)
                    else s(ru.gidravpn.hydra.R.string.import_done_servers, n)
                }
                is ru.gidravpn.hydra.data.subscription.ImportDetector.Result.Unsupported ->
                    lines += s(when (r.reason) {
                        ru.gidravpn.hydra.data.subscription.ImportDetector.Reason.JSON_CONFIG -> ru.gidravpn.hydra.R.string.import_json_unsupported
                        ru.gidravpn.hydra.data.subscription.ImportDetector.Reason.HYDRA_LINK -> ru.gidravpn.hydra.R.string.import_hydra_link
                        else -> ru.gidravpn.hydra.R.string.import_unknown
                    })
                is ru.gidravpn.hydra.data.subscription.ImportDetector.Result.OpenFluxError ->
                    lines += when (r.code) {
                        "damaged", "case_changed", "bad_payload", "too_large", "not_link" -> s(ru.gidravpn.hydra.R.string.import_of_damaged)
                        "unsupported_version" -> s(ru.gidravpn.hydra.R.string.import_of_version)
                        "short_secret", "session_secret" -> s(ru.gidravpn.hydra.R.string.import_of_secret)
                        "stream_unsupported" -> s(ru.gidravpn.hydra.R.string.import_of_stream)
                        else -> s(ru.gidravpn.hydra.R.string.import_of_other, r.code)
                    }
                ru.gidravpn.hydra.data.subscription.ImportDetector.Result.Empty -> Unit
            }
        }
        _importMessage.value = lines.distinct().joinToString("\n").ifBlank { s(ru.gidravpn.hydra.R.string.import_unknown) }
    }

    /** Фото/скриншот из галереи: достаём все QR и отдаём умному импорту. */
    fun importFromImage(uri: android.net.Uri) = safeLaunch {
        val codes = ru.gidravpn.hydra.data.subscription.QrImageDecoder.decode(getApplication(), uri)
        importAuto(codes).join()
    }

    fun importLink(link: String) = safeLaunch {
        val p = runCatching { repo.importLink(link) }.getOrNull()
        VpnState.log(if (p != null) "Импортирован: ${p.name}" else "Не удалось разобрать ссылку")
    }

    fun addSubscription(name: String, url: String) = safeLaunch {
        // Причина отказа теперь видна: до 7e любая ошибка (нет сети, 404,
        // пустой ответ) превращалась в «импортировано 0 серверов».
        runCatching { repo.addSubscription(name, url) }.fold(
            onSuccess = { VpnState.log("Подписка \"$name\": импортировано $it серверов") },
            onFailure = { VpnState.log("Ошибка: подписка \"$name\" не загружена — ${it.message ?: it.javaClass.simpleName}") },
        )
    }

    fun delete(server: ServerProfile) = safeLaunch { repo.delete(server) }

    /** Профиль домена сервера (0.8.6-b): ручной выбор; null — снова выводить автоматически. */
    fun setDomainProfile(server: ServerProfile, profile: DomainProfile?) = safeLaunch { repo.save(DomainProfiles.with(server, profile)) }

    // ----- 0.6.21: подписки — обновление, пинг, автообновление, свёртка, удаление -----

    private val _refreshingSubs = MutableStateFlow<Set<Long>>(emptySet())
    val refreshingSubs: StateFlow<Set<Long>> = _refreshingSubs.asStateFlow()

    init { initZolaJournal() }

    /** Аппаратный ID, который клиент отдаёт панелям (`x-hwid`) — показывается в Профиле. */
    val hwid: String by lazy { ru.gidravpn.hydra.data.repository.HydraDevice.hwid(getApplication()) }

    // ----- Аккаунт бота «Радар»: вход по коду и забор выданных подписок -----

    data class BotAccountUi(
        val linked: Boolean = false,
        val server: String = "",
        val username: String = "",
        /** Сколько панелей выдано в боте (из `/me`); null — ещё не узнавали. */
        val panels: Int? = null,
        val busy: Boolean = false,
        val message: String? = null,
    )

    private val botStore = ru.gidravpn.hydra.data.botaccount.BotAccountStore(app)
    private val botApi = ru.gidravpn.hydra.data.botaccount.BotAccountApi()
    private val _bot = MutableStateFlow(BotAccountUi(botStore.linked, botStore.server, botStore.username))
    val bot: StateFlow<BotAccountUi> = _bot.asStateFlow()

    fun dismissBotMessage() { _bot.update { it.copy(message = null) } }

    private fun botText(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    private fun botError(e: ru.gidravpn.hydra.data.botaccount.BotAccountException): String = when (e.code) {
        -1 -> botText(ru.gidravpn.hydra.R.string.bot_err_not_radar)
        0 -> botText(ru.gidravpn.hydra.R.string.bot_err_network)
        401 -> botText(ru.gidravpn.hydra.R.string.bot_err_auth)
        404 -> botText(ru.gidravpn.hydra.R.string.bot_err_off)
        429 -> botText(ru.gidravpn.hydra.R.string.bot_err_rate)
        else -> e.message ?: "HTTP ${e.code}"
    }

    /** Код из бота → токен устройства → первая синхронизация. */
    fun linkBot(serverInput: String, code: String) = safeLaunch {
        if (_bot.value.busy) return@safeLaunch
        val server = ru.gidravpn.hydra.data.botaccount.BotAccountJson.normalizeServer(serverInput, allowHttp = ru.gidravpn.hydra.BuildConfig.DEBUG)
        if (server == null) {
            _bot.update { it.copy(message = botText(ru.gidravpn.hydra.R.string.bot_err_server)) }
            return@safeLaunch
        }
        _bot.update { it.copy(busy = true, message = null) }
        try {
            val token = botApi.link(server, code, ru.gidravpn.hydra.data.repository.HydraDevice.model)
            val name = runCatching { botApi.profile(server, token).username }.getOrDefault("")
            botStore.save(server, token, name)
            _bot.update { it.copy(linked = true, server = server, username = name) }
            syncBotNow(server, token)
        } catch (e: ru.gidravpn.hydra.data.botaccount.BotAccountException) {
            _bot.update { it.copy(busy = false, message = botError(e)) }
        }
    }

    fun syncBot() = safeLaunch {
        if (_bot.value.busy) return@safeLaunch
        val token = botStore.token
        if (token == null) {
            botStore.clear()
            _bot.value = BotAccountUi(message = botText(ru.gidravpn.hydra.R.string.bot_err_auth))
            return@safeLaunch
        }
        _bot.update { it.copy(busy = true, message = null) }
        syncBotNow(botStore.server, token)
    }

    private suspend fun syncBotNow(server: String, token: String) {
        try {
            val items = botApi.subscriptions(server, token)
            val r = repo.syncBotSubscriptions(items)
            val text = when {
                items.none { it.importable } -> botText(ru.gidravpn.hydra.R.string.bot_sync_none)
                r.failed > 0 -> botText(ru.gidravpn.hydra.R.string.bot_sync_partial, r.subscriptions, r.servers, r.failed)
                else -> botText(ru.gidravpn.hydra.R.string.bot_sync_ok, r.subscriptions, r.servers)
            }
            VpnState.log("Аккаунт бота: подписок ${r.subscriptions}, серверов ${r.servers}, ошибок ${r.failed}")
            val profile = runCatching { botApi.profile(server, token) }.getOrNull()
            _bot.update { it.copy(busy = false, message = text, panels = profile?.panels ?: it.panels) }
        } catch (e: ru.gidravpn.hydra.data.botaccount.BotAccountException) {
            // Токен отозван (устройство отключили в боте) — держать его дальше незачем.
            if (e.code == 401) {
                botStore.clear()
                _bot.value = BotAccountUi(message = botError(e))
            } else {
                _bot.update { it.copy(busy = false, message = botError(e)) }
            }
        }
    }

    /** Отключить устройство в боте и забыть токен. Уже заведённые подписки остаются. */
    fun unlinkBot() = safeLaunch {
        val token = botStore.token
        val server = botStore.server
        if (token != null) runCatching { botApi.logout(server, token) }
        botStore.clear()
        _bot.value = BotAccountUi(message = botText(ru.gidravpn.hydra.R.string.bot_unlinked))
    }

    fun refreshSubscription(sub: Subscription) = safeLaunch {
        if (sub.id in _refreshingSubs.value) return@safeLaunch
        _refreshingSubs.update { it + sub.id }
        val app = getApplication<Application>()
        try {
            runCatching { repo.refreshDetailed(sub.id) }.fold(
                onSuccess = {
                    VpnState.log("Подписка «${sub.displayName}» обновлена: ${it.total} серв. (+${it.added} / −${it.removed})")
                    _importMessage.value = app.getString(ru.gidravpn.hydra.R.string.sub_refreshed, sub.displayName, it.total, it.added, it.removed)
                },
                onFailure = {
                    val why = it.message ?: it.javaClass.simpleName
                    VpnState.log("Ошибка: подписка «${sub.displayName}» не обновлена — $why")
                    _importMessage.value = app.getString(ru.gidravpn.hydra.R.string.import_fail_sub, sub.displayName, why)
                },
            )
        } finally {
            _refreshingSubs.update { it - sub.id }
        }
    }

    fun refreshAllSubscriptions() = subscriptions.value.forEach { refreshSubscription(it) }

    fun pingSubscription(sub: Subscription) = servers.value.filter { it.subscriptionId == sub.id }.forEach { measurePing(it) }

    fun setSubscriptionAutoUpdate(sub: Subscription, enabled: Boolean) =
        safeLaunch { repo.updateSubscription(sub.copy(autoUpdate = enabled)) }

    fun toggleSubscriptionCollapsed(sub: Subscription) =
        safeLaunch { repo.updateSubscription(sub.copy(collapsed = !sub.collapsed)) }

    fun deleteSubscription(sub: Subscription) = safeLaunch {
        repo.deleteSubscription(sub)
        VpnState.log("Подписка «${sub.displayName}» удалена вместе с серверами")
    }
    fun clearLogs() = VpnState.clearLogs()

    // ----- Фаза 6d: логи на устройстве -----

    private val logSettingsRepo = ru.gidravpn.hydra.data.repository.LogSettingsRepository(app)
    val logPersistMode: StateFlow<ru.gidravpn.hydra.data.log.LogPersistMode> = logSettingsRepo.mode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.log.LogPersistMode.ERRORS)
    fun setLogPersistMode(m: ru.gidravpn.hydra.data.log.LogPersistMode) = safeLaunch { logSettingsRepo.setMode(m) }

    val logRetention: StateFlow<ru.gidravpn.hydra.data.log.LogRetention> = logSettingsRepo.retention
        .stateIn(viewModelScope, SharingStarted.Eagerly, ru.gidravpn.hydra.data.log.LogRetention.D3)
    fun setLogRetention(r: ru.gidravpn.hydra.data.log.LogRetention) = safeLaunch { logSettingsRepo.setRetention(r) }

    private val _storedLogBytes = MutableStateFlow(0L)
    val storedLogBytes = _storedLogBytes.asStateFlow()
    fun refreshStoredLogSize() = safeLaunch(kotlinx.coroutines.Dispatchers.IO) {
        _storedLogBytes.value = ru.gidravpn.hydra.data.log.LogStore.sizeBytes()
    }

    fun clearStoredLogs() {
        ru.gidravpn.hydra.data.log.LogStore.clear()
        _storedLogBytes.value = 0
    }

    /** Сохранённые дни + текущая сессия из памяти (в режиме «только ошибки» на диске её нет). */
    fun exportLogs(uri: android.net.Uri) = safeLaunch(kotlinx.coroutines.Dispatchers.IO) {
        val app = getApplication<Application>()
        val text = ru.gidravpn.hydra.data.log.LogStore.readAll() +
            "===== текущая сессия (Hydra ${ru.gidravpn.hydra.BuildConfig.VERSION_NAME}) =====\n" +
            logs.value.joinToString("\n") + "\n"
        val result = runCatching {
            app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
        }
        VpnState.log(result.fold({ "Логи сохранены в файл" }, { "Ошибка: логи не сохранены — ${it.message}" }))
    }

    // ----- Фаза 6d: резервная копия и сброс -----

    private val _backupMessage = MutableStateFlow<String?>(null)
    /** Результат последней операции с копией — показывается на экране, пока не сброшен. */
    val backupMessage = _backupMessage.asStateFlow()
    fun dismissBackupMessage() { _backupMessage.value = null }

    /**
     * Пароль, пока открыт системный диалог выбора файла. Хранится во ViewModel, а не в состоянии экрана: после
     * пересоздания Activity (смена темы, языка, поворот складного экрана) экран возвращался в хаб, результат выбора
     * приходил в новую композицию, и система оставляла пустой файл без единого сообщения (0.8.5-rc1).
     */
    var pendingExportPassword: String? = null

    fun exportBackup(uri: android.net.Uri, password: String) = safeLaunch {
        val app = getApplication<Application>()
        _backupMessage.value = runCatching {
            val text = ru.gidravpn.hydra.data.backup.BackupManager.export(app, password)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            }
            app.getString(ru.gidravpn.hydra.R.string.msg_backup_saved, servers.value.size)
        }.getOrElse { app.getString(ru.gidravpn.hydra.R.string.msg_backup_save_failed, it.message ?: it.javaClass.simpleName) }
    }

    /** Файл уже создан системным диалогом, а пароль до выбора не дожил (процесс был убит): копия не записана. */
    fun backupExportInterrupted() {
        pendingExportPassword = null
        _backupMessage.value = getApplication<Application>().getString(ru.gidravpn.hydra.R.string.backup_err_interrupted)
    }

    /** [onDone] получает true только после успешной замены; иначе диалог пароля остаётся открытым для повтора. */
    fun importBackup(uri: android.net.Uri, password: String? = null, onDone: (Boolean) -> Unit = {}) = safeLaunch {
        if (state.value != ConnectionState.DISCONNECTED) {
            _backupMessage.value = getApplication<Application>().getString(ru.gidravpn.hydra.R.string.msg_backup_disconnect_first)
            onDone(false)
            return@safeLaunch
        }
        val app = getApplication<Application>()
        val (ok, message) = runCatching {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)!!.use {
                    ru.gidravpn.hydra.data.backup.readBackupBytes(it).toString(Charsets.UTF_8)
                }
            }
            val s = ru.gidravpn.hydra.data.backup.BackupManager.import(app, text, password)
            _selectedId.value = vpnSettingsRepo.lastServerId.firstOrNull()
            LauncherIcon.apply(getApplication(), themeRepo.launcherIcon.first(), themeRepo.mode.first())
            VpnState.log("Восстановлено из копии: ${s.servers} серв., ${s.subscriptions} подп., ${s.settings} настроек")
            true to app.getString(ru.gidravpn.hydra.R.string.msg_backup_restored, s.servers, s.subscriptions, s.settings)
        }.getOrElse { false to app.getString(ru.gidravpn.hydra.R.string.msg_backup_restore_failed, it.message ?: it.javaClass.simpleName) }
        _backupMessage.value = message
        onDone(ok)
    }

    fun resetSettings() = safeLaunch {
        ru.gidravpn.hydra.data.backup.BackupManager.resetSettings(getApplication())
        LauncherIcon.apply(getApplication(), LauncherIconChoice.AMBIENT, ThemeMode.AMBIENT)
        VpnState.log("Настройки сброшены к значениям по умолчанию")
        _backupMessage.value = getApplication<Application>().getString(ru.gidravpn.hydra.R.string.msg_reset_done)
    }

    private val _measuringIds = MutableStateFlow<Set<Long>>(emptySet())
    val measuringIds: StateFlow<Set<Long>> = _measuringIds.asStateFlow()

    /**
     * Не больше восьми одновременных замеров (Фаза 7e). «Обновить пинг» на
     * подписке в сотни серверов раньше запускал по корутине на каждый сервер:
     * сотни одновременных TCP-connect, столько же записей в Room и забитый
     * Dispatchers.IO — на слабом устройстве это заметное подвисание.
     */
    private val pingLimit = kotlinx.coroutines.sync.Semaphore(8)

    fun measurePing(server: ServerProfile) = safeLaunch {
        _measuringIds.update { it + server.id }
        try {
            val ms = pingLimit.withPermit { PingMeasurer.route(server) { id -> servers.value.firstOrNull { it.id == id } } }
            repo.save(server.copy(pingMs = ms))
        } finally {
            _measuringIds.update { it - server.id }
        }
    }

    fun measureAllPings() {
        servers.value.forEach { measurePing(it) }
    }
}
