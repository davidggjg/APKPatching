#!/usr/bin/env python3
"""Puts what patches say about themselves into Hebrew and writes catalog/he.json.

Patches describe themselves in English only, and there are thousands of them. The names that matter
most are translated by hand in tools/he.json, which always wins. The rest goes through MADLAD-400, an
open translation model (Apache-2.0) that runs right here, so nothing is sent to a translation service.

A line that was translated once stays translated, so after the first time only what is new takes time.
The work can be split over several machines:

    translate.py lines all.json                      what the patches of the catalog say, line by line
    translate.py part all.json out.json 0/8 25       translate every 8th line that is new, for 25 minutes
    translate.py merge all.json out-*.json           write catalog/he.json

The app looks lines up by the start of their SHA-256, see Translations.kt. Both have to split a text
into lines the same way.
"""
import concurrent.futures
import hashlib
import json
import os
import pathlib
import re
import sys
import time

import build_catalog as registry

ROOT = registry.ROOT
OUTPUT = ROOT / "catalog" / "he.json"
BY_HAND = ROOT / "tools" / "he.json"
MODEL, REVISION = "Nextcloud-AI/madlad400-3b-mt-ct2-int8", "aa32bbdeba7880eff2096ec044cb155a340a9400"
MAX_LENGTH = 1200
# "Disable x" is an order in English. In Hebrew a list of features reads better as "disabling of x"
VERBS = {
    "disable": "השבתת", "hide": "הסתרת", "remove": "הסרת", "enable": "הפעלת", "unlock": "פתיחת", "add": "הוספת",
    "change": "שינוי", "block": "חסימת", "skip": "דילוג על", "show": "הצגת", "force": "כפיית", "bypass": "עקיפת",
    "spoof": "זיוף", "restore": "שחזור", "fix": "תיקון", "keep": "שמירת", "open": "פתיחת", "customize": "התאמת",
    "replace": "החלפת", "prevent": "מניעת", "allow": "אפשור", "override": "עקיפת", "download": "הורדת", "copy": "העתקת",
    "sanitize": "ניקוי", "filter": "סינון", "increase": "הגדלת", "set": "קביעת", "use": "שימוש ב", "display": "הצגת",
}
# What the model does not know is short for something, or gets wrong every time
BEFORE = [(r"\bnav\b", "navigation"), (r"\bDMs?\b", "direct messages"), (r"\bnags?\b", "annoying messages"), (r"\btoasts?\b", "short messages")]
AFTER = [
    ("app", r"תוכנ(?:ית|ה)(?![א-ת])", "אפליקציה"), ("app", r"תוכנ(?:יות|ות)(?![א-ת])", "אפליקציות"), ("app", r"תוכנת ", "אפליקציית "), ("app", r"יישום(?![א-ת])", "אפליקציה"),
    ("icon", "אייקון", "סמל"), ("premium", "פרמיום", "פרימיום"), ("volume", r"נפח(?![א-ת])", "עוצמת השמע"),
    ("patches", r"(?:פתקים|טלאים|תיקונים)", "פאצ'ים"), ("patch", r"(?:פתק|טלאי)(?![א-ת])", "פאץ'"),
    ("feed", r"(?:זרם|זרימה|עדכון)(?![א-ת])", "פיד"), ("swip", "סלילה", "החלקה"), ("launcher", "מריצה", "מסך הבית"),
    ("post", r"הודעות(?![א-ת])", "פוסטים"), ("post", r"הודעה(?![א-ת])", "פוסט"), ("post", r"הודעת ", "פוסט "),
    ("comment", r"הערות(?![א-ת])", "תגובות"), ("comment", r"הערה(?![א-ת])", "תגובה"),
    ("feed", r"זרמים(?![א-ת])", "פידים"), ("feed", r"זרמי ", "פידים של "),
    ("banner", "כרזות", "באנרים"), ("banner", r"(?:כרזה|דגל)(?![א-ת])", "באנר"),
]


def lines_of(text):
    """The lines of [text], with those put back together that were only broken to fit a width."""
    text = re.sub(r"(?<![.:!?\n])\n[ \t]*(?=[a-z])", " ", (text or "").replace("\r", ""))
    cleaned = (re.sub(r"^[-•*] ", "", re.sub(r"[ \t\u00a0]+", " ", line).strip()) for line in text.split("\n"))
    return [line for line in cleaned if line]


