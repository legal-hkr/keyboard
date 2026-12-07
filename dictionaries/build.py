#!/usr/bin/env python3
"""
Builds the keyboard's bundled dictionaries: AOSP word lists (the "combined" text format) to AOSP binary
dictionaries, format version 2 (202), the format the keyboard reads (`dictionary/BinaryDictionary.kt`)
and the one dictionaries added from files come in.

    dictionaries/build.py                 # every list in dictionaries/sources (with its pairs, pairs.py), into app/src/main/assets/dictionaries
    dictionaries/build.py SOURCE OUTPUT   # one list

The format follows AOSP LatinIME's FormatSpec (Apache 2.0): a header of attributes, then the words as a
Patricia trie of PtNode arrays, each array placed before all of its descendants, so every children
address is a positive offset and a word is found from its node's address the way LatinIME does it.
Characters from 0x20 to 0xFF take one byte, the rest three (no code point table). Pairs ("bigram=" lines
under a word) are written when a list has them, and so are shortcuts ("shortcut=" lines: AOSP's English list
has 99, its autocorrect whitelist, "ill" to "I'll"), which LatinIME's reader of version 2 still reads.
"""
import gzip
import os
import sys

MAGIC = 0x9BC13AFE
VERSION = 202

FLAG_MULTIPLE_CHARS = 0x20
FLAG_TERMINAL = 0x10
FLAG_BIGRAMS = 0x04
FLAG_NOT_A_WORD = 0x02
FLAG_POSSIBLY_OFFENSIVE = 0x01
CHILDREN_SIZE_FLAGS = {0: 0x00, 1: 0x40, 2: 0x80, 3: 0xC0}

BIGRAM_HAS_NEXT = 0x80
BIGRAM_NEGATIVE = 0x40
BIGRAM_SIZE_FLAGS = {1: 0x10, 2: 0x20, 3: 0x30}

MAX_FREQUENCY = 255
MAX_BIGRAM_FREQUENCY = 15
WHITELIST = 15
FLAG_SHORTCUTS = 0x08
CHARACTERS_TERMINATOR = 0x1F


def read_combined(path):
    """The list's header attributes and its words: word -> (frequency, flags, [(next word, frequency)], [(shortcut, frequency)])."""
    opener = gzip.open if path.endswith(".gz") else open
    attributes = {}
    words = {}
    current = None
    with opener(path, "rt", encoding="utf-8") as lines:
        for line in lines:
            line = line.rstrip("\n")
            if not line.strip():
                continue
            fields = parse_fields(line.strip())
            if not line.startswith(" "):
                attributes = fields
            elif line.startswith("  "):
                # Attributes of the word above: its pairs and its shortcuts ("whitelist" is LatinIME's 15)
                if current is not None and "bigram" in fields:
                    words[current][2].append((fields["bigram"], int(fields.get("f", 0))))
                if current is not None and "shortcut" in fields:
                    frequency = fields.get("f", "0")
                    words[current][3].append((fields["shortcut"], WHITELIST if frequency == "whitelist" else min(int(frequency), WHITELIST)))
            elif "word" in fields:
                current = fields["word"]
                flags = 0
                if fields.get("not_a_word") == "true":
                    flags |= FLAG_NOT_A_WORD
                if fields.get("possibly_offensive") == "true":
                    flags |= FLAG_POSSIBLY_OFFENSIVE
                frequency = max(0, min(MAX_FREQUENCY, int(fields.get("f", 0))))
                words[current] = (frequency, flags, [], [])
    return attributes, words


def parse_fields(text):
    """`key=value,key=value`; a word may itself hold a comma only as its last field, which AOSP's lists never do."""
    fields = {}
    for part in text.split(","):
        if "=" in part:
            key, value = part.split("=", 1)
            fields[key] = value
    return fields


class Node:
    __slots__ = ("chars", "children", "frequency", "flags", "bigrams", "shortcuts", "address", "size", "children_address")

    def __init__(self, chars):
        self.chars = chars
        self.children = []
        self.frequency = None
        self.flags = 0
        self.bigrams = []
        self.shortcuts = []
        self.address = 0
        self.size = 0
        self.children_address = 0


def build_trie(words):
    """A character trie, then each chain of nodes without words and with one child merged into one node (Patricia)."""
    root = Node([])
    index = {}
    for word, (frequency, flags, bigrams, shortcuts) in words.items():
        node = root
        for code_point in (ord(c) for c in word):
            child = index.get((id(node), code_point))
            if child is None:
                child = Node([code_point])
                node.children.append(child)
                index[(id(node), code_point)] = child
            node = child
        node.frequency = frequency
        node.flags = flags
        node.bigrams = bigrams
        node.shortcuts = shortcuts
    compress(root)
    sort(root)
    return root


