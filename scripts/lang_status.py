#!/usr/bin/env python3
"""Language file helper for SkinSet (plan S6.1).

  python -I scripts/lang_status.py --add     add the 12 fixed keys (plan section 2)
  python -I scripts/lang_status.py --report  list keys whose value still equals English

--add: keys are appended at the end of every file, in the order of en_us.json.
en_us and ru_ru get the real text; every other file gets the English text as a fallback.
Existing keys, their order and the file format (UTF-8, tabs, LF, no BOM) are kept.
Keys that already exist in a file are not touched.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LANG_DIR = ROOT / "src" / "client" / "resources" / "assets" / "skinset" / "lang"

# key, en_us, ru_ru (plan section 2)
NEW_KEYS = [
    ("skinset.sync.title",
     "New skin on this server",
     "Новый скин на сервере"),
    ("skinset.sync.no_server",
     "Others see your new skin after you rejoin this server",
     "Другие увидят новый скин после вашего перезахода на сервер"),
    ("skinset.sync.relay_only",
     "SkinSet players see it now; others after you rejoin",
     "Игроки SkinSet видят сразу, остальные после вашего перезахода"),
    ("skinset.sync.waiting",
     "SkinSet players see it now; the server is getting it from Mojang for the others",
     "Игроки SkinSet видят сразу; сервер получает скин от Mojang для остальных"),
    ("skinset.sync.shown",
     "Everyone on this server now sees your new skin",
     "Теперь новый скин видят все на сервере"),
    ("skinset.sync.gave_up",
     "Mojang has not handed out the new skin yet: players without SkinSet see it after you rejoin",
     "Mojang ещё не выдал новый скин: игроки без SkinSet увидят его после вашего перезахода"),
    ("skinset.sync.not_possible",
     "This server does not use Mojang accounts: only SkinSet players see your new skin",
     "Этот сервер не использует аккаунты Mojang: новый скин видят только игроки SkinSet"),
    ("skinset.narration.item",
     "%1$s, %2$s of %3$s",
     "%1$s, %2$s из %3$s"),
    ("skinset.narration.value",
     "%1$s: %2$s",
     "%1$s: %2$s"),
    ("skinset.narration.accent",
     "Interface color: %s",
     "Цвет интерфейса: %s"),
    ("skinset.narration.menu",
     "Menu, %s items",
     "Меню, пунктов: %s"),
    ("skinset.narration.keys",
     "Arrows to move, Enter to choose, Escape to close",
     "Стрелки — выбор, Enter — подтвердить, Escape — закрыть"),
]

EN_FILE = "en_us.json"
RU_FILE = "ru_ru.json"

# Locales whose English variant is intentional: not reported as lagging.
ENGLISH_VARIANTS = {"en_au", "en_ca", "en_gb", "en_nz", "en_ud", "enws", "enp", "en_pt", "lol_us"}

FILE_TEMPLATE_END = re.compile(r"^\}\s*$")


def read_lang(path: Path) -> dict:
    raw = path.read_bytes()
    if raw.startswith(b"\xef\xbb\xbf"):
        raise SystemExit(f"{path.name}: has a BOM, refusing to change it")
    return json.loads(raw.decode("utf-8"))


def add_keys_to_text(text: str, additions: list[tuple[str, str]]) -> str:
    """Insert `"key": "value"` lines before the closing brace, tab-indented like the files."""
    lines = text.split("\n")
    # index of the closing brace (last line that is just "}")
    close_idx = max(i for i, line in enumerate(lines) if FILE_TEMPLATE_END.match(line))
    # last content line before the brace must get a trailing comma
    prev_idx = max(i for i in range(close_idx) if lines[i].strip())
    if not lines[prev_idx].rstrip().endswith(","):
        lines[prev_idx] = lines[prev_idx].rstrip() + ","
    new_lines = []
    for n, (key, value) in enumerate(additions):
        comma = "," if n < len(additions) - 1 else ""
        new_lines.append("\t" + json.dumps(key, ensure_ascii=False) + ": "
                         + json.dumps(value, ensure_ascii=False) + comma)
    lines[close_idx:close_idx] = new_lines
    return "\n".join(lines)


def cmd_add() -> int:
    files = sorted(LANG_DIR.glob("*.json"))
    en_map = {k: en for k, en, _ in NEW_KEYS}
    ru_map = {k: ru for k, _, ru in NEW_KEYS}
    changed = 0
    for path in files:
        data = read_lang(path)
        additions = []
        for key, en, _ in NEW_KEYS:
            if key in data:
                continue
            if path.name == EN_FILE:
                value = en_map[key]
            elif path.name == RU_FILE:
                value = ru_map[key]
            else:
                value = en_map[key]  # English fallback
            additions.append((key, value))
        if not additions:
            continue
        text = path.read_bytes().decode("utf-8")
        newline_crlf = "\r\n" in text
        if newline_crlf:
            raise SystemExit(f"{path.name}: CRLF line endings, refusing to guess")
        new_text = add_keys_to_text(text, additions)
        path.write_bytes(new_text.encode("utf-8"))
        # verify the result still parses and keeps the old keys in the old order
        after = read_lang(path)
        old_keys = list(data.keys())
        if list(after.keys())[:len(old_keys)] != old_keys:
            raise SystemExit(f"{path.name}: key order changed, check the file")
        missing = [k for k, _, _ in NEW_KEYS if k not in after]
        if missing:
            raise SystemExit(f"{path.name}: keys still missing: {missing}")
        changed += 1
    print(f"--add: {changed} files changed out of {len(files)}")
    return 0


def cmd_report() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    en = read_lang(LANG_DIR / EN_FILE)
    ru = read_lang(LANG_DIR / RU_FILE)
    # Keys where ru_ru is also English: names and brands, not translated on purpose.
    brand_keys = sorted(k for k in en if ru.get(k) == en[k])
    print(f"Language files in {LANG_DIR}")
    print(f"Keys in en_us: {len(en)}")
    print(f"Keys excluded (ru_ru equals en_us, brand/name): {len(brand_keys)}")
    for k in brand_keys:
        print(f"  {k}")
    print()
    lagging_files = []
    zero_files = []
    variant_files = []
    total_lag = 0
    checked = 0
    for path in sorted(LANG_DIR.glob("*.json")):
        code = path.stem
        if code == "en_us":
            continue
        data = read_lang(path)
        if code in ENGLISH_VARIANTS:
            variant_files.append(code)
            continue
        checked += 1
        lag = [k for k in en if k not in brand_keys and k in data and data[k] == en[k]]
        missing = [k for k in en if k not in data]
        n = len(lag) + len(missing)
        total_lag += n
        if n == 0:
            zero_files.append(code)
            continue
        lagging_files.append((code, n))
        print(f"{path.name}: {n} lagging ({len(lag)} equal English, {len(missing)} missing)")
        for k in missing:
            print(f"  MISSING {k}")
        for k in lag:
            print(f"  {k}")
        print()
    print("SUMMARY")
    print(f"Checked files (excluding en_us and English variants): {checked}")
    print(f"English variants skipped: {len(variant_files)} ({', '.join(sorted(variant_files))})")
    print(f"Files with 0 lagging keys: {len(zero_files)}")
    print(f"Files with lagging keys: {len(lagging_files)}")
    print(f"Total lagging entries: {total_lag}")
    if lagging_files:
        counts = sorted({n for _, n in lagging_files})
        print(f"Lagging count per file: min {counts[0]}, max {counts[-1]}")
    return 0


def main(argv: list[str]) -> int:
    if argv == ["--add"]:
        return cmd_add()
    if argv == ["--report"]:
        return cmd_report()
    print("usage: lang_status.py --add | --report", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
