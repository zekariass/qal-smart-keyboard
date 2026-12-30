#!/usr/bin/env python3
"""Builds the word lists and next-word pairs of the typing packs from openly licensed text. Stdlib only.

  python -I language-data/scripts/build_wordlists.py --downloads DIR --fetch   download the sources, then build
  python -I language-data/scripts/build_wordlists.py --downloads DIR           build from files already there
  python language-data/scripts/build_seed_packs.py                             then pack them (see README.md)

DIR is a directory OUTSIDE the repository (raw dumps are never committed). Downloaded files are untrusted data:
they are only parsed here (streamed, never extracted to disk, never executed).

Outputs (committed):
  seed/wordlists/<lang>.words.tsv    word<TAB>frequency (occurrences per 500 million words, weighted)
  seed/bigrams/<lang>.pairs.tsv      previous<TAB>next<TAB>score (1000 x probability of next after previous)
  seed/sources.json                  every raw source: URL, licence, attribution, bytes read, SHA-256
  review/<lang>-top300.md            the most frequent words and pairs, for a native speaker to look over

The hand-written seed/wordlists/<lang>.seed.tsv and seed/bigrams/<lang>.seed.tsv (greetings and everyday words the web
under-represents) are merged in.
"""
import argparse
import bz2
import datetime
import gzip
import hashlib
import io
import json
import re
import sys
import tarfile
import unicodedata
import urllib.request
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

LD = Path(__file__).resolve().parent.parent
ROOT = LD.parent
SEED = LD / "seed"
REVIEW = LD / "review"

# ----------------------------------------------------------------------------- sources

_MADLAD = "https://huggingface.co/datasets/allenai/MADLAD-400/resolve/9d886a76bd8fa69b294f2dd3843dacb8388ee5a5/data"
_WIKI = "https://dumps.wikimedia.org/{w}/20261201/{w}-20261201-pages-articles.xml.bz2"
_TATOEBA = "https://downloads.tatoeba.org/exports/per_language/{l}/{l}_sentences.tsv.bz2"
MB = 1024 * 1024


def _src(file, url, kind, licence, attribution, limit=None):
    return {"file": file, "url": url, "kind": kind, "licenseCode": licence, "attribution": attribution, "limit": limit}


def _wiki(code, name, limit=None):
    return _src("%s.xml.bz2" % code, _WIKI.format(w=code), "wiki", "CC-BY-SA-4.0",
                "Text of %s, by its contributors, CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/); "
                "words and word pairs counted from it" % name, limit)


def _madlad(code, name, limit=None):
    return _src("madlad-%s.jsonl.gz" % code, "%s/%s/%s_clean_0000.jsonl.gz" % (_MADLAD, code, code), "jsonl",
                "CC-BY-4.0",
                "MADLAD-400 (%s, clean), Kudugunta et al. 2023, Google Research / Ai2, CC BY 4.0 "
                "(https://huggingface.co/datasets/allenai/MADLAD-400); built from Common Crawl web text" % name, limit)


def _tatoeba(code, name):
    return _src("tatoeba-%s.tsv.bz2" % code, _TATOEBA.format(l=code), "tatoeba", "CC-BY-2.0-FR",
                "Tatoeba %s sentences (https://tatoeba.org), by its contributors, CC BY 2.0 FR" % name)


SCOWL = _src("scowl.tar.gz", "https://downloads.sourceforge.net/wordlist/scowl-2020.12.07.tar.gz", "scowl",
             "LicenseRef-SCOWL",
             "SCOWL 2020.12.07, Copyright 2000-2018 Kevin Atkinson (http://wordlist.aspell.net/)")

# `limit` reads only the first N bytes of a very large file (pinned file + fixed length = the same input every time).
# `weight` is each source's share of the frequency estimate.
CORPORA = {
    "en": [(_wiki("simplewiki", "Simple English Wikipedia", 60 * MB), 0.5), (_tatoeba("eng", "English"), 0.5)],
    "am": [(_madlad("am", "Amharic", 70 * MB), 0.75), (_wiki("amwiki", "Amharic Wikipedia"), 0.25)],
    "ti": [(_madlad("ti", "Tigrinya"), 0.7), (_wiki("tiwiki", "Tigrinya Wikipedia"), 0.2),
           (_tatoeba("tir", "Tigrinya"), 0.1)],
    "om": [(_madlad("om", "Afaan Oromoo"), 0.7), (_wiki("omwiki", "Afaan Oromoo Wikipedia"), 0.3)],
}

