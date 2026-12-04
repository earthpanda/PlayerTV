"""Regenerate Tivplay's offline search table from the pinned Unicode Unihan archive."""

import argparse
import hashlib
from pathlib import Path
import struct
import unicodedata
import zipfile


# https://www.unicode.org/Public/17.0.0/ucd/Unihan.zip
ARCHIVE_SHA256 = "f7a48b2b545acfaa77b2d607ae28747404ce02baefee16396c5d2d7a8ef34b5e"
OUTPUT = Path(__file__).resolve().parents[1] / "model/src/main/res/raw/source_search_pinyin.bin"
SYLLABLE_BITS = 10


def build_table(archive_path):
    if hashlib.sha256(archive_path.read_bytes()).hexdigest() != ARCHIVE_SHA256:
        raise ValueError("Expected the pinned Unicode 17.0.0 Unihan archive")
    with zipfile.ZipFile(archive_path) as archive:
        readings = archive.read("Unihan_Readings.txt").decode("utf-8")
    preferred_readings = {}
    for line in readings.splitlines():
        if not line or line.startswith("#"):
            continue
        point, field, value = line.split("\t")
        if field != "kMandarin":
            continue
        preferred = unicodedata.normalize("NFD", value.split()[0].lower())
        syllable = "".join(char for char in preferred if not unicodedata.combining(char))
        if not syllable.isascii() or not syllable.isalpha():
            raise ValueError(f"Invalid reading for {point}")
        preferred_readings[int(point[2:], 16)] = syllable

    syllables = sorted(set(preferred_readings.values()))
    if len(syllables) > 1 << SYLLABLE_BITS:
        raise ValueError("Too many syllables for the binary format")
    indices = {syllable: index for index, syllable in enumerate(syllables)}
    # Big-endian header, ASCII syllables with 16-bit lengths, then sorted packed readings.
    result = bytearray(struct.pack(">4sH", b"PYN1", len(syllables)))
    for syllable in syllables:
        result.extend(struct.pack(">H", len(syllable)))
        result.extend(syllable.encode("ascii"))
    result.extend(struct.pack(">I", len(preferred_readings)))
    for point, syllable in sorted(preferred_readings.items()):
        result.extend(struct.pack(">I", (point << SYLLABLE_BITS) | indices[syllable]))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("unihan_zip", type=Path)
    parser.add_argument("--output", type=Path, default=OUTPUT)
    args = parser.parse_args()
    table = build_table(args.unihan_zip)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(table)
    print(f"{len(table)} bytes, SHA-256 {hashlib.sha256(table).hexdigest()}")


if __name__ == "__main__":
    main()