def compress(node):
    for child in node.children:
        while child.frequency is None and len(child.children) == 1:
            only = child.children[0]
            child.chars = child.chars + only.chars
            child.children = only.children
            child.frequency = only.frequency
            child.flags = only.flags
            child.bigrams = only.bigrams
            child.shortcuts = only.shortcuts
        compress(child)


def sort(node):
    node.children.sort(key=lambda n: n.chars[0])
    for child in node.children:
        sort(child)


def arrays_in_order(root):
    """The PtNode arrays, each before its descendants and the children of a node before those of its next sibling."""
    order = []

    def visit(node):
        if node.children:
            order.append(node)
            for child in node.children:
                visit(child)

    visit(root)
    return order


def char_size(code_point):
    return 1 if 0x20 <= code_point <= 0xFF else 3


def offset_size(offset):
    offset = abs(offset)
    if offset <= 0xFF:
        return 1
    if offset <= 0xFFFF:
        return 2
    if offset <= 0xFFFFFF:
        return 3
    raise ValueError("offset too large: %d" % offset)


def count_size(count):
    return 1 if count <= 0x7F else 2


def node_head_size(node):
    """Flags, characters and frequency: the part before the children address."""
    size = 1 + sum(char_size(c) for c in node.chars)
    if len(node.chars) > 1:
        size += 1
    if node.frequency is not None:
        size += 1
    return size


def shortcuts_size(node):
    """The shortcut list: its size field (2 bytes, counting itself), then flags and the target's characters with a terminator."""
    if node.frequency is None or not node.shortcuts:
        return 0
    return 2 + sum(1 + sum(char_size(ord(c)) for c in target) + 1 for target, _ in node.shortcuts)


def place(arrays, estimate, start):
    """Addresses of every array and node from the file's start ([start]: after the header); [estimate] gives each node's size."""
    address = start
    for parent in arrays:
        parent.children_address = address
        address += count_size(len(parent.children))
        for node in parent.children:
            node.address = address
            node.size = estimate(node)
            address += node.size
    return address


def sized(word_nodes):
    """A size function from the current addresses (sizes only shrink from pass to pass, so this settles)."""

    def size(node):
        total = node_head_size(node)
        if node.children:
            field = node.address + node_head_size(node)
            total += offset_size(node.children_address - field)
        total += shortcuts_size(node)
        if node.frequency is not None and node.bigrams:
            position = node.address + total
            for target, _ in node.bigrams:
                position += 1
                position += offset_size(word_nodes[target].address - position)
            total = position - node.address
        return total

    return size


def write_uint(buffer, value, size):
    buffer.extend(value.to_bytes(size, "big"))


def write_char(buffer, code_point):
    if char_size(code_point) == 1:
        buffer.append(code_point)
    else:
        write_uint(buffer, code_point, 3)


def bigram_frequency_diff(unigram, bigram):
    """AOSP's discretization of a pair's frequency above its second word's own (BinaryDictEncoderUtils)."""
    bigram = max(bigram, unigram)
    step = (MAX_FREQUENCY - unigram) / (1.5 + MAX_BIGRAM_FREQUENCY)
    first = 1 + unigram + step / 2.0
    steps = int((bigram - first) / step) if step > 0 else 0
    return max(0, min(MAX_BIGRAM_FREQUENCY, steps))


