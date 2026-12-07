#!/usr/bin/env python3
"""
The emoji panel's list (SPEC §12) from Unicode's emoji-test.txt (Unicode License v3, sources/license.txt): every
fully-qualified emoji in its group's order, the skin tones of one as variants of it rather than entries of their own.

    emoji/build.py      # sources/emoji-test.txt -> app/src/main/assets/emoji/emoji.txt; sources/cldr -> names_<language>.txt

The output, UTF-8: a line "@category" starts a category (smileys, people, nature, food, travel, activities, objects,
symbols, flags); each following line is an emoji, then, after a tab, its five skin tones (light to dark) separated by
spaces where it has them. Only uniform tones: a sequence of two people with two tones ("handshake: light skin tone,
dark skin tone") isn't offered, as the long press has six choices (§12.2).
"""
import os
import re
import sys
import xml.etree.ElementTree as ElementTree

GROUPS = {
    "Smileys & Emotion": "smileys",
    "People & Body": "people",
    "Animals & Nature": "nature",
    "Food & Drink": "food",
    "Travel & Places": "travel",
    "Activities": "activities",
    "Objects": "objects",
    "Symbols": "symbols",
    "Flags": "flags",
}
TONES = ["light skin tone", "medium-light skin tone", "medium skin tone", "medium-dark skin tone", "dark skin tone"]
LINE = re.compile(r"^([0-9A-F ]+?)\s*;\s*([a-z-]+)\s*#\s*\S+\s+E\d+\.\d+\s+(.+)$")


def read(path):
    """The fully-qualified emoji as (group, text, name), in the file's order."""
    group = None
    entries = []
    with open(path, encoding="utf-8") as lines:
        for line in lines:
            if line.startswith("# group:"):
                group = GROUPS.get(line.split(":", 1)[1].strip())
                continue
            match = LINE.match(line.strip())
            if not match or group is None or match.group(2) != "fully-qualified":
                continue
            text = "".join(chr(int(code, 16)) for code in match.group(1).split())
            entries.append((group, text, match.group(3)))
    return entries


def untoned(name):
    """[name] without its skin tones, and the tones it named ("waving hand: light skin tone" is "waving hand", [light])."""
    base, _, qualifiers = name.partition(": ")
    parts = [part.strip() for part in qualifiers.split(",")] if qualifiers else []
    tones = [part for part in parts if part in TONES]
    rest = [part for part in parts if part not in TONES]
    return (base + (": " + ", ".join(rest) if rest else "")), tones


def build(source, output):
    entries = read(source)
    names = {name for _, _, name in entries}
    variants = {}
    listed = []
    skipped = 0
    for group, text, name in entries:
        base, tones = untoned(name)
        if not tones:
            listed.append((group, text, name))
            continue
        # A variant of an emoji that's listed: uniform tones only (one tone, or the same for every person)
        if base in names and len(set(tones)) == 1:
            variants.setdefault(base, {})[TONES.index(tones[0])] = text
        else:
            skipped += 1
    with open(output, "w", encoding="utf-8") as out:
        current = None
        for group, text, name in listed:
            if group != current:
                out.write("@" + group + "\n")
                current = group
            tones = variants.get(name, {})
            out.write(text + ("\t" + " ".join(tones[i] for i in sorted(tones)) if len(tones) == len(TONES) else "") + "\n")
    toned = sum(1 for name in variants if len(variants[name]) == len(TONES))
    print(f"{os.path.basename(output)}: {len(listed)} emoji, {toned} with skin tones, {skipped} mixed tones left out", file=sys.stderr)


# The search's languages (SPEC §12.3, owner 7 Dec 2026: those of the user's list): the shipped ones
LANGUAGES = ["pl", "en", "de"]


def annotations(paths):
    """CLDR's annotations (Unicode License v3): emoji (without its variation selector) -> (name, keywords)."""
    names = {}
    keywords = {}
    for path in paths:
        for node in ElementTree.parse(path).getroot().iter("annotation"):
            emoji = node.get("cp", "").replace("\ufe0f", "")
            text = (node.text or "").strip()
            if not emoji or not text or text == "↑↑↑":
                continue
            if node.get("type") == "tts":
                names.setdefault(emoji, text)
            else:
                keywords.setdefault(emoji, [part.strip() for part in text.split("|") if part.strip()])
    return {emoji: (names.get(emoji, ""), keywords.get(emoji, [])) for emoji in set(names) | set(keywords)}


def build_names(listed, sources, output, language):
    """The search's file for [language]: each emoji of the list with its name and keywords, a tab between, the keywords separated by "|"."""
    known = annotations([os.path.join(sources, f"annotations_{language}.xml"), os.path.join(sources, f"annotationsDerived_{language}.xml")])
    written = 0
    with open(output, "w", encoding="utf-8") as out:
        for text in listed:
            name, words = known.get(text.replace("\ufe0f", ""), ("", []))
            if not name and not words:
                continue
            words = [word for word in words if word != name]
            out.write(f"{text}\t{name}\t{'|'.join(words)}\n")
            written += 1
    print(f"{os.path.basename(output)}: {written} of {len(listed)} emoji named", file=sys.stderr)


if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    target = os.path.join(here, "..", "app", "src", "main", "assets", "emoji")
    os.makedirs(target, exist_ok=True)
    build(os.path.join(here, "sources", "emoji-test.txt"), os.path.join(target, "emoji.txt"))
    with open(os.path.join(target, "emoji.txt"), encoding="utf-8") as lines:
        listed = [line.split("\t")[0].strip() for line in lines if line.strip() and not line.startswith("@")]
    for language in LANGUAGES:
        build_names(listed, os.path.join(here, "sources", "cldr"), os.path.join(target, f"names_{language}.txt"), language)