# min_count / min_docs: how often, and in how many separate documents, a word must occur so that typos fall out.
# For English the SCOWL list decides which words are valid; the counts only rank them.
SETTINGS = {
    "en": {"max_words": 100_000, "max_pairs": 90_000, "min_pair": 4},
    "am": {"max_words": 100_000, "max_pairs": 90_000, "min_pair": 5, "min_count": 8, "min_docs": 5},
    "ti": {"max_words": 70_000, "max_pairs": 40_000, "min_pair": 3, "min_count": 4, "min_docs": 3},
    "om": {"max_words": 60_000, "max_pairs": 50_000, "min_pair": 3, "min_count": 5, "min_docs": 3},
}
SCALE = 500_000_000
PREV_WORDS, NEXT_WORDS, NEXT_PER_WORD = 20_000, 50_000, 8
SEED_PAIR_SCORE = 150

# ----------------------------------------------------------------------------- reading


class _Limited(io.RawIOBase):
    """The first `limit` bytes of a binary file."""

    def __init__(self, f, limit):
        self.f, self.left = f, limit

    def readable(self):
        return True

    def readinto(self, b):
        data = self.f.read(min(len(b), self.left))
        b[:len(data)] = data
        self.left -= len(data)
        return len(data)


def fetch(src, downloads):
    path = downloads / src["file"]
    if path.is_file():
        return
    req = urllib.request.Request(src["url"], headers={"User-Agent": "wordlist-build/1.0"})
    if src["limit"]:
        req.add_header("Range", "bytes=0-%d" % (src["limit"] - 1))
    print("downloading", src["url"], flush=True)
    part = path.with_suffix(path.suffix + ".part")
    left = src["limit"] or float("inf")
    with urllib.request.urlopen(req, timeout=120) as r, open(part, "wb") as out:
        while left > 0:
            chunk = r.read(int(min(MB, left)))
            if not chunk:
                break
            out.write(chunk)
            left -= len(chunk)
    part.replace(path)


_WIKI_DROP = [
    re.compile(r"<!--.*?-->", re.S),
    re.compile(r"<ref[^>/]*/>"),
    re.compile(r"<ref[^>]*>.*?</ref>", re.S | re.I),
    re.compile(r"<(math|code|pre|source|syntaxhighlight|gallery|timeline|score|chem)\b.*?</\1>", re.S | re.I),
]
_WIKI_TEMPLATE = re.compile(r"\{\{[^{}]*\}\}")
_WIKI_TABLE = re.compile(r"\{\|(?:(?!\{\|).)*?\|\}", re.S)
_WIKI_INNER_LINK = re.compile(r"\[\[([^\[\]]*)\]\]")
_WIKI_EXT_LINK = re.compile(r"\[(?:https?:|//|ftp:)[^\s\]]*([^\]]*)\]")
_WIKI_URL = re.compile(r"(?:https?://|www\.)\S+")
_WIKI_TAG = re.compile(r"</?[a-zA-Z][^<>]{0,300}>")
_WIKI_LINE = re.compile(r"^[ \t]*(?:=+|[*#:;]+|\||!).*?$", re.M)


def _link(m):
    body = m.group(1)
    target = body.split("|", 1)[0]
    # File, category and interlanguage links ([[am:...]]) are not running text.
    if ":" in target:
        return " "
    return body.rsplit("|", 1)[-1]


def strip_wiki(text):
    import html
    for rx in _WIKI_DROP:
        text = rx.sub(" ", text)
    for rx in (_WIKI_TEMPLATE, _WIKI_TABLE):
        for _ in range(8):
            text, n = rx.subn(" ", text)
            if not n:
                break
    for _ in range(4):
        text, n = _WIKI_INNER_LINK.subn(_link, text)
        if not n:
            break
    text = _WIKI_EXT_LINK.sub(r" \1 ", text)
    text = html.unescape(_WIKI_URL.sub(" ", text))
    text = _WIKI_TAG.sub(" ", text)
    # Headings, list items and table rows are fragments, not sentences: they would make false word pairs.
    text = _WIKI_LINE.sub("\n", text)
    text = re.sub(r"'{2,}", "", text)
    return re.sub(r"__[A-Z]+__|\{\{|\}\}|\[\[|\]\]", " ", text)


