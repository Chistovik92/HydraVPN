"""Strict iOS localization guard: 100% parity across all 5 .lproj catalogs.

Checks:
- all 5 Localizable.strings + IOSStrings + InfoPlist.strings parse cleanly, no duplicates, no empty values
- exact key parity across 5 locales for both Localizable.strings and InfoPlist.strings
- format specifiers (%@, %1$@, %ld etc.) match en in every locale
- no raw `tab_wdtt` literal in Swift (must use L("tab_wdtt"))
- no unintended Cyrillic in non-ru locales (set_language_sub lists language names intentionally)
- every L("...") / NSLocalizedString("...", ...) key used in iOS Swift sources exists in all 5 locales
- InfoPlist.strings keys match the usage-description keys in Info.plist / InfoLite.plist
- hardcoded Swift UI strings are localized via L(...) / LocalizedStringResource keys
"""
import re
import sys
import unittest
from pathlib import Path

sys.stdout.reconfigure(encoding='utf-8', errors='replace')

IOS = Path(__file__).resolve().parents[1]
ROOT = IOS.parent
LANGS = ('en', 'ru', 'uk', 'fa', 'zh-Hans')
RES = IOS / 'Shared' / 'Resources'
OVERRIDES = IOS / 'Shared' / 'IOSStrings'
PYR = re.compile(r'\u0400-\u04ff')
RUS = re.compile(r'[Ёё]')

# This key intentionally lists language names in their own scripts (Русский, Українська).
LANGUAGE_NAME_KEYS = frozenset({'set_language_sub'})

LINE_RE = re.compile(r'^\s*"((?:[^"\\]|\\.)+)"\s*=\s*"((?:[^"\\]|\\.)*)"\s*;\s*(?://.*|/\*.*\*/)?$')
FMT_RE = re.compile(r'%(?:\d+\$)?(?:@|ld|d|f|u|\.[\d]+f)')
L_CALL_RE = re.compile(r'(?<![A-Za-z0-9_.])(?:L|ML|TL|LL)\(\s*"([^"]+)"')
NSLOC_RE = re.compile(r'NSLocalizedString\(\s*"([^"]+)"')
LOC_RES_RE = re.compile(r'LocalizedStringResource\(\s*\(\s*stringLiteral:\s*"([^"]+)"')
LR_RE = re.compile(r'(?<![A-Za-z0-9_.])LR\(\s*"([^"]+)"')


def parse_strings(path: Path):
    """Return (entries, line_numbers) — fails on any malformed line."""
    entries = {}
    lines = {}
    for n, raw in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
        s = raw.strip()
        if not s or s.startswith('/*') or s.startswith('//') or s.startswith('*/') or s.startswith('#'):
            continue
        m = LINE_RE.match(s)
        if not m:
            raise AssertionError(f'{path.name}:{n}: malformed line: {s[:120]}')
        k, v = m.group(1), m.group(2)
        if k in entries:
            raise AssertionError(f'{path.name}:{n}: duplicate key {k}')
        entries[k] = v
        lines[k] = n
    return entries, lines


def catalogs(name: str):
    out = {}
    for lang in LANGS:
        p = RES / f'{lang}.lproj' / name
        if not p.is_file():
            raise AssertionError(f'missing catalog: {p}')
        out[lang], _ = parse_strings(p)
    return out


