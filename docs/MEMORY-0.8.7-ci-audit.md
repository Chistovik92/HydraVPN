# Аудит падений CI перед стабильным релизом 0.8.7 (02.01.2027)

Документ фиксирует состояние на момент команды владельца «узнай все и задокументируй — пора остановиться после этого».
**Релиз `v0.8.7` не публиковался.** Правило владельца, подтверждённое в этой сессии:
**если релизим финальный релиз — то через master.** Никаких публикаций с побочных веток.

## 1. Сводка

| Элемент | Значение |
| --- | --- |
| Текущий `origin/master` | `26ea54b` (`docs: finalize 0.8.7 cache relocation memory`) |
| Основной каталог `E:\Git\HydraVPN` | сведён с `origin/master`, чист, `26ea54b` |
| Рабочая ветка | `claude/0-8-7-b` в worktree `0-8-7-b`, чист, `26ea54b` |
| Стабильный бамп | `bd10c12`: `versionCode=102`, `versionName="0.8.7"`, `MARKETING_VERSION="0.8.7"`, fastlane `102.txt`, `winPkgVersion=0.8.799` |
| Заметки | `.claude/tmp/audit-087b/release-notes-087.md`: 9313 символов, 11027 байт, 1583 кириллических символа, `? = 0`, без BOM, заголовок `## Hydra 0.8.7` |
| Цель релиза | 54 ассета + 2 IPA = 56, `draft:false`, `prerelease:false` |
| Статус `v0.8.7` на GitHub | `404` (не создавался) |
| Зелёная полная сборка iOS | отсутствует |
| Зелёная полная сборка Android CI | отсутствует (последний `53219478312` — `failure`) |

## 2. Актуальные падения (критический путь, без исправлений)

### 2.1 Android CI — `build-native`, одинаковая причина на трёх последних коммитах

| Run | SHA | Джоб | Шаг |
| --- | --- | --- | --- |
| `53219478312` | `26ea54b` | `build-native` (failure) | «Assemble native (full) debug, both editions» |
| `53219276803` | `416822e` | `build-native` (failure) | то же |
| `53219079481` | `8f0791f` | `build-native` (failure) | то же |

`build-stub` и `encoding` во всех трёх — **success** (временные сбои Maven/кеша Gradle 400/429 ушли).

Единственные ошибки компиляции (8 повторов = 2 сборки Pro/Lite):

```
e: app/src/native/java/ru/gidravpn/hydra/vpn/core/SingBoxRuntime.kt:44:20
   Cannot access 'constructor(handle: Long): SetupOptions': it is internal in 'io.nekohasekai.libbox.SetupOptions'.
e: .../SingBoxRuntime.kt:102:49
   Cannot access 'constructor(handle: Long): OverrideOptions': it is internal in 'io.nekohasekai.libbox.OverrideOptions'.
e: .../SingBoxRuntime.kt:102:72 Cannot infer type for type parameter 'T'. Specify it explicitly.
e: .../SingBoxRuntime.kt:102:85 Cannot infer type for type parameter 'T'. Specify it explicitly.
```

**Корень.** `8f0791f` сохранил замороженные JNI ID (449), убрав из генератора `NewSetupOptions`/`NewOverrideOptions`
через `hydraUnsupportedFunc` и `hydraSkipObjectMethods` в `scripts/sing-ffi-hydra/internal/bind/bind.go`.
Но `SetupOptions`/`OverrideOptions` остались bindable-объектами (они появились из-за расширенного
`scripts/ios-gobind-ptr.patch`, переведшего `Setup`/`ReloadSetupOptions`/`StartOrReloadService` на `*T`).
В сгенерированном `LibboxClean.kt` (проверено локально и через `javap` по локальному `app/libs/libbox.aar`,
`153925620` B) эти классы имеют только:

```kotlin
class SetupOptions internal constructor(handle: Long) : AutoCloseable
class OverrideOptions internal constructor(handle: Long) : AutoCloseable
```

