# language-data

Source rules, licensed wordlists, eval sets and build scripts that produce signed packs. Every source needs a commercial-use licence entry. Plan steps L1.x, F0.6.

See docs/Ethiopian_AI_Keyboard_Implementation_Plan_v2_0.md for the steps that populate this folder.

## Fidel (Ethiopic) data (C1.3)
- `scripts/gen_fidel_table.py` generates `generated/fidel-table-v1.json` and
  `core/src/composer/fidel_table.rs` from Unicode character names (`unicodedata.name()`), never from
  code point arithmetic. `--check` exits 1 when a file is stale; `scripts/test_gen_fidel_table.py`
  runs that check. Needs Python with Unicode 14+ data (3.11 has it).
- `layouts/am-fidel-draft.json`, `layouts/ti-fidel-draft.json`: source `KEYBOARD_LAYOUT` artifacts
  (format: `docs/specs/keyboard-layout-v1.md`), status DRAFT pending native-speaker review (G0).
  The L1.1 pack build tool wraps them into signed packs.

## Pack build (L1.1)
- `scripts/build_packs.py`: `sources/*.source.json` -> signed `.pack` + `.manifest.json` (the exact
  signed manifest bytes) in `build/packs/` (gitignored). Stdlib only. Container format:
  `docs/specs/pack-format-v1.md`. Reproducible: same sources + same key give byte-identical packs
  (`--check-reproducible`). `scripts/ed25519_ref.py` is a pure-Python RFC 8032 signer, independent
  of the Rust one; `scripts/test_build_packs.py` checks it against RFC 8032 and the core's test
  vector byte for byte.
- Verify in core: `cd core && cargo run --bin qal-pack-verify -- <key_id> <public_key_hex> <packs>`
  loads each pack into a fresh engine (signature, manifest, SHA-256, layout validation).
- **Keys are dev only.** `build_packs.py --init-dev-key` creates a random Ed25519 key in
  `keys/dev/` (gitignored, never committed; there is deliberately no committed key, ADR 0002 only
  allows fixed public seeds in core tests). Key ids are `qal-dev-<8 hex>`; the script refuses a key
  not marked `devOnly`, and refuses to sign `STABLE` packs. Production keys live in KMS/HSM and are
  used only by the backend publisher (B3.2). Pin the dev public key in a debug build only.
  Reproducibility is per key: a fresh checkout has a different dev key, hence different bytes.
- Source manifest: see the docstring of `build_packs.py`. Each source lists `inputs[]` with a
  `licenseCode` per raw input.
- **Licence gate (L1.2, N10):** the pack and every input licence must be listed with
  `commercialUse: true` in `licenses.json` (the allow-list; unknown codes fail closed, `-NC` codes
  and missing fields fail, `inputs[]` is mandatory); the build aborts before writing anything.
  Each build also emits `<out>/datasets.manifest.json` (sorted, no timestamps, deterministic), one
  record per input shaped to `language_datasets` (`datasetCode`, `licenseCode`, `permittedUses`,
  `consentBasis`, `reviewStatus: PENDING_REVIEW`, ...) plus `sha256`, `path`, `attribution`, `packs`.
  Adding a licence to the allow-list needs legal review (OI-R7). Only `artifact.kind: "file"`
  exists; wordlist -> lexicon artifacts arrive with C1.6, rule artifacts with C1.4.

## Word lists: what the keyboard suggests and corrects from
The keyboard's suggestions, next-word predictions and English autocorrection come from word lists counted from openly
licensed text. They ship inside the app and are **in use**. **No native speaker has checked the Amharic, Tigrinya or
Afaan Oromoo lists yet**, and nobody has reviewed the next-word pairs.

| Language | Words | Next-word pairs | Counted from |
|---|---|---|---|
| English | 92,343 | 85,375 | SCOWL, Simple English Wikipedia, Tatoeba |
| Amharic | 100,000 | 82,369 | MADLAD-400, Amharic Wikipedia |
| Tigrinya | 70,000 | 40,005 | MADLAD-400, Tigrinya Wikipedia, Tatoeba |
| Afaan Oromoo | 60,000 | 50,004 | MADLAD-400, Afaan Oromoo Wikipedia |