def documents(src, downloads):
    """Plain-text documents of one source. A source cut at `limit` simply ends at the cut."""
    path = downloads / src["file"]
    with open(path, "rb") as raw:
        f = io.BufferedReader(_Limited(raw, src["limit"])) if src["limit"] else raw
        try:
            if src["kind"] == "wiki":
                ns = text = redirect = root = None
                for event, el in ET.iterparse(bz2.BZ2File(f), events=("start", "end")):
                    if event == "start":
                        root = el if root is None else root
                        continue
                    tag = el.tag.rsplit("}", 1)[-1]
                    if tag == "ns":
                        ns = el.text
                    elif tag == "redirect":
                        redirect = True
                    elif tag == "text":
                        text = el.text
                    elif tag == "page":
                        if ns == "0" and not redirect and text:
                            yield strip_wiki(text)
                        ns = text = redirect = None
                        root.clear()  # or every parsed page stays in memory
            elif src["kind"] == "jsonl":
                for line in gzip.GzipFile(fileobj=f):
                    yield json.loads(line)["text"]
            elif src["kind"] == "tatoeba":
                for line in bz2.BZ2File(f):
                    parts = line.decode("utf-8", "replace").rstrip("\n").split("\t")
                    if len(parts) >= 3:
                        yield parts[2]
        except (EOFError, ET.ParseError, json.JSONDecodeError):
            if not src["limit"]:
                raise


# ----------------------------------------------------------------------------- tokens

_ETH = "\u1200-\u135a\u1380-\u138f\u2d80-\u2ddf\uab01-\uab2e"
_LAT = "A-Za-z\u00c0-\u00d6\u00d8-\u00f6\u00f8-\u00ff"
_WORD = {
    "am": re.compile("[%s]+" % _ETH),
    "ti": re.compile("[%s]+" % _ETH),
    "om": re.compile("[%s]+(?:'[%s]+)*" % (_LAT, _LAT)),
    "en": re.compile("[%s]+(?:'[%s]+)*" % (_LAT, _LAT)),
}
_APOSTROPHES = str.maketrans({c: "'" for c in "\u2019\u02bc\u2018\u00b4`\u2032"})
# Abbreviations (ዓ.ም, ት/ቤት, e.g.), decimals, addresses: anything with a dot or slash inside is dropped whole.
_DOTTED = re.compile(r"(?<![^\s./])[^\s./]+[./](?=[^\s./])\S*")
_SENTENCE = re.compile("[.!?\u1362\u1367\u1368\u061f\n\r]+|\u1361\u1361|::")
_CLAUSE = re.compile("[,;:\u1363\u1364\u1365\u1366()\\[\\]{}<>\"\u201c\u201d\u00ab\u00bb\u2014\u2013|\u2026\u2022*=+]+")
_SPACE = re.compile("[\\s\u1360\u1361]+")
_STRIP = "-'_~^&%$#@\\/."
MAX_WORD_CHARS = 30


def segments(text, lang):
    """[(tokens, starts_sentence)]: runs of adjacent words. A rejected token (a number, mixed script) ends a run, so
    no word pair is made across it."""
    text = unicodedata.normalize("NFC", text)
    if lang in ("am", "ti"):
        text = re.sub("[\u135d-\u135f]", "", text)
    else:
        text = text.translate(_APOSTROPHES)
    text = _DOTTED.sub(" | ", text)
    word = _WORD[lang]
    out = []
    for sentence in _SENTENCE.split(text):
        first = True
        for clause in _CLAUSE.split(sentence):
            run = []
            for raw in _SPACE.split(clause):
                t = raw.strip(_STRIP)
                if not t:
                    continue
                if len(t) <= MAX_WORD_CHARS and word.fullmatch(t):
                    run.append(t)
                elif run:
                    out.append((run, first))
                    run, first = [], False
                else:
                    first = False
            if run:
                out.append((run, first))
                first = False
    return out


