#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out_root="ios/Shared/Resources"
converter="$(mktemp)"
trap 'rm -f "$converter"' EXIT
cat > "$converter" <<'PERL'
while (<>) {
    next unless /<string name="([^"]+)"( translatable="false")?>(.*)<\/string>/;
    my ($k, $v) = ($1, $3);
    $v =~ s/\\'/'/g;                 # \'  -> '
    $v =~ s/\\"/"/g;                 # \"  -> "
    $v =~ s/&lt;/</g; $v =~ s/&gt;/>/g; $v =~ s/&amp;/&/g;
    $v =~ s/%(\d+)\$s/%$1\$@/g;      # %1$s -> %1$@
    $v =~ s/%(\d+)\$d/%$1\$ld/g;     # %1$d -> %1$ld
    $v =~ s/"/\\"/g;                 # кавычки для .strings
    print "\"$k\" = \"$v\";\n";
}
PERL

for pair in "values:en" "values-ru:ru" "values-uk:uk" "values-fa:fa" "values-zh-rCN:zh-Hans"; do
  dir="${pair%%:*}"; lang="${pair##*:}"
  mkdir -p "$out_root/$lang.lproj"
  out="$out_root/$lang.lproj/Localizable.strings"
  {
    # Ключ из IOSStrings с именем Android-строки заменяет её: так iOS получает свой текст там, где поведение
    # отличается (например, backup_save_desc: копия iOS не зашифрована, Android — зашифрована).
    # strings_myservers.xml исключён, а ключи ms_* / agt_* из strings_ui.xml отфильтрованы:
    # «Мои серверы» (SSH/панели) и «Свой AdGuard Home» есть только в Android Pro и Desktop Pro;
    # в iOS этого кода нет ни в одной редакции (0.8.7-b).
    keys="$(sed -n 's/^"\([^"]*\)" *=.*/\1/p' "ios/Shared/IOSStrings/$lang.strings" | paste -sd'|' -)"
    echo "/* Сгенерировано scripts/android-strings-to-ios.sh из app/src/main/res/$dir — не править вручную. */"
    # Punctuation-aware locales (macOS en_US.UTF-8) sort 'strings.xml' AFTER
    # 'strings_zola_hooks.xml', while Linux puts it first: the committed catalogs
    # would differ from freshly generated ones on CI and `git diff --exit-code`
    # fails even though the translations are identical (iOS CI 53153810803).
    # Byte order is the same on every runner.
    sources="$(find app/src/main/res/"$dir" app/src/pro/res/"$dir" -maxdepth 1 -name 'strings*.xml' ! -name 'strings_myservers.xml' 2>/dev/null | LC_ALL=C sort)"
    cat $sources | perl -CSD "$converter" \
      | grep -Ev "^\"($keys|ms_[^\"]*|agt_[^\"]*|app_name)\"" || true
    # translatable="false" в Android даёт ключ только в values/; в iOS он нужен во всех 5 локалях
    # (tab_wdtt — имя вкладки, буквальное "WDTT").
    if [ "$dir" != "values" ]; then
      grep -h 'translatable="false"' app/src/main/res/values/strings*.xml | perl -CSD "$converter" \
        | grep -Ev "^\"($keys|ms_[^\"]*|agt_[^\"]*|app_name)\"" || true
    fi
    echo "/* iOS-only (ios/Shared/IOSStrings) */"
    cat "ios/Shared/IOSStrings/$lang.strings"
  } > "$out"
  echo "  $lang: $(grep -c '^"' "$out") строк → $out"
done
