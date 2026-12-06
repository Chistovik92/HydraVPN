#!/usr/bin/env bash
# Полные Git-зеркала ядер, панелей и их нод. По умолчанию только локальные bare-копии в .upstream-mirror.
# Публикация: scripts/mirror-upstreams.sh --publish [--private]. Требуется gh с правами repo.
#
# Резервная копия не должна обрываться на первом же сбойном репозитории: каждое зеркало обновляется
# отдельно, сбойные перечисляются в итоге, код выхода 1 — если хоть одно не обновлено (0.8.5-rc1).
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${MIRROR_DIR:-$ROOT/.upstream-mirror}"
OWNER="${GITHUB_OWNER:-Chistovik92}"
PREFIX="${MIRROR_PREFIX:-hydra-mirror}"
PUBLISH=0
PRIVATE=1
GH="${GH:-$(command -v gh || true)}"
if [[ -z "$GH" && -f "/mnt/c/Program Files/GitHub CLI/gh.exe" ]]; then GH="/mnt/c/Program Files/GitHub CLI/gh.exe"; fi
[[ -n "$GH" ]] || { echo "Не найден gh. Укажите GH=/полный/путь/gh.exe" >&2; exit 2; }
for arg in "$@"; do case "$arg" in --publish) PUBLISH=1;; --public) PRIVATE=0;; --private) PRIVATE=1;; *) echo "Неизвестный аргумент: $arg" >&2; exit 2;; esac; done
mkdir -p "$OUT"
declare -A basenames=()
repos=(
  XTLS/Xray-core XTLS/libXray SagerNet/sing-box p1neappleXpress/OpenFlux
  amnezia-vpn/amneziawg-go amnezia-vpn/amneziawg-android amnezia-vpn/amneziawg-apple amnezia-vpn/amneziawg-tools
  openlibrecommunity/olcrtc hufrea/byedpi sagernet/gomobile xvzc/spoofdpi hiddify/hiddify-sing-box SpaceNeuroX/proxy-turn-vk-android
  TrustTunnel/TrustTunnelClient TrustTunnel/TrustTunnel
  MHSanaei/3x-ui alireza0/s-ui alireza0/x-ui PasarGuard/panel PasarGuard/scripts
  remnawave/backend remnawave/node nx-panel/panel
)
for upstream in "${repos[@]}"; do basenames[${upstream#*/}]=$(( ${basenames[${upstream#*/}]:-0} + 1 )); done
# Имя зеркала переживает переименование апстрима: иначе --publish создаёт второй репозиторий
# hydra-mirror-*, а первый остаётся с историей. NX Panel переехал Nexora-VPN/panel → nx-panel/panel,
# зеркало и docs/DEPENDENCY-MIRRORS.md остаются hydra-mirror-Nexora-VPN-panel.
legacy_name() { case "$1" in nx-panel/panel) echo "$PREFIX-Nexora-VPN-panel";; *) echo "";; esac; }
mirror_name() {
  local upstream="$1" name
  name="$(legacy_name "$upstream")"
  [[ -n "$name" ]] && { echo "$name"; return; }
  name="$PREFIX-${upstream#*/}"
  [[ ${basenames[${upstream#*/}]:-0} -gt 1 ]] && name="$PREFIX-${upstream//\//-}"
  echo "$name"
}
# Токен нужен только для публикации: локальный режим без сети к GitHub API не должен падать на gh auth token.
PUSH_URL=""
TOKEN=""
if [[ "$PUBLISH" == 1 ]]; then
  # GitHub не принимает refs/pull/*, а git push по HTTPS из WSL без credential-хелпера
  # виснет в ожидании пароля на закрытом пайпе. Решение: пушить с токеном gh в URL.
  TOKEN="$("$GH" auth token 2>/dev/null || true)"
  [[ -n "$TOKEN" ]] || { echo "Не удалось получить токен gh (gh auth login). Пуш в GitHub невозможен." >&2; exit 2; }
  PUSH_URL="https://x-access-token:${TOKEN}@github.com"
fi
refs_snapshot() { git -C "$1" for-each-ref --format='%(refname) %(objectname)' refs/heads refs/tags 2>/dev/null | sort; }

update_mirror() { # <upstream> <dir>
  local upstream="$1" dir="$2"
  if [[ -d "$dir" && ! -f "$dir/HEAD" ]]; then
    # Прерванный clone оставляет каталог без HEAD: fetch из него невозможен, пересоздаём.
    echo "    неполное зеркало без HEAD — пересоздаётся"
    rm -rf "$dir"
  fi
  if [[ -d "$dir" ]]; then
    # Апстрим мог переехать: адрес обновляется при каждом запуске, имя зеркала не меняется.
    git -C "$dir" remote set-url origin "https://github.com/$upstream.git" &&
    git -C "$dir" fetch --prune --no-tags origin '+refs/heads/*:refs/heads/*' &&
    git -C "$dir" fetch --prune origin '+refs/tags/*:refs/tags/*'
  else
    git clone --mirror "https://github.com/$upstream.git" "$dir"
  fi
}

publish_mirror() { # <upstream> <name> <dir>
  local upstream="$1" name="$2" dir="$3"
  "$GH" repo view "$OWNER/$name" >/dev/null 2>&1 ||
    "$GH" repo create "$OWNER/$name" "$([[ $PRIVATE == 1 ]] && echo --private || echo --public)" --description "Hydra dependency mirror of $upstream (all branches, tags and history)"
  # GitHub запрещает записывать служебные refs/pull/*, но они не относятся к
  # веткам/тегам. Отправляем полную историю веток и тегов, а не --mirror всего refs.
  # Токен в URL маскируется в выводе git.
  git -C "$dir" push --force "$PUSH_URL/$OWNER/$name.git" '+refs/heads/*:refs/heads/*' '+refs/tags/*:refs/tags/*' 2>&1 | sed "s#${TOKEN}#<token>#g"
}

failed=()
for upstream in "${repos[@]}"; do
  name="$(mirror_name "$upstream")"
  dir="$OUT/$name.git"
  echo "==> $upstream → $name"
  before="$(refs_snapshot "$dir")"
  if ! update_mirror "$upstream" "$dir"; then
    echo "    ОШИБКА: зеркало не обновлено"
    failed+=("$upstream")
    continue
  fi
  after="$(refs_snapshot "$dir")"
  if [[ "$before" == "$after" ]]; then
    echo "    без изменений ($(grep -c . <<<"$after") refs)"
  else
    echo "    обновлено: $(comm -23 <(echo "$before") <(echo "$after") | grep -c .) refs заменено/удалено, $(comm -13 <(echo "$before") <(echo "$after") | grep -c .) новых ($(grep -c . <<<"$after") refs)"
  fi
  if [[ "$PUBLISH" == 1 ]]; then
    if ! publish_mirror "$upstream" "$name" "$dir"; then
      echo "    ОШИБКА: публикация не выполнена"
      failed+=("$upstream (publish)")
    fi
  fi
done
printf '%s\n' "${repos[@]}" > "$OUT/UPSTREAMS.txt"
if [[ ${#failed[@]} -gt 0 ]]; then
  echo "ОШИБКА: не все зеркала обработаны (${#failed[@]}): ${failed[*]}" >&2
  exit 1
fi
echo "Готово: $OUT"