_FOREIGN = {
    # A document with many of another language's function words is in that language (or mixed): skip it.
    "am": (frozenset("እዩ ኢዩ ኣብ ናይ እቲ እታ ከም ድማ ኩሉ ኣሎ እዮም ኢዮም".split()), 0.02),
    "ti": (frozenset("ነው ናቸው ውስጥ እንደ ወደ ላይ ነበር ናት አይደለም".split()), 0.02),
    "om": (frozenset("the and that with for this are was you from have".split()), 0.03),
}


def foreign(lang, segs):
    if lang not in _FOREIGN:
        return False
    markers, limit = _FOREIGN[lang]
    n = hits = 0
    for run, _ in segs:
        for t in run:
            n += 1
            hits += (t.lower() if lang == "om" else t) in markers
    return n > 0 and hits / n > limit


# The names Tatoeba's example sentences use over and over would otherwise rank among the most frequent words.
_TATOEBA_NAMES = frozenset("tom mary sami ziri yanni layla rima fadil mennad skura".split())
# Thousands of near-identical one-line articles about French villages would make "commune" a common word.
_STUB = re.compile(r"\bis a commune\b")


def read_docs(lang, src, downloads):
    skip = _TATOEBA_NAMES if src["kind"] == "tatoeba" else frozenset()
    stubs = src["kind"] == "wiki" and lang == "en"
    for doc in documents(src, downloads):
        if stubs and _STUB.search(doc):
            continue
        segs = segments(doc, lang)
        if foreign(lang, segs):
            continue
        if skip:
            # A removed name also breaks the word pair.
            cut = []
            for run, first in segs:
                part = []
                for t in run:
                    if t.lower().removesuffix("'s") in skip:
                        if part:
                            cut.append((part, first))
                        part, first = [], False
                    else:
                        part.append(t)
                if part:
                    cut.append((part, first))
            segs = cut
        yield segs


# ----------------------------------------------------------------------------- counting

LATIN = ("en", "om")


class Counts:
    def __init__(self):
        self.count, self.docs = Counter(), Counter()
        self.cap, self.low = Counter(), Counter()  # mid-sentence capitalised / lower-case uses (Latin)
        self.total = 0


def count_words(lang, src, downloads):
    c = Counts()
    latin = lang in LATIN
    for segs in read_docs(lang, src, downloads):
        doc = Counter()
        for run, first in segs:
            for i, t in enumerate(run):
                if latin:
                    if t.isupper() and len(t) > 1:
                        key = t.lower()
                    else:
                        key = t.lower()
                        if not (first and i == 0):
                            (c.cap if t[0].isupper() else c.low)[key] += 1
                else:
                    key = t
                doc[key] += 1
        for k, n in doc.items():
            n = min(n, 10)  # one repetitive page must not promote a word
            c.count[k] += n
            c.docs[k] += 1
            c.total += n
    return c


def combine(parts):
    """parts: [(Counts, weight)] -> {key: weighted relative frequency}, raw counts, document counts."""
    rel, raw, docs, cap, low = {}, Counter(), Counter(), Counter(), Counter()
    total_weight = sum(w for c, w in parts if c.total)
    for c, w in parts:
        if not c.total:
            continue
        share = w / total_weight / c.total
        for k, n in c.count.items():
            rel[k] = rel.get(k, 0.0) + n * share
        raw.update(c.count)
        docs.update(c.docs)
        cap.update(c.cap)
        low.update(c.low)
    return rel, raw, docs, cap, low


def scaled(r):
    return max(1, round(r * SCALE))


# Homophone letter families (SD 7.2, core/src/ranker/fold.rs). Amharic writes one sound with several letters, so only
# the most frequent spelling of a word is kept (the keyboard matches the others to it). Tigrinya pronounces ሀ/ሐ and አ/ዐ
# differently, so only ሠ/ሰ and ፀ/ጸ are merged there.
_FAMILIES = {"am": [(0x1200, 0x1210, 0x1280), (0x1230, 0x1220), (0x12A0, 0x12D0), (0x1338, 0x1340)],
             "ti": [(0x1230, 0x1220), (0x1338, 0x1340)]}


def fold_table(lang):
    return {base + i: fam[0] + i for fam in _FAMILIES[lang] for base in fam[1:] for i in range(8)}


def read_tsv(path):
    for line in path.read_text("utf-8").splitlines():
        if line.strip() and not line.startswith("#"):
            yield line.split("\t")