и **не имеют публичного конструктора с полями**. `SingBoxRuntime.kt:42-58` вызывает
`SetupOptions(basePath=..., workingPath=..., ...)`, а `:102` — `OverrideOptions(false, emptyList(), emptyList())`,
поэтому Kotlin не находит подходящего конструктора (две ошибки `Cannot infer type for T` — производные).
Проверка `JNI bindings verified: 448 legacy IDs + 448/449 new constructors` в `build-libbox-hydra.sh`
проходит и в CI (шаг «Build libbox.aar» success), поскольку она проверяет только ID, а не наличие
публичных конструкторов. Локальный `libbox_verify6.sh` зелёный по той же причине — он не собирает
`:app:assemble...` с реальным `SingBoxRuntime.kt`.

**Вывод:** исправление 449 JNI ID устранило прежний `AssertionError: 489`, но обнажило вторую,
незакрытую проблему того же расширенного iOS-патча — несовместимость Kotlin API с Android-кодом.
Требуется либо вернуть публичные конструкторы `SetupOptions`/`OverrideOptions` в генератор без сдвига
ID 0..447 (через отдельные функции 448/449), либо адаптировать `SingBoxRuntime.kt`. Без этого
Android CI не станет зелёным. **Не сделано по команде «остановиться».**

### 2.2 iOS CI — `app` / «Build Pro»

| Run | SHA | Джоб | Результат |
| --- | --- | --- | --- |
| `53216483930` | `6ae721f` | `app` | failure (exit 65), `hydrakit` success |
| `53219276784` | `416822e` | `app` | in_progress на шаге 8 «Build TrustTunnel VpnClientFramework.xcframework»; `hydrakit` success |

Уникальные ошибки `Build Pro (unsigned, generic iOS device)` в `53216483930`:

```
TunnelPlatformInterface.swift:11:13 type 'TunnelPlatformInterface' does not conform to protocol 'LibboxPlatformInterfaceProtocol'
:158:10 non-'@objc' method 'getInterfaces()' does not satisfy requirement of '@objc' protocol
:158:10 result of 'getInterfaces()' has different optionality than required
:158:10 throwing method cannot be an implementation of an @objc requirement because it returns
       a value of optional type 'LibboxNetworkInterfaceIterator?'; 'nil' indicates failure to Objective-C
:165:10 'usePlatformAutoDetectInterfaceControl()' has been renamed to 'usePlatformAutoDetectControl()'
:166:10 'autoDetectInterfaceControl' has been renamed to 'autoDetectControl(_:)'
:186:10 'sendNotification' has been renamed to 'send(_:)'
note: protocol requires function 'lookupSFTPServer' with type '(NSErrorPointer) -> String'
note: protocol requires function 'readSystemSSHHostKey' with type '(NSErrorPointer) -> String'
```

**Корень — расхождение двух представлений API.**

- Локально сгенерированный `Libbox.objc.h` (`gobind-real-ci`, 110820 B, `D21E8C...`, получен с `-prefix=Libbox`)
  содержит `- (BOOL)usePlatformAutoDetectInterfaceControl;`, `- (BOOL)autoDetectInterfaceControl:...error:`,
  `- (BOOL)sendNotification:...error:`, `- (LibboxNetworkInterfaceIterator* _Nullable)getInterfaces:(NSError**)`.
  Именно под него адаптировал Swift субагент (аудит `ses_d2c528930ffektB0wJuZM6haS1` подтвердил:
  все 30 `Libbox*` идентификаторов и 31 метод протокола совпадают с этим заголовком).
- Реальный CI (`ios/Bridge/build.sh` вызывает `gomobile bind` **без** `-prefix=Libbox`;
  `-prefix=Libbox` удваивает префикс и не используется в CI) импортирует Objective-C-протокол
  в Swift по правилам clang importer: `usePlatformAutoDetectControl()`, `autoDetectControl(_:)`, `send(_:)`,
  а методы с `NSError**` и `_Nonnull NSString*` требуют `NSErrorPointer`-сигнатуры вместо `throws`.
  Поэтому статический аудит против локального заголовка не предсказал эти 7 ошибок.

Дополнительно: `getInterfaces() throws -> LibboxNetworkInterfaceIterator?` непригоден как реализация
`@objc`-требования (Swift запрещает `throws` + optional-результат для ObjC); нужен
`func getInterfaces(_ error: NSErrorPointer) -> LibboxNetworkInterfaceIterator?` (или аналог, который
примет clang importer).