def write(arrays, word_nodes, start):
    out = bytearray()
    for parent in arrays:
        assert start + len(out) == parent.children_address, "array address"
        count = len(parent.children)
        write_uint(out, count | 0x8000 if count > 0x7F else count, count_size(count))
        for node in parent.children:
            begin = start + len(out)
            assert begin == node.address, "node address"
            children = node.children_address - (node.address + node_head_size(node)) if node.children else 0
            children_size = offset_size(children) if node.children else 0
            flags = CHILDREN_SIZE_FLAGS[children_size] | node.flags
            if len(node.chars) > 1:
                flags |= FLAG_MULTIPLE_CHARS
            if node.frequency is not None:
                flags |= FLAG_TERMINAL
                if node.shortcuts:
                    flags |= FLAG_SHORTCUTS
                if node.bigrams:
                    flags |= FLAG_BIGRAMS
            out.append(flags)
            for code_point in node.chars:
                write_char(out, code_point)
            if len(node.chars) > 1:
                out.append(CHARACTERS_TERMINATOR)
            if node.frequency is not None:
                out.append(node.frequency)
            if children_size:
                write_uint(out, children, children_size)
            if node.frequency is not None and node.shortcuts:
                write_uint(out, shortcuts_size(node), 2)
                for i, (target, frequency) in enumerate(node.shortcuts):
                    out.append((BIGRAM_HAS_NEXT if i < len(node.shortcuts) - 1 else 0) | frequency)
                    for code_point in (ord(c) for c in target):
                        write_char(out, code_point)
                    out.append(CHARACTERS_TERMINATOR)
            if node.frequency is not None and node.bigrams:
                for i, (target, frequency) in enumerate(node.bigrams):
                    target_node = word_nodes[target]
                    field = start + len(out) + 1
                    offset = target_node.address - field
                    size = offset_size(offset)
                    bigram_flags = BIGRAM_SIZE_FLAGS[size]
                    if i < len(node.bigrams) - 1:
                        bigram_flags |= BIGRAM_HAS_NEXT
                    if offset < 0:
                        bigram_flags |= BIGRAM_NEGATIVE
                    bigram_flags |= bigram_frequency_diff(target_node.frequency, frequency)
                    out.append(bigram_flags)
                    write_uint(out, abs(offset), size)
            assert start + len(out) - begin == node.size, "node size"
    return out


def header(attributes):
    body = bytearray()
    for key, value in attributes.items():
        for text in (key, value):
            for code_point in (ord(c) for c in text):
                write_char(body, code_point)
            body.append(CHARACTERS_TERMINATOR)
    out = bytearray()
    write_uint(out, MAGIC, 4)
    write_uint(out, VERSION, 2)
    write_uint(out, 0, 2)
    write_uint(out, 12 + len(body), 4)
    return out + body


def build(source, output):
    attributes, words = read_combined(source)
    root = build_trie(words)
    word_nodes = {}

    def index(node, prefix):
        for child in node.children:
            word = prefix + "".join(map(chr, child.chars))
            if child.frequency is not None:
                word_nodes[word] = child
            index(child, word)

    index(root, "")
    # Pairs only to words in the list
    for node in word_nodes.values():
        node.bigrams = [(target, frequency) for target, frequency in node.bigrams if target in word_nodes]
    arrays = arrays_in_order(root)
    head = header(attributes)
    start = len(head)

    def first_estimate(node):
        size = node_head_size(node) + (3 if node.children else 0) + shortcuts_size(node)
        if node.frequency is not None:
            size += 4 * len(node.bigrams)
        return size

    place(arrays, first_estimate, start)
    # Sizes from the addresses, again until nothing changes (they only shrink)
    while True:
        size = sized(word_nodes)
        sizes = {id(node): size(node) for parent in arrays for node in parent.children}
        changed = any(sizes[id(node)] != node.size for parent in arrays for node in parent.children)
        place(arrays, lambda node: sizes[id(node)], start)
        if not changed:
            break
    body = write(arrays, word_nodes, start)
    with open(output, "wb") as f:
        f.write(head + body)
    pairs = sum(len(n.bigrams) for n in word_nodes.values())
    shortcuts = sum(len(n.shortcuts) for n in word_nodes.values())
    print("%s: %d words, %d pairs, %d shortcuts, %d bytes" % (os.path.basename(output), len(word_nodes), pairs, shortcuts, len(head) + len(body)))


# Each dictionary's word list, its word pairs where it has them (`pairs.py`, see README.md), and the file it becomes
SOURCES = {
    "pl_wordlist.combined.gz": ("pl_pairs.tsv.gz", "main_pl.dict"),
    "en_US_wordlist.combined.gz": ("en_US_pairs.tsv.gz", "main_en_US.dict"),
}


if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    if len(sys.argv) == 3:
        build(sys.argv[1], sys.argv[2])
    else:
        import tempfile
        import pairs
        assets = os.path.join(here, "..", "app", "src", "main", "assets", "dictionaries")
        os.makedirs(assets, exist_ok=True)
        for source, (pair_file, output) in SOURCES.items():
            wordlist = os.path.join(here, "sources", source)
            pair_path = os.path.join(here, "sources", pair_file)
            if os.path.exists(pair_path):
                # The word list with its pairs as bigram= lines, built from that
                with tempfile.TemporaryDirectory() as folder:
                    combined = os.path.join(folder, source)
                    pairs.combine(wordlist, pair_path, combined)
                    build(combined, os.path.join(assets, output))
            else:
                build(wordlist, os.path.join(assets, output))