def seed_words(lang):
    """[(word, hand-written frequency)]"""
    return [(r[0], int(r[1])) for r in read_tsv(SEED / "wordlists" / (lang + ".seed.tsv"))]


def rank_value(words, rank):
    values = sorted(words.values(), reverse=True)
    return values[min(rank, len(values) - 1)] if values else 1


# ----------------------------------------------------------------------------- Ethiopic and Oromo

# One-letter Ethiopic words that are real words; other single letters are list markers and abbreviation debris.
_SINGLE = {"am": {"ና", "ጋ", "ያ"}, "ti": set()}


def words_ethiopic(lang, parts):
    rel, raw, docs, _, _ = combine(parts)
    table = fold_table(lang)
    groups = {}
    for w in rel:
        groups.setdefault(w.translate(table), []).append(w)
    out, spelled = {}, {}
    cfg = SETTINGS[lang]
    for members in groups.values():
        best = max(members, key=lambda w: (rel[w], w))
        if len(best) == 1 and best not in _SINGLE[lang]:
            continue
        if sum(raw[w] for w in members) < cfg["min_count"] or sum(docs[w] for w in members) < cfg["min_docs"]:
            continue
        out[best] = scaled(sum(rel[w] for w in members))
        for w in members:
            spelled[w] = best
    return out, spelled


_ENGLISH_FUNCTION_WORDS = frozenset("the and for that with this are was you from have not be it on at by".split())


def words_oromo(parts, english):
    rel, raw, docs, cap, low = combine(parts)
    cfg = SETTINGS["om"]
    out, spelled = {}, {}
    for key, r in rel.items():
        if raw[key] < cfg["min_count"] or docs[key] < cfg["min_docs"]:
            continue
        if len(key) == 1:
            continue
        # English left over from web pages. It matters: a word in this list is never autocorrected while typing
        # English. Short words are kept ("of", "is", "in" are Afaan Oromoo words too).
        if (len(key) >= 4 and key in english and r < 50e-6) or key in _ENGLISH_FUNCTION_WORDS:
            continue
        word = key[0].upper() + key[1:] if cap[key] > 4 * low[key] else key
        out[word] = scaled(r)
        spelled[key] = word
    return out, spelled


# ----------------------------------------------------------------------------- English

_CONTRACTIONS_S = {"it's", "that's", "what's", "he's", "she's", "let's", "there's", "here's", "who's", "where's",
                   "how's"}
# Words SCOWL lacks that people here type: chat spellings and Ethiopian names and terms (hand-written).
_EN_EXTRA = ("lol omg btw idk brb thx pls plz gonna wanna gotta kinda sorta yeah yep nope hey haha ok okay selfie emoji "
             "app apps wifi online offline smartphone login signup username password "
             "Addis Ababa Abeba Ethiopia Ethiopian Ethiopians Eritrea Eritrean Asmara Amharic Tigrinya Oromo Oromia "
             "Afaan Oromoo Oromiffa Tigray Amhara Gondar Bahir Dar Mekelle Hawassa Adama Jimma Dire Dawa Harar Axum "
             "Lalibela Meskel Timket Enkutatash Irreecha Genna Fasika injera wat doro kitfo tibs shiro tej tella "
             "berbere teff birr habesha selam Zekey Telebirr "
             # everyday romanised words and places, so they are not "corrected" or swapped for look-alikes
             "betam konjo dehna eshi ishi ciao Bole Piassa Merkato Kazanchis Sheger Dessie Shashemene Nekemte "
             # common Ethiopian and Eritrean given names
             "Abebe Abel Almaz Amanuel Aster Bereket Berhane Betelhem Biniam Bontu Chaltu Dagmawi Dawit Ephrem "
             "Eyerusalem Eyob Fasil Feven Fitsum Gemechu Genet Getachew Girma Haile Hanna Henok Hirut Kalkidan "
             "Kebede Kidist Lelisa Lemlem Lidya Mahlet Mekdes Mekonnen Meron Mesfin Meseret Mihret Mulugeta "
             "Nahom Natnael Rahel Robel Samrawit Seble Selamawit Semhar Senait Tadesse Tesfaye Tewodros Tigist "
             "Tsega Tsehay Tsion Yared Yohannes Yonas Yordanos Zerihun").split()