def key_of(line):
    return hashlib.sha256(line.encode()).hexdigest()[:12]


def is_language(line):
    """Whether there is something to translate, unlike in a file name, a package or a size."""
    return bool(re.search(r"[A-Za-z]{3}", line)) and len(line) <= MAX_LENGTH and (
        " " in line or re.fullmatch(r"[A-Z]?[a-z]+(-[a-z]+)*", line) is not None) and not re.search(r"[\u0400-\u9fff]", line)


def collect():
    """Every line of the sources in the catalog, and whether it is the name of a patch."""
    catalog = json.loads(registry.OUTPUT.read_text())
    used = {registry.key_of(source["url"]) for source in catalog["sources"]}
    excluded = [re.compile(pattern, re.I) for pattern in catalog["excluded"]]
    generation = registry.get("/health")["generation"]
    bundles = [b for b in registry.pages("/bundles", channel="stable", ecosystem="morphe") if registry.key_of(b["source"]["url"]) in used]
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        patches = [patch for found in pool.map(lambda b: registry.patches_of(b, generation), bundles) for patch in found]
    lines = {}
    for patch in patches:
        packages = [p.get("name") or p.get("package_name") or "" for p in patch.get("packages") or []]
        if packages and all(any(e.fullmatch(name) for e in excluded) for name in packages):
            continue
        for line in lines_of(patch.get("name")):
            lines[line] = True
        texts = [patch.get("description")]
        for option in patch.get("options") or []:
            texts += [option.get("title"), option.get("description"), *(option.get("values") or {})]
        for text in texts:
            for line in lines_of(text):
                lines.setdefault(line, False)
    return {line: is_name for line, is_name in sorted(lines.items()) if is_language(line)}


def by_hand():
    """Hebrew by the English in lower case, as sources do not agree on "Hide ads" or "Hide Ads"."""
    return {line.lower(): hebrew for line, hebrew in json.loads(BY_HAND.read_text()).items()}


def known():
    return json.loads(OUTPUT.read_text()) if OUTPUT.is_file() else {}


def prepared(text):
    for short, long in BEFORE:
        text = re.sub(short, long, text)
    return text


def polished(source, hebrew):
    for word, wrong, right in AFTER:
        if word == "post" and re.search("message|notif|announce", source, re.I):
            continue
        if word in source.lower():
            hebrew = re.sub(wrong, right, hebrew)
    # It puts spaces into versions and names, as in "2026. 24. 0"
    for whole in set(re.findall(r"\w+(?:\.\w+)+", source)):
        hebrew = re.sub(r"\. ?".join(map(re.escape, whole.split("."))), whole, hebrew)
    # A name in Latin letters is held apart from what is put before it
    hebrew = re.sub(r"(?<![א-ת])(ל|ב|ו|מ|ה|ש)- ?(?=[A-Za-z])", r"\1-", hebrew)
    hebrew = re.sub(r"(?<![א-ת])([לבומהש])(?=[A-Za-z])", r"\1-", hebrew).replace("שימוש בה", "שימוש ב")
    # Out of nowhere it likes to end with "Name" or "Comment"
    tail = re.search(r"\s*([A-Za-z]+)$", hebrew)
    if tail and tail[1].lower() not in source.lower():
        hebrew = hebrew[:tail.start()]
    return hebrew if source.endswith(".") else hebrew.rstrip(".")


def is_sound(source, hebrew):
    """Models now and then drop a part, repeat themselves or make something up. English is better than that."""
    if not re.search(r"[א-ת]{2}", hebrew) or not 0.25 <= len(hebrew) / len(source) <= 2 + 12 / len(source):
        return False
    if re.search(r"[\u0400-\u04ff\u0600-\u06ff\u3000-\u9fff\ufffd]|(.{2,}?)\1{3,}", hebrew):
        return False
    if any(word.lower() not in source.lower() for word in re.findall(r"[A-Za-z]{4,}", hebrew)):
        return False
    # It learned from the web, and at times goes on as if a short text was the title of a page
    if re.search("ויקי|האתר הרשמי|האינטרנט הרשמי", hebrew):
        return False
    if "premium" in source.lower() and "פרימיום" not in hebrew and "premium" not in hebrew.lower():
        return False
    return all(number in hebrew for number in re.findall(r"\d[\d.]*\d", source)) and \
        all(link in hebrew for link in re.findall(r"https?://[^\s)]+[^\s).,]", source))


