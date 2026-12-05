#!/usr/bin/env python3
"""Checks every translation file (assets/ar.tsv, assets/ru.tsv, ...) against the texts used in the code.

Keys are the English texts passed to L.t(...) and L.f(...) (string literals joined with +). Reports, per language:
  - texts used in the code that have no entry (they would show in English),
  - entries that no code uses any more,
  - entries whose %-placeholders differ from the English text (would crash or garble at run time),
  - L.t/L.f calls whose text is not a plain literal and not a same-file "private static final String" constant
    holding one (those are resolved; anything else cannot be checked),
  - visible-looking literals passed to UI calls without L.t (heuristic).
Exit code 1 when something that breaks the app is found (missing format arguments, bad placeholders).
"""
import glob, re, sys, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "src", "org", "triprecorderng")
LANGS = sorted(glob.glob(os.path.join(ROOT, "assets", "??.tsv")))

def unesc_java(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == "\\" and i + 1 < len(s):
            n = s[i + 1]
            if n == "u" and i + 5 < len(s):
                out.append(chr(int(s[i + 2:i + 6], 16))); i += 6; continue
            out.append({"n": "\n", "t": "\t", '"': '"', "\\": "\\", "'": "'"}.get(n, n)); i += 2; continue
        out.append(c); i += 1
    return "".join(out)

def unesc_tsv(s):
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == "\\" and i + 1 < len(s):
            n = s[i + 1]
            out.append("\n" if n == "n" else "\t" if n == "t" else n); i += 2; continue
        out.append(c); i += 1
    return "".join(out)

def parse_call_arg(text, pos):
    """Reads string literals joined by + starting at pos. Returns (key or None, end_pos)."""
    parts, i, n = [], pos, len(text)
    while True:
        while i < n and text[i] in " \t\r\n": i += 1
        if i >= n or text[i] != '"': return (None, i)
        j = i + 1
        while j < n and text[j] != '"':
            j += 2 if text[j] == "\\" else 1
        parts.append(unesc_java(text[i + 1:j]))
        i = j + 1
        k = i
        while k < n and text[k] in " \t\r\n": k += 1
        if k < n and text[k] == "+":
            i = k + 1; continue
        return ("".join(parts), i)

def mask_comments_and_strings(text):
    """Replaces the insides of string/char literals and comments with '#' (keeping length and newlines), so a
    naive regex scan over the result cannot match inside them (and every position still lines up with text). '#'
    rather than a space: a \\s* right after the masked span must not read through it as more whitespace."""
    out = list(text)
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        if c == "/" and i + 1 < n and text[i + 1] == "/":
            j = i
            while j < n and text[j] != "\n":
                out[j] = "#"; j += 1
            i = j
        elif c == "/" and i + 1 < n and text[i + 1] == "*":
            j = i
            while j < n and not (text[j] == "*" and j + 1 < n and text[j + 1] == "/"):
                if text[j] != "\n": out[j] = "#"
                j += 1
            j = min(j + 2, n)
            for k in range(i, j):
                if text[k] != "\n": out[k] = "#"
            i = j
        elif c == '"' or c == "'":
            j = i + 1
            while j < n and text[j] != c:
                j += 2 if text[j] == "\\" else 1
            j = min(j + 1, n)
            for k in range(i, j):
                if text[k] != "\n": out[k] = "#"
            i = j
        else:
            i += 1
    return "".join(out)

const_decl = re.compile(r"(?:private\s+)?static\s+final\s+String\s+(\w+)\s*=\s*")
const_ref = re.compile(r"(\w+)\s*\)")

used, dynamic = {}, []
for f in sorted(glob.glob(os.path.join(SRC, "*.java"))):
    text = open(f, encoding="utf-8").read()
    masked = mask_comments_and_strings(text)
    consts = {}
    for m in const_decl.finditer(masked):
        val, _ = parse_call_arg(text, m.end())
        if val is not None:
            consts[m.group(1)] = val
    for m in re.finditer(r"\bL\.(t|f)\(", text):
        key, end = parse_call_arg(text, m.end())
        line = text.count("\n", 0, m.start()) + 1
        if key is None and end == m.end():   # nothing but a bare identifier was ever parsed here
            cm = const_ref.match(text, end)
            if cm and cm.group(1) in consts:
                key = consts[cm.group(1)]
        if key is None:
            dynamic.append((os.path.basename(f), line))
        else:
            used.setdefault(key, (os.path.basename(f), line, m.group(1)))

if "--dump" in sys.argv:   # print the texts used in the code, in source order, as JSON
    import json
    print(json.dumps(sorted(used, key=lambda k: used[k][:2]), ensure_ascii=False))
    sys.exit(0)

fmt = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z%]")
def placeholders(s):
    return sorted(x for x in fmt.findall(s) if x != "%%")

def load(tsv, name):
    table = {}
    for ln, raw in enumerate(open(tsv, encoding="utf-8"), 1):
        raw = raw.rstrip("\n")
        if not raw or raw.startswith("#"): continue
        if "\t" not in raw:
            print(f"{name} line {ln}: no tab separator"); continue
        en, tr = raw.split("\t", 1)
        en, tr = unesc_tsv(en), unesc_tsv(tr)
        if en in table: print(f"{name} line {ln}: duplicate entry: {en[:60]!r}")
        table[en] = tr
    return table

bad = 0
summary = []
for tsv in LANGS:
    name = os.path.basename(tsv)
    table = load(tsv, name)
    missing = [k for k in used if k not in table]
    unused = [k for k in table if k not in used]
    for k in sorted(missing, key=lambda x: used[x]):
        print(f"MISSING  [{name}] {used[k][0]}:{used[k][1]}  {k[:90]!r}")
    for k, v in table.items():
        if k in used and placeholders(k) != placeholders(v):
            bad += 1
            print(f"PLACEHOLDERS differ [{name}]  {k[:70]!r}  en={placeholders(k)} translated={placeholders(v)}")
        if k in used and not v.strip():
            bad += 1
            print(f"EMPTY    [{name}]  {k[:70]!r}")
    for k in sorted(unused): print(f"UNUSED   [{name}] {k[:90]!r}")
    summary.append(f"{name}: {len(table)} entries, {len(missing)} missing, {len(unused)} unused")
for f, ln in dynamic: print(f"DYNAMIC  {f}:{ln} (text is not a plain literal)")

# heuristic: literals handed to UI calls without L.t
calls = re.compile(r"\b(pill|chip|pageTitle|settingRow|toast|setTitle|setMessage|setPositiveButton|setNegativeButton|barButton|tile)\(\s*\"")
for f in sorted(glob.glob(os.path.join(SRC, "*.java"))):
    text = open(f, encoding="utf-8").read()
    for m in calls.finditer(text):
        line = text.count("\n", 0, m.start()) + 1
        print(f"UNWRAPPED {os.path.basename(f)}:{line}  {text[m.start():m.start()+70].splitlines()[0]!r}")

print(f"\n{len(used)} texts in code; " + "; ".join(summary) + f"; {bad} placeholder problems")
sys.exit(1 if bad else 0)