# Kept as valid words (never "corrected" into something else) but never suggested ahead of others or predicted.
_EN_NO_PREDICT = frozenset("fuck fucks fucked fucking fucker fuckers motherfucker shit shits shitty bullshit cunt cunts "
                           "bitch bitches nigger niggers nigga niggas faggot faggots whore whores slut sluts porn "
                           "pussy cock cocks dick dicks asshole assholes".split())
_SCOWL_CATEGORIES = ("english-words", "american-words", "british-words", "british_z-words", "english-contractions",
                     "english-upper", "american-upper", "british-upper", "english-proper-names",
                     "american-proper-names", "british-proper-names")


def scowl_levels(path):
    """{word: smallest SCOWL size level that has it}; the archive is read in memory, nothing is extracted."""
    levels = {}
    with tarfile.open(path, "r:gz") as tar:
        for m in tar:
            name = m.name.split("/")
            if not m.isfile() or len(name) < 2 or name[-2] != "final":
                continue
            category, _, level = name[-1].rpartition(".")
            if category not in _SCOWL_CATEGORIES or not level.isdigit() or int(level) > 70:
                continue
            if "proper-names" in category and int(level) > 50:
                continue
            for w in tar.extractfile(m).read().decode("latin-1").split():
                if _WORD["en"].fullmatch(w) and len(w) <= MAX_WORD_CHARS:
                    levels[w] = min(levels.get(w, 99), int(level))
    return levels


def words_english(parts, levels):
    rel, raw, docs, cap, low = combine(parts)
    lower_forms = {w for w in levels if w == w.lower()}
    out, spelled, level_of = {}, {}, {}
    capitalised = {w.lower() for w in levels if w != w.lower() and w[1:] == w[1:].lower()}
    for w, level in levels.items():
        key = w.lower()
        # A word SCOWL has both ways ("may" / "May", "french" / "French") is listed once, as the text mostly writes it.
        proper = key in capitalised and cap[key] > 4 * low[key]
        if (w != key and key in lower_forms and not proper) or (w == key and proper):
            continue
        if key.endswith("'s") and key not in _CONTRACTIONS_S:
            continue  # possessives would only crowd the strip
        if len(w) == 1 and w not in ("a", "I"):
            continue
        if level > 60 and raw[key] < 5:
            continue
        if key in spelled and level_of[key] <= level:
            continue
        if key in spelled:
            del out[spelled[key]]
        floor = 200 if level <= 35 else 60 if level <= 50 else 20
        out[w] = max(floor, scaled(rel.get(key, 0.0)))
        spelled[key], level_of[key] = w, level
    for key, n in cap.items():  # proper names the corpus is sure of
        if (key not in spelled and len(key) >= 3 and docs[key] >= 30 and n > 9 * low[key]
                and not key.endswith("'s")):
            w = key[0].upper() + key[1:]
            out[w] = scaled(rel[key])
            spelled[key] = w
    extra = rank_value(out, 8000)
    for w in _EN_EXTRA:
        key = w.lower()
        word = spelled.get(key, w)
        out[word] = max(out.get(word, 0), extra)
        spelled[key] = word
    for w in _EN_NO_PREDICT:
        if w in spelled:
            out[spelled[w]] = 1
    return out, spelled


# ----------------------------------------------------------------------------- pairs


def count_pairs(lang, src, downloads, ids):
    """Counter of (previous id << 20 | next id) and of previous ids, for one source."""
    pairs, prevs = Counter(), Counter()
    latin = lang in LATIN
    total = 0
    for segs in read_docs(lang, src, downloads):
        doc = Counter()
        for run, _ in segs:
            seq = [ids.get(t.lower() if latin else t) for t in run]
            total += len(seq)
            for a, b in zip(seq, seq[1:]):
                if a is not None and b is not None and a < PREV_WORDS and b < NEXT_WORDS:
                    doc[a << 20 | b] += 1
        for k, n in doc.items():
            n = min(n, 3)
            pairs[k] += n
            prevs[k >> 20] += n
    return pairs, prevs, total


