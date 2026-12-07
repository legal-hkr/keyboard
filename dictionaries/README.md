# Dictionaries

The keyboard's bundled dictionaries (`app/src/main/assets/dictionaries`) are built from the word lists in `sources/` by `build.py`, into AOSP's binary dictionary format, version 2 (202): the format the keyboard reads, and the one dictionaries added from files come in.

```
python3 dictionaries/build.py
```

## Sources

| Dictionary | Source | Words | Pairs | License |
|---|---|---|---|---|
| `main_pl.dict` (Polski) | `sources/pl_wordlist.combined.gz`, AOSP LatinIME (`packages/inputmethods/LatinIME/dictionaries`), version 54 of 31 Oct 2014 | 195,099 | none | Apache License 2.0, © The Android Open Source Project |
| `main_en_US.dict` (English (US)) | `sources/en_US_wordlist.combined.gz`, same | 160,715 (and 99 shortcuts) | none | Apache License 2.0, © The Android Open Source Project |

The lists are as AOSP ships them: words with their frequencies (0 to 255) and flags (possibly offensive, not a word), and the English list's 99 shortcuts, its autocorrect whitelist ("ill" to "I'll", "lets" to "let's"). Neither has pairs (the words likely to follow a word): next-word prediction waits for a source under a license the project can take.

## Format

`build.py` writes LatinIME's static format as its `FormatSpec` describes it (Apache License 2.0): a header of attributes (the list's own: `dictionary`, `locale`, `description`, `date`, `version`), then the words as a Patricia trie of PtNode arrays, each array before all of its descendants. Characters from U+0020 to U+00FF take one byte, the rest three; no code point table. Pairs ("bigram=" lines under a word) are written when a list has them, and shortcuts ("shortcut=" lines, `f=whitelist` as LatinIME's 15) too, which LatinIME's reader of version 2 still reads. The reader is `app/src/main/java/sh/hnet/keyboard/dictionary/BinaryDictionary.kt`; its tests check every word of both lists.

## Word pairs

The pairs (bigrams) give next-word predictions from the first day, rank suggestions and corrections by the word before, and decide confusion sets such as "lets" / "let's" (owner, 7 Dec 2026: data under CC BY 4.0 accepted with attribution, Google Books Ngram's CC BY 3.0 too). `pairs.py` counts them from open corpora, keeps the pairs whose two words are both in the dictionary, and writes them as `bigram=` lines; `build.py` adds them when it builds (`sources/<language>_pairs.tsv.gz`: first word, second word, count). A pair's `f` is the second word's own frequency raised by how much likelier it is after the first than in general; a word's pairs are written the most frequent first, so a dictionary's first pairs are its likeliest next words.

| Pairs | Source | Pairs kept | License and attribution |
|---|---|---|---|
| `pl_pairs.tsv.gz` (Polski) | KWJP100 n-gram lists (Korpus Współczesnego Języka Polskiego 2011–2020, about 100 million words of press, fiction and non-fiction), `kwjp100-{2,3,4}grams-orth-all`, https://github.com/ipipan/kwjp100-varia | 1,416,291 | CC BY 4.0, © Instytut Podstaw Informatyki PAN; changed: forms the tokenizer splits ("był" + "em", "zrobił" + "by" + "m") joined where the corpus has them in sequence (its 3- and 4-grams) and the dictionary has the joined word, the counts moved accordingly; kept where both words are the dictionary's; converted to the frequency scale |
| `en_US_pairs.tsv.gz` (English (US)) | Google Books Ngram Viewer Exports, version 3 (20200217): `eng-us` and `eng-fiction` 2-grams, `eng-fiction` 3-grams for contractions, https://storage.googleapis.com/books/ngrams/books/datasetsv3.html | 1,905,102 (seen 10,000 times or more) | CC BY 3.0, Google; changed: the counts from 1990 on summed (fiction counted twice, for its dialogue), part-of-speech entries left out; contractions the data splits ("let" + "'s", "I" + "'m") joined from the fiction 3-grams where the dictionary has the word, their counts scaled by 4.2 (fiction is 23.8% of the 2-grams' pairs); kept where both words are the dictionary's and seen 10,000 times (the format's 3-byte addresses keep a dictionary under 16 MB: all 104 million pairs would not fit; owner: about the Polish scale); converted to the frequency scale |

Rebuilding the pairs:

```
python3 dictionaries/pairs.py kwjp 2grams.csv.gz 3grams.csv.gz 4grams.csv.gz dictionaries/sources/pl_wordlist.combined.gz dictionaries/sources/pl_pairs.tsv.gz
# English: each of the 412 shards (365 eng-us, 47 eng-fiction, about 210 GB), then merged
python3 dictionaries/pairs.py gbooks-shard 2-00000-of-00365.gz dictionaries/sources/en_US_wordlist.combined.gz part-00000.tsv
python3 dictionaries/pairs.py merge pairs-2grams.tsv.gz part-*.tsv
# Contractions: each of the 549 eng-fiction 3-gram shards (about 275 GB), merged, scaled by 4.2, added, then the pairs seen 10,000 times or more
python3 dictionaries/pairs.py gbooks-contractions 3-00000-of-00549.gz dictionaries/sources/en_US_wordlist.combined.gz contractions-00000.tsv
python3 dictionaries/build.py
```

`combine` marks the word list's header `pairs_sorted=1`: each word's pairs are the most frequent first, and the keyboard reads only the first ones (a `.dict` without it, added from a file, is read whole and sorted).

Google Books Ngram v3 writes "n't" as "not" ("I don't" is "I do not"), so "don't", "can't" and the like have only the few pairs the data left as they were; "'s", "'m", "'ll", "'re", "'ve" and "'d" come through the 3-grams.

The app's About › Licenses lists both with their notices and the licenses' text (`res/raw/attribution_*.txt`).

