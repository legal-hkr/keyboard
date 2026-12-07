#!/usr/bin/env python3
"""
Word pairs (bigrams) for the bundled dictionaries: counted from open corpora, kept only where both words are
the dictionary's, then written as `bigram=` lines into a copy of the dictionary's word list for build.py.

    dictionaries/pairs.py kwjp 2G 3G 4G WORDLIST OUT.tsv.gz       # Polish: KWJP100 n-gram lists (CC BY 4.0)
    dictionaries/pairs.py gbooks-shard SHARD WORDLIST OUT.tsv      # English: one Google Books Ngram v3 2-gram shard (CC BY 3.0)
    dictionaries/pairs.py gbooks-contractions SHARD WORDLIST OUT.tsv   # English: contractions from a 3-gram shard (eng-fiction)
    dictionaries/pairs.py merge OUT.tsv.gz PART.tsv...             # sums pair counts of several parts
    dictionaries/pairs.py combine WORDLIST PAIRS.tsv.gz OUT.combined.gz

A pair's `f` is on the dictionary's frequency scale (0 to 255, about 20 steps a doubling): the second word's own
frequency raised by how much likelier it is after the first than in general (its pointwise mutual information),
never below its own (LatinIME stores a pair as steps above the second word's frequency).
"""
import collections
import csv
import gzip
import io
import math
import sys

# Morfeusz (the KWJP tokenizer) splits agglutinated forms: "byłem" is "był" + "em", "zrobiłbym" "zrobił" + "by" + "m"
CLITICS = {"m", "ś", "śmy", "ście", "em", "eś", "eśmy", "eście", "by"}
STEPS_PER_DOUBLING = 20


def read_wordlist(path):
    """The word list's words with their frequencies, and a map from lower case to its spellings."""
    words = {}
    with gzip.open(path, "rt", encoding="utf-8") as lines:
        for line in lines:
            if not line.startswith(" word="):
                continue
            fields = dict(part.split("=", 1) for part in line.strip().split(",") if "=" in part)
            if fields.get("not_a_word") == "true":
                continue
            words[fields["word"]] = int(fields.get("f", 0))
    lower = collections.defaultdict(list)
    for word in words:
        lower[word.lower()].append(word)
    return words, lower


def spelled(token, words, lower):
    """The dictionary's spelling of [token]: as written, else its lower case form, else its only spelling in any case; None where the dictionary hasn't it."""
    if token in words:
        return token
    if token.lower() in words:
        return token.lower()
    forms = lower.get(token.lower())
    return forms[0] if forms and len(forms) == 1 else None


def ngrams(path, n):
    """[path]'s n-grams (KWJP's CSV: n tokens, then freq) with their counts."""
    with gzip.open(path, "rt", encoding="utf-8", newline="") as lines:
        reader = csv.reader(lines)
        next(reader)
        for row in reader:
            try:
                yield tuple(row[:n]), int(float(row[n]))
            except (ValueError, IndexError):
                continue


def kwjp(two, three, four, wordlist, out):
    """
    KWJP100's pairs with Morfeusz's split forms recognized, not glued blindly: a clitic is attached to the word before it only where the corpus has them in sequence (its 3- and 4-grams) and the joined form is a word of the dictionary ("był" + "em" is "byłem"; "chcę" + "by" stays two words). The counts move from the split pairs to the joined ones:
    - (a, s, c), s + c a word: (a, s) less, (a, s + c) more;
    - (s, c, b), b no clitic: (s + c, b) more, and (c, b) less where the clitic is a word itself ("by");
    - (a, s, by, m), s + by + m a word: (a, s + by) less, (a, s + by + m) more; (s, by, m, b): (s + by + m, b) more, (by, b) was never counted for it;
    - the 2-grams (s, c) whose join is a word: not a pair of two words.
    """
    words, lower = read_wordlist(wordlist)
    counts = collections.Counter()

    def word(text):
        return spelled(text, words, lower)

    for (a, b), count in ngrams(two, 2):
        if b in CLITICS and word(a + b):
            continue
        counts[(a, b)] += count
    for (a, b, c), count in ngrams(three, 3):
        if c in CLITICS and b not in CLITICS and word(b + c):
            counts[(a, b)] -= count
            counts[(a, b + c)] += count
        if b in CLITICS and c not in CLITICS and word(a + b):
            counts[(a + b, c)] += count
            if word(b):
                counts[(b, c)] -= count
    for (a, b, c, d), count in ngrams(four, 4):
        if c in CLITICS and d in CLITICS and b not in CLITICS and word(b + c + d):
            if word(b + c):
                counts[(a, b + c)] -= count
            else:
                counts[(a, b)] -= count
            counts[(a, b + c + d)] += count
        if b in CLITICS and c in CLITICS and d not in CLITICS and word(a + b + c):
            counts[(a + b + c, d)] += count
    write_pairs(counts, words, lower, out)


def gbooks_shard(shard, wordlist, out):
    """One Google Books Ngram v3 2-gram shard: counts from 1990 on, words without part-of-speech tags, both the dictionary's."""
    words, lower = read_wordlist(wordlist)
    counts = collections.Counter()
    with gzip.open(shard, "rt", encoding="utf-8", errors="replace") as lines:
        for line in lines:
            ngram, _, years = line.rstrip("\n").partition("\t")
            parts = ngram.split(" ")
            if len(parts) != 2 or "_" in ngram:
                continue
            a = spelled(parts[0], words, lower)
            b = spelled(parts[1], words, lower)
            if a is None or b is None:
                continue
            total = 0
            for entry in years.split("\t"):
                year, count, _ = entry.split(",")
                if int(year) >= 1990:
                    total += int(count)
            if total:
                counts[(a, b)] += total
    with open(out, "w", encoding="utf-8") as tsv:
        for (a, b), count in counts.items():
            tsv.write(f"{a}\t{b}\t{count}\n")


