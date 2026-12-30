# Third-party notices

This file records the licences of third-party material that ships inside the Zekey apps. Add an entry here before
shipping anything new (plan rule N10). Licences of data and language packs are tracked separately in
`language-data/licenses.json`.

## Lucide icons (ISC)

The `zk_ic_*` vector drawables in `android/ime/src/main/res/drawable/` (the keyboard's tool, bar and panel icons, and the
companion app's icons) use paths from [Lucide](https://lucide.dev), via the approved Figma icon set (ADR 0053, step U0.5).
The drawables are tinted at runtime and carry the header comment "Paths from Lucide (ISC licence)".

Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part of Feather (MIT). All other copyright (c)
for Lucide are held by Lucide Contributors 2022.

ISC License

Permission to use, copy, modify, and/or distribute this software for any purpose with or without fee is hereby granted,
provided that the above copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES WITH REGARD TO THIS SOFTWARE INCLUDING ALL
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY SPECIAL, DIRECT,
INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF
THIS SOFTWARE.

The Lucide MIT-licensed portions (from Feather) carry this notice:

MIT License

Copyright (c) 2013-2022 Cole Bemis

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation
files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy,
modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the
Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE,
ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## Word lists and next-word pairs (dictionary and bigram packs)

The packs `*-dictionary.pack` and `*-bigrams.pack` (and the lists in `language-data/seed/`) are counted from the
sources below. Only words, pairs of words and counts are kept, not the texts. The lists were changed from the sources:
tokenised, counted, filtered and merged by `language-data/scripts/build_wordlists.py`. Because some sources are
ShareAlike, **the lists and these packs are offered under
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)**. Exact files, hashes and dates:
`language-data/seed/sources.json`. No source's authors endorse Zekey.

- **Wikipedia** (Simple English, Amharic, Tigrinya, Afaan Oromoo), by the Wikipedia contributors,
  [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), https://dumps.wikimedia.org/
- **MADLAD-400** (Amharic, Tigrinya, Afaan Oromoo), Kudugunta, Caswell, Zhang, Garcia, Choquette-Choo, Lee, Xin,
  Kusupati, Stella, Bapna and Firat (2023), Google Research and Ai2,
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), https://huggingface.co/datasets/allenai/MADLAD-400.
  It was built from Common Crawl web text.
- **Tatoeba** sentences (English, Tigrinya), by the Tatoeba contributors,
  [CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/), https://tatoeba.org/
- **SCOWL** (Spell Checker Oriented Word Lists) 2020.12.07, http://wordlist.aspell.net/ (English words). Copyright
  2000-2018 by Kevin Atkinson, with the further notices its parts require, reproduced in full in
  `language-data/SCOWL-COPYRIGHT.txt`:

  > Permission to use, copy, modify, distribute and sell these word lists, the associated scripts, the output created
  > from the scripts, and its documentation for any purpose is hereby granted without fee, provided that the above
  > copyright notice appears in all copies and that both that copyright notice and this permission notice appear in
  > supporting documentation. Kevin Atkinson makes no representations about the suitability of this array for any
  > purpose. It is provided "as is" without express or implied warranty.