Ключ кеша `libbox-ios-...-bridge-...` у `Restore` (`d694d36a...`) и у `Save` (`b92785de...`)
в одном и том же run **различается** — из-за `hashFiles` по `ios/HydraTunnel/**` в других ключах и
изменения файлов во время сборки; `Restore` был `Cache not found`, `Save` сохранил под своим ключом.
Это не причина ошибок Swift, но означает, что кеш `Libbox.xcframework` пересобирается каждый запуск
(~17 мин), а проверка «тот ли заголовок» должна делаться по шагу «Build Libbox.xcframework».

**Вывод:** зелёной iOS-сборки нет; остаются минимум 7 ошибок соответствия протоколу, которые нужно
исправлять по реальному импортированному в Swift интерфейсу, а не по локальному `Libbox.objc.h`.
**Не сделано по команде «остановиться».**

### 2.3 Запуск, который ещё идёт

- `53219276784` (iOS CI, `416822e`): `app` `164807892249` in_progress, шаг 8/32, шаги 20 «Build Pro» и
  26 «Build Lite» ещё pending. Поскольку ошибки 2.2 лежат в `TunnelPlatformInterface.swift`, который
  на `416822e` тот же, что и на `6ae721f`, ожидается повторение failure на шаге 20.

## 3. Хронология предыдущих падений (причины установлены, закрыты или внешние)

| Run | SHA | Workflow | Причина |
| --- | --- | --- | --- |
| `53216483949` | `6ae721f` | Android | `build-native` `AssertionError: 489` (закрыто `8f0791f`); `build-stub` — Maven 429 / кеш 400 |
| `53215508812` | `77176fe` | Android | `AssertionError: 489` (до `8f0791f`) |
| `53204292681` | `5cb406a` | Android | `JNI bindings verified` + 4 ABI success; упал `find_jar`/Maven Central из-за `Cache service responded with 400` (закрыто `77176fe` fallback) |
| `53198750587` | `8d20ede` | iOS | 26 ошибок Swift в `HydraTunnel` (закрыто `6ae721f`), остались ошибки из п. 2.2 |
| `53198750577` | `8d20ede` | Android | `experimental/libbox/platform.go: undefined: NetworkInterfaceIterator/StringIterator` + кеш 400 |
| `53198750541` | `8d20ede` | Desktop | `windows-x64` STEP12: `Cache service responded with 400`, `Our services aren't available right now`, после загрузки 340.2M — `owned sing-box exited unexpectedly` (`scripts/desktop-trusttunnel-ci-e2e.sh:326`, `assert_alive` после `start_stack`). Причина — внешняя деградация сервисов GitHub/Maven в тот интервал; на стабильном бампе `bd10c12` Desktop `53159586891` был success |
| `53166464812` | `d364de1` | Android | кеш 400 + `Lore*Test` (локаль-зависимые тесты, закрыто `8d20ede`/`5cb406a`) |
| `53166464630` | `d364de1` | iOS | `argument type 'WireGuardAdapterError' does not conform to expected type 'CVarArg'` |
| `53159586773` | `bd10c12` | Android | кеш 400 + `Lore*Test` |
| `53158175632` | `bd10c12` | iOS | `cannot find 'TL' in scope` |
| `53153810803` | `d00266f` | iOS | `Process completed with exit code 1` (диагностика gobind) |
| `53149669772` / `53149663994` | `6f721ba` | iOS | сбои шагов сборки gomobile (exit 2) |
| `53140506125` | `51002cd` | iOS | exit 70 |
| `53139962147`, `53139923875` | `2cc674c` | iOS | известные проблемы до расширенного патча |
| `53136881789` и ранее | alpha-ветка | iOS/Release | исторические прогоны; `gh run list --workflow 'iOS CI' -L 100` не содержит ни одного `success` |

Важный факт, зафиксированный ранее: тезис «на альфе всё работало» не подтвердился для iOS —
у `v0.8.7-a` (`8f3b995`) запуски `53015463601` (cancelled), `53015420660`/`53015412828` (failure).

## 4. Что уже исправлено и запушено в `master`