# Google Books v3 splits contractions: "let's" is "let" + "'s", "don't" "do" + "n't", "can't" "ca" + "n't"
CONTRACTIONS = {"'s", "n't", "'m", "'re", "'ll", "'ve", "'d"}


def gbooks_contractions(shard, wordlist, out):
    """
    One Google Books Ngram v3 3-gram shard (eng-fiction: dialogue): the pairs with a contraction the 2-grams can't hold, its parts joined where the dictionary has the word ("do" + "n't" is "don't"): (a, host, clitic) gives (a, host + clitic), (host, clitic, b) gives (host + clitic, b). Counts from 1990 on.
    """
    words, lower = read_wordlist(wordlist)
    counts = collections.Counter()
    with gzip.open(shard, "rt", encoding="utf-8", errors="replace") as lines:
        for line in lines:
            ngram, _, years = line.rstrip("\n").partition("\t")
            parts = ngram.split(" ")
            if len(parts) != 3 or "_" in ngram:
                continue
            a, b, c = parts
            if c in CONTRACTIONS:
                joined = spelled(b + c, words, lower)
                first = spelled(a, words, lower)
                pair = (first, joined) if joined and first else None
            elif b in CONTRACTIONS:
                joined = spelled(a + b, words, lower)
                second = spelled(c, words, lower)
                pair = (joined, second) if joined and second else None
            else:
                continue
            if pair is None:
                continue
            total = 0
            for entry in years.split("\t"):
                year, count, _ = entry.split(",")
                if int(year) >= 1990:
                    total += int(count)
            if total:
                counts[pair] += total
    with open(out, "w", encoding="utf-8") as tsv:
        for (a, b), count in counts.items():
            tsv.write(f"{a}\t{b}\t{count}\n")


def merge(out, parts):
    counts = collections.Counter()
    for part in parts:
        with open(part, encoding="utf-8") as tsv:
            for line in tsv:
                a, b, count = line.rstrip("\n").split("\t")
                counts[(a, b)] += int(count)
    with gzip.open(out, "wt", encoding="utf-8") as tsv:
        for (a, b), count in sorted(counts.items()):
            tsv.write(f"{a}\t{b}\t{count}\n")


def write_pairs(counts, words, lower, out):
    """The pairs of dictionary words (spelled as the dictionary does), summed over capitals, positive counts only."""
    pairs = collections.Counter()
    for (a, b), count in counts.items():
        if count <= 0:
            continue
        x = spelled(a, words, lower)
        y = spelled(b, words, lower)
        if x and y:
            pairs[(x, y)] += count
    with gzip.open(out, "wt", encoding="utf-8") as tsv:
        for (a, b), count in sorted(pairs.items()):
            tsv.write(f"{a}\t{b}\t{count}\n")


def combine(wordlist, pairs_path, out):
    """The word list with each word's pairs as `bigram=` lines, `f` from the pair's mutual information."""
    words, _ = read_wordlist(wordlist)
    pairs = collections.defaultdict(list)
    first_totals = collections.Counter()
    second_totals = collections.Counter()
    total = 0
    with gzip.open(pairs_path, "rt", encoding="utf-8") as tsv:
        for line in tsv:
            a, b, count = line.rstrip("\n").split("\t")
            count = int(count)
            pairs[a].append((b, count))
            first_totals[a] += count
            second_totals[b] += count
            total += count
    written = 0
    with gzip.open(wordlist, "rt", encoding="utf-8") as source, gzip.open(out, "wt", encoding="utf-8") as target:
        for line in source:
            if line.startswith("dictionary="):
                # Each word's pairs are written the most frequent first: the reader takes the first ones (BinaryDictionary.PAIRS_SORTED)
                line = line.rstrip("\n") + ",pairs_sorted=1\n"
            target.write(line)
            if not line.startswith(" word="):
                continue
            fields = dict(part.split("=", 1) for part in line.strip().split(",") if "=" in part)
            word = fields.get("word")
            for second, count in sorted(pairs.get(word, ()), key=lambda item: -item[1]):
                if second not in words:
                    continue
                # How much likelier [second] is after [word] than anywhere: P(second | word) / P(second)
                ratio = (count / first_totals[word]) / (second_totals[second] / total)
                frequency = words[second] + STEPS_PER_DOUBLING * math.log2(ratio) if ratio > 1 else words[second]
                target.write(f"  bigram={second},f={min(255, max(words[second], round(frequency)))}\n")
                written += 1
    print(f"{out}: {written} pairs", file=sys.stderr)


if __name__ == "__main__":
    command, *args = sys.argv[1:]
    if command == "kwjp":
        kwjp(*args)
    elif command == "gbooks-shard":
        gbooks_shard(*args)
    elif command == "gbooks-contractions":
        gbooks_contractions(*args)
    elif command == "merge":
        merge(args[0], args[1:])
    elif command == "combine":
        combine(*args)
    else:
        sys.exit(__doc__)
