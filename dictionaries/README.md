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