def build_pairs(lang, downloads, words, spelled, extra_skip=frozenset()):
    """[(previous, next, score)] with score = 1000 x P(next | previous)."""
    cfg = SETTINGS[lang]
    order = sorted(words, key=lambda w: (-words[w], w))
    index = {w: i for i, w in enumerate(order)}
    ids = {key: index[w] for key, w in spelled.items() if w in index and w.lower() not in extra_skip}
    weighted, weighted_prev, raw = {}, {}, Counter()
    parts = [(count_pairs(lang, src, downloads, ids), w) for src, w in CORPORA[lang]]
    total_weight = sum(w for (_, _, total), w in parts if total)
    for (pairs, prevs, total), w in parts:
        if not total:
            continue
        share = w / total_weight / total
        for k, n in pairs.items():
            weighted[k] = weighted.get(k, 0.0) + n * share
        for k, n in prevs.items():
            weighted_prev[k] = weighted_prev.get(k, 0.0) + n * share
        raw.update(pairs)
    by_prev = {}
    for k, v in weighted.items():
        if raw[k] >= cfg["min_pair"] and (k >> 20) != (k & 0xFFFFF):
            by_prev.setdefault(k >> 20, []).append((v, k & 0xFFFFF))
    chosen = []
    for a, nexts in by_prev.items():
        nexts.sort(key=lambda x: (-x[0], x[1]))
        for v, b in nexts[:NEXT_PER_WORD]:
            score = round(1000 * v / weighted_prev[a])
            if score >= 2:
                chosen.append((v, order[a], order[b], min(score, 1000)))
    chosen.sort(key=lambda x: (-x[0], x[1], x[2]))
    out = {(p, n): s for _, p, n, s in chosen[:cfg["max_pairs"]]}
    for row in read_tsv(SEED / "bigrams" / (lang + ".seed.tsv")):
        p, n = spelled.get(row[0].lower(), row[0]), spelled.get(row[1].lower(), row[1])
        out[(p, n)] = max(out.get((p, n), 0), SEED_PAIR_SCORE, int(row[2]))
    return out


# ----------------------------------------------------------------------------- output

NAMES = {"en": "English", "am": "Amharic", "ti": "Tigrinya", "om": "Afaan Oromoo"}


def licence_line(lang):
    codes = sorted({s["licenseCode"] for s, _ in CORPORA[lang]} | ({"LicenseRef-SCOWL"} if lang == "en" else set()))
    return "Derived from openly licensed text (%s); attribution: seed/sources.json and THIRD_PARTY_NOTICES.md." % (
        ", ".join(codes))


def write_text(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, "utf-8", newline="\n")


def write_lang(lang, words, pairs):
    order = sorted(words, key=lambda w: (-words[w], w))
    head = "# %s word list, generated by scripts/build_wordlists.py. Not yet checked by a native speaker.\n# %s\n" % (
        NAMES[lang], licence_line(lang))
    write_text(SEED / "wordlists" / (lang + ".words.tsv"), head + "".join("%s\t%d\n" % (w, words[w]) for w in order))
    rows = sorted(pairs.items(), key=lambda kv: (kv[0][0], -kv[1], kv[0][1]))
    write_text(SEED / "bigrams" / (lang + ".pairs.tsv"),
               head.replace("word list", "next-word pairs") + "".join("%s\t%s\t%d\n" % (p, n, s) for (p, n), s in rows))
    after = {}
    for (p, n), s in rows:
        after.setdefault(p, []).append(n)
    lines = ["# %s: top 300 words, for a native speaker to look over" % NAMES[lang], "",
             "Generated by `scripts/build_wordlists.py` from the sources in `seed/sources.json`; no native speaker has",
             "checked them yet. Please mark words that are misspelt, belong to another language, or should not be",
             "suggested. %s words and %s next-word pairs in total." % (format(len(words), ","), format(len(pairs), ",")),
             "", "## Words, most frequent first", ""]
    for i in range(0, min(300, len(order)), 10):
        lines.append("%d-%d: %s  " % (i + 1, i + 10, " · ".join(order[i:i + 10])))
    lines += ["", "## Next-word suggestions after the 60 most frequent words", ""]
    lines += ["- %s → %s" % (w, ", ".join(after[w][:3])) for w in order[:60] if w in after]
    write_text(REVIEW / (lang + "-top300.md"), "\n".join(lines) + "\n")
    print("%s: %d words, %d pairs" % (lang, len(words), len(pairs)), flush=True)