def load_model():
    import ctranslate2
    import sentencepiece
    path = os.environ.get("MODEL_DIR")
    if not path:
        import huggingface_hub
        path = huggingface_hub.snapshot_download(MODEL, revision=REVISION)
    pieces = sentencepiece.SentencePieceProcessor(f"{path}/spiece.model")
    model = ctranslate2.Translator(path, compute_type="int8", inter_threads=1, intra_threads=4)

    def translate(texts):
        tokens = [pieces.encode("<2he> " + text, out_type=str) + ["</s>"] for text in texts]
        found = model.translate_batch(tokens, beam_size=4 if max(map(len, texts)) < 80 else 2, max_batch_size=1024, batch_type="tokens",
                                      max_decoding_length=400, repetition_penalty=1.1)
        return [re.sub(r"\s+", " ", pieces.decode(item.hypotheses[0])).strip() for item in found]
    return translate


def split_name(name):
    """The Hebrew a name starts with, and what of it is left for the model."""
    verb, _, rest = name.partition(" ")
    if verb.lower() not in VERBS or not rest or " and " in rest and rest.split(" and ")[1].split(" ")[0].lower() in VERBS:
        return "", name
    return VERBS[verb.lower()], rest[0].upper() + rest[1:]


def translate_part(lines, index, count, minutes, translate=None):
    done = known()
    manual = by_hand()
    # Names first, as they are what everyone sees. The part goes by content, so parts never overlap
    left = [line for line in lines if key_of(line) not in done and line.lower() not in manual and int(key_of(line), 16) % count == index]
    left.sort(key=lambda line: (not lines[line], len(line)))
    print(f"{len(left)} lines, {sum(map(len, left))} characters", file=sys.stderr)
    found, dropped, start = {}, 0, time.time()
    if not left:
        return found
    translate = translate or load_model()
    for at in range(0, len(left), 48):
        if time.time() - start > minutes * 60:
            print(f"Out of time with {len(left) - at} lines left for the next run", file=sys.stderr)
            break
        batch = left[at:at + 48]
        parts = [split_name(line) if lines[line] else ("", line) for line in batch]
        for line, (verb, rest), hebrew in zip(batch, parts, translate([prepared(rest) for _, rest in parts])):
            hebrew = polished(line, hebrew)
            hebrew = (verb + ("" if verb.endswith(" ב") else " ") + hebrew).strip() if verb else hebrew
            if is_sound(line, hebrew):
                found[key_of(line)] = hebrew
            else:
                dropped += 1
                found[key_of(line)] = ""  # So it is not tried again every week
    print(f"{len(found)} translated, {dropped} of them not well enough", file=sys.stderr)
    return found


def merge(lines, parts):
    result = known()
    for part in parts:
        result.update(json.loads(pathlib.Path(part).read_text()))
    # What was learned about the mistakes of the model since then goes for what is there already, too
    result.update({key_of(line): polished(line, result[key_of(line)]) for line in lines if result.get(key_of(line))})
    manual = by_hand()
    lines = {**lines, **json.loads(BY_HAND.read_text())}
    result.update({key_of(line): manual[line.lower()] for line in lines if line.lower() in manual})
    wanted = {key_of(line) for line in lines}
    result = {key: result[key] for key in sorted(result) if key in wanted}
    OUTPUT.write_text(json.dumps(result, ensure_ascii=False, separators=(",", ":"), indent=0) + "\n")
    print(f"{sum(map(bool, result.values()))} of {len(wanted)} lines in Hebrew, {OUTPUT.stat().st_size // 1024} KB", file=sys.stderr)


def main():
    command, everything, *rest = sys.argv[1:]
    if command == "lines":
        lines = collect()
        pathlib.Path(everything).write_text(json.dumps(lines, ensure_ascii=False))
        print(f"{len(lines)} lines, {sum(map(len, lines))} characters", file=sys.stderr)
        return
    lines = json.loads(pathlib.Path(everything).read_text())
    if command == "part":
        output, share, minutes = rest
        index, count = map(int, share.split("/"))
        pathlib.Path(output).write_text(json.dumps(translate_part(lines, index, count, float(minutes)), ensure_ascii=False))
    elif command == "merge":
        merge(lines, rest)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