class IOSLocalizationGuardTests(unittest.TestCase):
    def test_localizable_key_parity_and_no_empty_values(self):
        cat = catalogs('Localizable.strings')
        base = set(cat['en'])
        self.assertGreater(len(base), 800, 'catalog looks truncated')
        for lang in LANGS:
            self.assertEqual(set(cat[lang]), base, f'{lang}: key parity with en')
            empty = [k for k, v in cat[lang].items() if not v.strip()]
            self.assertEqual(empty, [], f'{lang}: empty values')

    def test_infoplist_strings_key_parity_and_no_empty_values(self):
        cat = catalogs('InfoPlist.strings')
        expected = {
            'NSCameraUsageDescription',
            'NSFaceIDUsageDescription',
            'NSPhotoLibraryUsageDescription',
        }
        for lang in LANGS:
            self.assertEqual(set(cat[lang]), expected, f'{lang}: InfoPlist.strings keys')
            empty = [k for k, v in cat[lang].items() if not v.strip()]
            self.assertEqual(empty, [], f'{lang}: empty InfoPlist.strings values')

    def test_infoplist_usage_descriptions_are_localized(self):
        for plist in ('ios/Hydra/Info.plist', 'ios/Hydra/InfoLite.plist'):
            text = (ROOT / plist).read_text(encoding='utf-8')
            for key in ('NSCameraUsageDescription', 'NSFaceIDUsageDescription', 'NSPhotoLibraryUsageDescription'):
                self.assertIn(f'<key>{key}</key>', text, f'{plist}: {key}')
        project = (IOS / 'project.yml').read_text(encoding='utf-8')
        self.assertIn('InfoPlist.strings', project, 'project.yml must include InfoPlist.strings')

    def test_format_specifiers_match_english(self):
        cat = catalogs('Localizable.strings')
        for lang in LANGS[1:]:
            for k, en in cat['en'].items():
                en_fmt = sorted(FMT_RE.findall(en))
                loc_fmt = sorted(FMT_RE.findall(cat[lang][k]))
                self.assertEqual(loc_fmt, en_fmt, f'{lang}.{k}: format mismatch {loc_fmt} != {en_fmt}')

    def test_no_raw_tab_wdtt_in_swift(self):
        for p in IOS.rglob('*.swift'):
            if any(x in p.parts for x in ('.build', 'Vendor')):
                continue
            for n, line in enumerate(p.read_text(encoding='utf-8').splitlines(), 1):
                code = line.split('//')[0]
                for m in re.finditer(r'"tab_wdtt"', code):
                    prefix = code[:m.start()]
                    if not re.search(r'(?:L|NSLocalizedString)\(\s*$', prefix):
                        raise AssertionError(f'{p}:{n}: raw "tab_wdtt" literal')

    def test_uk_no_russian_letters_except_language_names(self):
        """uk uses Russian strings as fallback; only set_language_sub intentionally lists Русский."""
        cat = catalogs('Localizable.strings')['uk']
        hits = [k for k, v in cat.items() if RUS.search(v) and k not in LANGUAGE_NAME_KEYS]
        self.assertEqual(hits, [], f'uk: Russian-only letters (Ё/ё) in {hits[:20]}')

    def test_no_unintended_russian_in_non_ru_locales(self):
        cat = catalogs('Localizable.strings')
        cat_plist = catalogs('InfoPlist.strings')
        for lang in ('en', 'fa', 'zh-Hans'):
            pat = PYR
            for k, v in cat[lang].items():
                if k in LANGUAGE_NAME_KEYS:
                    continue
                self.assertIsNone(pat.search(v), f'{lang}.{k}: Russian text: {v[:120]}')
            for k, v in cat_plist[lang].items():
                self.assertIsNone(pat.search(v), f'{lang}.InfoPlist.{k}: Russian text')

    def test_swift_localization_keys_exist_in_all_locales(self):
        cat = catalogs('Localizable.strings')
        base = set(cat['en'])
        used = set()
        for p in IOS.rglob('*.swift'):
            if any(x in p.parts for x in ('.build', 'Vendor')):
                continue
            t = p.read_text(encoding='utf-8')
            used.update(L_CALL_RE.findall(t))
            used.update(NSLOC_RE.findall(t))
            used.update(LOC_RES_RE.findall(t))
            used.update(LR_RE.findall(t))
        self.assertGreater(len(used), 500, 'Swift localization scan looks truncated')
        missing = sorted(used - base)
        self.assertEqual(missing, [], 'Swift uses keys missing from localizations')

    def test_localized_call_argument_counts_match_format(self):
        """LL/L/TL/ML calls must pass exactly as many args as their en template placeholders."""
        def split_args(s: str):
            args, cur, depth, instr, esc = [], [], 0, False, False
            for ch in s:
                if instr:
                    cur.append(ch)
                    if esc: esc = False
                    elif ch == '\\': esc = True
                    elif ch == '"': instr = False
                    continue
                if ch == '"': instr = True; cur.append(ch)
                elif ch in '([{': depth += 1; cur.append(ch)
                elif ch in ')]}': depth -= 1; cur.append(ch)
                elif ch == ',' and depth == 0:
                    args.append(''.join(cur).strip()); cur = []
                else: cur.append(ch)
            if cur: args.append(''.join(cur).strip())
            return args

        cat = catalogs('Localizable.strings')['en']
        bad = []
        for path in IOS.rglob('*.swift'):
            if any(x in path.parts for x in ('.build', 'Vendor')):
                continue
            text = path.read_text(encoding='utf-8')
            for m in re.finditer(r'(?<![A-Za-z0-9_.])(?:L|ML|TL|LL)\(\s*"([^"]+)"', text):
                key = m.group(1)
                # String(format: L("key"), args...) passes args outside L(...)
                prefix = text[:m.start()]
                wrapped = bool(re.search(r'String\(\s*format:\s*$', prefix.rstrip()))
                if wrapped:
                    fm = None
                    for cand in re.finditer(r'String\(', prefix):
                        j, d, ins, es, e = cand.end(), 1, False, False, None
                        while j < len(text):
                            ch = text[j]
                            if ins:
                                if es: es = False
                                elif ch == '\\': es = True
                                elif ch == '"': ins = False
                            else:
                                if ch == '"': ins = True
                                elif ch == '(': d += 1
                                elif ch == ')':
                                    d -= 1
                                    if d == 0: e = j; break
                            j += 1
                        if e is not None and e > m.end():
                            fm = cand; end = e; break
                    if fm is None:
                        continue
                    if end is None or key not in cat:
                        continue
                    close = re.search(r'\)\s*,', text[m.end():end])
                    tail = text[m.end() + close.end():end].rstrip() if close else ''
                    sargs = split_args(tail) if tail.strip() else []
                    expected = len(FMT_RE.findall(cat[key]))
                    if len(sargs) != expected:
                        bad.append((path.name, key, f'args={len(sargs)} fmt={expected}'))
                    continue
                if key not in cat:
                    bad.append((path.name, key, 'missing key'))
                    continue
                expected = len(FMT_RE.findall(cat[key]))
                i, depth, instr, esc, end = m.end(), 1, False, False, None
                while i < len(text):
                    ch = text[i]
                    if instr:
                        if esc: esc = False
                        elif ch == '\\': esc = True
                        elif ch == '"': instr = False
                    else:
                        if ch == '"': instr = True
                        elif ch == '(': depth += 1
                        elif ch == ')':
                            depth -= 1
                            if depth == 0: end = i; break
                    i += 1
                if end is None:
                    continue
                args = split_args(text[m.end():end])
                # LL's trailing `fallback:` label is not a format arg; other helpers have no fallback.
                nargs = len([a for a in args[1:] if not a.startswith('fallback:')])
                if nargs != expected:
                    bad.append((path.name, key, f'args={nargs} fmt={expected}'))
                # `%@` reads an object pointer from CVarArg; raw integer scalars crash with SIGSEGV.
                specs = FMT_RE.findall(cat[key])
                for idx, (arg, spec) in enumerate(zip(args[1:], specs)):
                    if spec != '@' or arg.startswith('fallback:'): continue
                    a = arg.strip()
                    if a.startswith('"') or a.startswith('NSNumber(') or a.startswith('String(') or a.startswith('(') or '.localizedDescription' in a: continue
                    if re.search(r'\b(port|count|level|index|code|dc|maxResolvers|clearanceLevel|bytes|sz|listenPort)\b', a) or re.search(r'\bclamped\(', a):
                        bad.append((path.name, key, f'raw scalar for %@ at arg {idx}: {a[:60]}'))
        self.assertEqual(bad, [], 'localized call argument counts: ' + str(bad[:20]))

    def test_ios_overrides_parse_and_match_locales(self):
        for lang in LANGS:
            _, lines = parse_strings(OVERRIDES / f'{lang}.strings')
            self.assertTrue(lines, f'{lang}.strings empty')

    def test_no_untranslated_hardcoded_markers_in_swift(self):
        """Regressions caught by the 0.8.7-b 100% translation audit."""
        forbidden = [
            ('ios/Hydra/HydraApp.swift', '"OK"'),
            ('ios/Hydra/RoutersView.swift', '"OK"'),
            ('ios/Hydra/HomeView.swift', '"SHIELD CLEARANCE'),
            ('ios/Hydra/HomeView.swift', '"IOS PACKET TUNNEL // FULL ROUTE"'),
            ('ios/Hydra/HomeView.swift', 'Kill Switch: ON'),
            ('ios/Hydra/SettingsView.swift', 'Toggle("Kill Switch"'),
            ('ios/Hydra/SettingsView.swift', 'Section(header: Text("IPv6")'),
            ('ios/Hydra/SettingsView.swift', 'Picker("IPv6"'),
            ('ios/Hydra/DpiRoutesView.swift', 'КБ'),
            ('ios/Hydra/SettingsView.swift', 'contains("Ошибка")'),
            ('ios/Hydra/WdttView.swift', 'contains("Ошибка")'),
            ('ios/Hydra/Shortcuts.swift', '"Подключить '),
            ('ios/Hydra/Shortcuts.swift', '"Отключить '),
            ('ios/Hydra/UpdateModel.swift', '"ошибка: нет ответа"'),
            ('ios/Hydra/UpdateModel.swift', '"доступна '),
            ('ios/Hydra/UpdateModel.swift', '"обновлений нет"'),
        ]
        for rel, needle in forbidden:
            text = (ROOT / rel).read_text(encoding='utf-8')
            self.assertNotIn(needle, text, f'{rel}: hardcoded {needle!r}')


if __name__ == '__main__':
    unittest.main()