| Коммит | Содержание |
| --- | --- |
| `8d20ede`, `5cb406a` | локаль-зависимые тесты (`hydra.lang=ru`) для всех `Test`; `dist["Env"]` с каноническими `GOMODCACHE/GOPATH/GOCACHE` |
| `944c1a0` | `read205()` pointer/value, память 0.8.7 |
| `c01b414` | правки генератора (промежуточные) |
| `77176fe` | расширенный `ios-gobind-ptr.patch` (+99 строк, 939 всего), `find_jar` fallback на pin-версии Maven Central |
| `6ae721f` | Swift `HydraTunnel` под сгенерированный `Libbox.objc.h` |
| `8f0791f` | `hydraSkipObjectMethods` + `hydraUnsupportedFunc` (449 JNI ID), `REPO`/`SING_BOX_VERSION`, `class data : Any`, `annotations 13.0` |
| `416822e` | `ios/Hydra/Services.swift` под реальный API (`LibboxNewStandaloneCommandClient()`, `LibboxCommandClientHandlerProtocol`) |
| `26ea54b` | финальные данные по переносу кешей на `E:` (junctions проверены) |

## 5. Проверки, сделанные в этой сессии (без изменений кода)

- `release-guard.yml`: асимметрия gate не блокирующая. Буквальный прогон bash:
  для `v0.8.7` `verify-release-assets` iOS-ветка (gate `0.8.7-b`) **пропускается** (потому что
  `0.8.7` < `0.8.7-b` в `sort -V`), а `verify-desktop-ios-payloads (lite, ios-lite)` с gate `0.8.7`
  **проверит** `HydraLite-ios-0.8.7-unsigned.ipa`. Pro IPA проверяется `ios.yml` при сборке.
  Решено не менять gate: ужесточение сломало бы будущие версии без IPA (решение владельца по iOS
  принимается отдельно для каждой версии).
- `bash scripts/release.sh --dry-run` запускался в фоне, вывод не получен (процесс был перенесён в фон).
  Ранее dry-run был зелёным.
- Локальная воспроизводимость AAR (`libbox_verify6.sh`) зелёная: `JNI bindings verified:
  448 legacy IDs + 448/449 new constructors`, 4 ABI, `kotlinc rc 0`, AAR `153925620` B.
  Она **не покрывает** сборку `:app` с `SingBoxRuntime.kt` — поэтому и пропустила ошибку п. 2.1.
- Субагент `ses_d2c528930ffektB0wJuZM6haS1`: во всех `ios/**/*.swift` нет несуществующих `Libbox*`
  символов относительно локального `Libbox.objc.h`, `TunnelPlatformInterface` реализует все 31 метод.
  Ограничение аудита выявлено п. 2.2: clang importer даёт другие Swift-имена, чем `-prefix`-заголовок.
- Перенос кешей на `E:` завершён и проверен: junctions на старых `C:` путях, `go env` и Gradle 8.9
  работают; `C:` Free `82558017536`, `E:` Free `380249362432`.
- Уборка `.claude/tmp`: удалено `1046` записей, оставлены `audit-087b` и `0-8-7-b-engines`.

## 6. Что осталось сделать (не выполнялось, «пора остановиться»)

1. Починить Android: вернуть публичные конструкторы `SetupOptions`/`OverrideOptions` без сдвига
   legacy JNI ID 0..447 или адаптировать `SingBoxRuntime.kt`; затем прогнать Android CI на `master`.
2. Починить iOS: привести `TunnelPlatformInterface.swift` к импортированным в Swift именам
   (`usePlatformAutoDetectControl`, `autoDetectControl`, `send`, `NSErrorPointer`-сигнатуры,
   `getInterfaces` без `throws`+optional); прогнать iOS CI, получить `hydra-ios-unsigned` /
   `hydra-lite-ios-unsigned`.
3. Только после зелёных CI: из `master` выполнить `release.sh --yes --no-wait`, загрузить оба IPA
   (`Hydra-ios-0.8.7-unsigned.ipa`, `HydraLite-ios-0.8.7-unsigned.ipa`), дождаться `release.yml`,
   проверить API (56 ассетов, `draft:false`, `prerelease:false`, кириллица цела), обновить `docs/HISTORY.md`.

**Финальный релиз — только через master.** Это правило зафиксировано здесь и в `AGENTS.md`.
