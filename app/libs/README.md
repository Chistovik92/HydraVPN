# Нативные ядра

Сюда кладутся `.aar`, собранные через gomobile (см. ../../docs/BUILD.md):

- `libbox.aar`  — sing-box: с 0.8.6 — форк hiddify/hiddify-sing-box, ветка `v5` (`scripts/build-libbox.sh`, `docs/BUILD.md` 2.1);
  рядом обязательные метки `libbox.aar.version` (строка вида `hiddify-<хеш>`) и `libbox.aar.patch`
- `libXray.aar` — Xray-core (XTLS/libXray)

Файлы **не коммитятся** (.gitignore) — они большие, и мы не распространяем
чужие бинарники (см. `THIRD_PARTY_NOTICES.md`). Flavor `stub` собирается без них.

> **Не путайте «файла нет в git» с «его нельзя собрать».** `libbox.aar` обычно
> лежит здесь локально, и `assembleProNativeDebug` собирается за считанные секунды.
> Прежде чем решить, что native-сборка невозможна, просто посмотрите `ls app/libs/`.
> Ровно на этом в 0.6.0 релиз чуть не уехал со stub-сборкой — см.
> `docs/HANDOFF.md`, «Честные оговорки».

## Исполняемые ядра и AmneziaWG по ABI

Каждое — в своём подкаталоге `app/libs/<движок>/<abi>/lib*.so` (`abi`: arm64-v8a, armeabi-v7a, x86_64, x86), тоже вне git:

| Каталог | Файл | Чем собрать |
|---|---|---|
| `awg/` | `libwg-go.so` (AmneziaWG) — **Hydra-Pro**, каталог сокета прошит под `ru.gidravpn.hydra` | `scripts/build-awg.sh` |
| `awg-lite/` | `libwg-go.so` (AmneziaWG) — **Hydra**, прошит под `ru.gidravpn.hydralite` (0.8.7) | `EDITION=lite scripts/build-awg.sh` |
| `byedpi/` | `libciadpi.so` (обход DPI) | `scripts/build-byedpi.sh` |
| `spoofdpi/` | `libspoofdpi.so` (обход DPI, второй движок; 0.8.6) | `scripts/build-spoofdpi.sh` |
| `wdtt/` | `libwdtt.so` (клиент WDTT, исполняемый; 0.8.6) | `scripts/build-wdtt.sh` |
| `olcrtc/` | `libolcrtc.so` | `scripts/build-olcrtc.sh` |
| `openflux/` | `libopenflux.so` | `scripts/build-openflux.sh` |
| `trusttunnel/` | `libtrusttunnel.so` (исполняемый `trusttunnel_client`, не JNI) | `scripts/build-trusttunnel.sh` |

**Почему у AmneziaWG два каталога.** `libwg-go.so` при запуске обязан создать UAPI-сокет в каталоге, который прошит в
бинарник линкером: `/data/data/<пакет>/cache/amneziawg`. К каталогу чужого пакета процесс доступа не получит
(`EACCES`) — туннель не поднимется. Поэтому Pro и Lite собираются по отдельности, а `scripts/release.sh` сверяет
и версию ядра, и пакет внутри каждого `.so`. Остальные ядра от пакета не зависят и общие.

`scripts/release.sh` отказывается публиковать full-APK, в котором нет любого из них. Для TrustTunnel дополнительно
проверяются ABI и ELF-структура executable (`PT_INTERP`, без `SONAME`), чтобы JNI `libtrusttunnel_android.so`
не прошла под видом клиента; для WDTT (0.8.6) — та же проверка ELF-структуры executable.
Причина: с 0.7.17 по 0.8.0-rc3 каталога `byedpi/` не было в рабочей копии, из которой собирался релиз,
и «Обход DPI» в выпущенных APK не запускался — сборка проходила молча.