| Source | Licence | Used for |
|---|---|---|
| [SCOWL](http://wordlist.aspell.net/) 2020.12.07 (Kevin Atkinson), sizes up to 60/70 | `LicenseRef-SCOWL` (permissive; notice in `SCOWL-COPYRIGHT.txt`) | which English words are valid |
| [Simple English Wikipedia](https://simple.wikipedia.org/) dump of 2026-12-01 (first 60 MB) | CC BY-SA 4.0 | English frequencies and pairs |
| [Tatoeba](https://tatoeba.org/) English and Tigrinya sentences | CC BY 2.0 FR | everyday phrases |
| [MADLAD-400](https://huggingface.co/datasets/allenai/MADLAD-400) `clean` am (first 70 MB), ti, om (pinned revision) | CC BY 4.0 (web text from Common Crawl) | am, ti, om words and pairs |
| Amharic, Tigrinya and Oromo Wikipedia dumps of 2026-12-01 | CC BY-SA 4.0 | am, ti, om words and pairs |
| `seed/wordlists/*.seed.tsv`, `seed/bigrams/*.seed.tsv` | `LicenseRef-Qal-Original` | greetings and everyday words the web under-represents |

Because part of the text is CC BY-SA 4.0, the word lists, pair lists and the dictionary and bigram packs are shared
under **CC BY-SA 4.0** too. Attribution for every source is in `THIRD_PARTY_NOTICES.md` and `seed/sources.json` (exact
URL, bytes read, SHA-256, date). No non-commercial or unclear-licence source is used.

### What a native speaker should look at
`review/am-top300.md`, `review/ti-top300.md`, `review/om-top300.md` (and `en-top300.md`): the 300 most frequent words
and the suggestions after the 60 most frequent ones. Look for misspellings, words of another language, web-page
leftovers (menu text, dictionary-site phrases) and anything that should not be suggested. The lists also contain rare
forms further down; offensive words have only been held back for English.

### How the lists are made
`scripts/build_wordlists.py` (stdlib only):
- Unicode NFC; Ethiopic words only for am / ti, Latin only for om / en. Numbers, addresses, abbreviations with dots or
  slashes and wiki markup are dropped. Oromo's apostrophe (hudhaa) stays inside words.
- A word of am / ti / om is kept only if it appears often enough, in enough separate documents (`SETTINGS`), so that
  typos fall out. Documents mostly in another language are skipped. For English, SCOWL decides which words are valid.
- Amharic spells one sound with several letters (ሀ/ሐ/ኀ, ሰ/ሠ, አ/ዐ, ጸ/ፀ): only the most common spelling of each word is
  kept; the keyboard already matches the others to it. Tigrinya merges only ሰ/ሠ and ጸ/ፀ.
- Words and pairs in the hand-written `*.seed.tsv` files are always included and never ranked below the value written
  there, so greetings such as "akkam" or "good morning" stay on top even though web text under-counts them.
- Frequencies are occurrences per 500 million words. A pair's score is 1000 x how often the second word follows the
  first.

Rebuild (about 30-60 minutes, about 350 MB of downloads into a directory outside the repository; raw dumps are never
committed):

```
python -I language-data/scripts/build_wordlists.py --downloads <dir> --fetch
python language-data/scripts/build_packs.py --init-dev-key      # first time only
python language-data/scripts/build_seed_packs.py
python language-data/scripts/build_seed_packs.py --check
python language-data/scripts/test_seed_packs.py
cd core && cargo test --test seed_packs                          # quality checks on the built lists
```
Wikimedia removes old dumps after some months: move the dates in `CORPORA` forward when a URL disappears. English chat words and
common Ethiopian names and places (so they are not swapped for look-alikes) are the `_EN_EXTRA` list in the script. To add or
remove single words by hand, edit the `*.seed.tsv` files and rebuild, and raise `DATA_VERSION` in
`scripts/build_seed_packs.py` whenever pack contents change.

### Autocorrection
English autocorrects by default (the dictionary is now large enough; the core never auto-corrects from fewer than
20,000 words). Afaan Oromoo autocorrection is **off** by default until its list is reviewed; the user can switch it on.
Amharic and Tigrinya are never auto-corrected, only suggested.

## Seed packs (L1.3)
- `scripts/build_seed_packs.py` builds the AM/TI/OM/EN baseline packs (DICTIONARY "QLX1", FREQUENCY_LIST
  "QBG1" bigrams, one shared LANGUAGE_ID_MODEL "QLID" v1, plus the existing AM/TI layouts and phonetic
  profiles) from `seed/` using the core's own builders (`cargo run --bin qal-artifact-build`), signs them
  with the dev key and copies them with an index (`seed-packs.json`) to `android/ime/src/main/assets/packs/`
  and `ios/KeyboardExtension/Resources/packs/`. `--check` needs no key (payloads fresh, shipped files match
  the index, budgets met). Budgets: `seed/budgets.json` (SD 17.1: 15 MB Ethiopic, 25 MB English per language).
- **Status (N9):** the packs are used by the keyboard, marked `NOT_NATIVE_REVIEWED` in the index, `releaseChannel`
  INTERNAL (a dev key may not sign STABLE packs). The layouts, phonetic profiles and language-ID seeds are still
  hand-written drafts (`LicenseRef-Qal-Original`).
- Layouts and phonetic profiles are packed as their JSON text with LF line ends, whatever the checkout uses
  (a Windows checkout with `core.autocrlf` has CRLF files), and `--check` fails when a shipped layout or profile
  pack differs from its current source (a rule change without a pack rebuild).
- The shipped packs are signed with a dev key (public key recorded in the index); a fresh checkout has a
  different dev key, so rebuilding changes the pack bytes. Release packs are signed by the backend (B3.2).
- OM and EN have no layout pack yet: only `am`/`ti` KEYBOARD_LAYOUT artifacts exist (the `orthography/`
  files describe Latin letter sets, not layouts).