def build_language(lang, downloads, levels):
    print("%s: counting words" % lang, flush=True)
    parts = [(count_words(lang, src, downloads), w) for src, w in CORPORA[lang]]
    cfg = SETTINGS[lang]
    if lang == "en":
        words, spelled = words_english(parts, levels)
    elif lang == "om":
        words, spelled = words_oromo(parts, {w for w in levels if w == w.lower() and levels[w] <= 50})
    else:
        words, spelled = words_ethiopic(lang, parts)
    # The everyday words of the hand-written seed are always present, reasonably high, and never ranked below their
    # hand-written frequency (greetings such as "akkam" are far more common in chat than in web text).
    floor = rank_value(words, 3000)
    for w, hand in seed_words(lang):
        key = w.lower() if lang in LATIN else w
        if lang in _SINGLE and len(w) == 1 and w not in _SINGLE[lang]:
            continue  # prefixes (በ, ከ, ለ, የ) are not words on their own
        word = spelled.get(key, w)
        words[word] = max(words.get(word, 0), floor, hand)
        spelled[key] = word
    keep = set(sorted(words, key=lambda w: (-words[w], w))[:cfg["max_words"]])
    words = {w: f for w, f in words.items() if w in keep}
    spelled = {k: w for k, w in spelled.items() if w in keep}
    print("%s: counting pairs" % lang, flush=True)
    pairs = build_pairs(lang, downloads, words, spelled, _EN_NO_PREDICT if lang == "en" else frozenset())
    pairs = {(p, n): s for (p, n), s in pairs.items() if p in words and n in words}
    write_lang(lang, words, pairs)


def write_sources(downloads):
    """seed/sources.json: what was read, so the packs' dataset records name the real inputs."""
    path = SEED / "sources.json"
    old = json.loads(path.read_text("utf-8"))["sources"] if path.is_file() else []
    records = {r["file"]: r for r in old}
    used = [("en", SCOWL)] + [(lang, s) for lang, rows in CORPORA.items() for s, _ in rows]
    for lang, src in used:
        f = downloads / src["file"]
        if not f.is_file():
            continue
        h, size = hashlib.sha256(), 0
        with open(f, "rb") as raw:
            r = io.BufferedReader(_Limited(raw, src["limit"])) if src["limit"] else raw
            for chunk in iter(lambda: r.read(MB), b""):
                h.update(chunk)
                size += len(chunk)
        previous = records.get(src["file"], {})
        digest = h.hexdigest()
        retrieved = previous.get("retrieved") if previous.get("sha256") == digest else datetime.date.today().isoformat()
        records[src["file"]] = {
            "file": src["file"], "languageCode": lang, "url": src["url"], "licenseCode": src["licenseCode"],
            "attribution": src["attribution"], "bytes": size, "sha256": digest, "retrieved": retrieved,
        }
    doc = {"format": "qal-wordlist-sources", "formatVersion": 1,
           "sources": [records[s["file"]] for _, s in used if s["file"] in records]}
    write_text(path, json.dumps(doc, indent=1, ensure_ascii=False) + "\n")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--downloads", required=True, help="directory for the raw sources (outside the repository)")
    ap.add_argument("--fetch", action="store_true", help="download missing sources")
    ap.add_argument("--lang", action="append", choices=sorted(CORPORA), help="build only these (default: all)")
    a = ap.parse_args(argv)
    downloads = Path(a.downloads).resolve()
    if ROOT == downloads or ROOT in downloads.parents:
        print("error: --downloads must be outside the repository", file=sys.stderr)
        return 1
    downloads.mkdir(parents=True, exist_ok=True)
    langs = a.lang or ["en", "am", "ti", "om"]
    needed = [s for lang in langs for s, _ in CORPORA[lang]] + ([SCOWL] if {"en", "om"} & set(langs) else [])
    if a.fetch:
        for src in needed:
            fetch(src, downloads)
    missing = [s["file"] for s in needed if not (downloads / s["file"]).is_file()]
    if missing:
        print("error: missing %s (run with --fetch)" % ", ".join(missing), file=sys.stderr)
        return 1
    levels = scowl_levels(downloads / SCOWL["file"]) if {"en", "om"} & set(langs) else {}
    for lang in langs:
        build_language(lang, downloads, levels)
    write_sources(downloads)
    return 0


if __name__ == "__main__":
    sys.exit(main())
