#!/usr/bin/env python3
"""Generate the synthetic media test fixtures if they are missing.

Media files are a never-tracked class in this repo (estate gate rule),
so the scanner/androidTest demo files are not in git. This script
synthesizes them locally with ffmpeg: clearly synthetic sine tones
carrying the metadata and chapter marks the tests assert. Generated
files land in the test resource/asset directories and are gitignored
by the media patterns in .gitignore.

Run directly, or let Gradle run it: core:scanner unit tests and the
app androidTest asset merge depend on it.
"""

import argparse
import struct
import subprocess
import sys
import tempfile
from pathlib import Path

CHAPTERS = [
    (0, "Intro"),
    (15000, "Creating a new production"),
    (22000, "Sound analysis"),
    (34000, "Adaptive leveler"),
    (45000, "Global loudness normalization"),
    (60000, "Audio restoration algorithms"),
    (76000, "Output file formats"),
    (94000, "External services"),
    (111500, "Get a free account!"),
]
DURATION_S = 119.04

FFMETADATA = """;FFMETADATA1
title=Auphonic Chapter Marks Demo
artist=Auphonic
album=Auphonic Examples
genre=Podcast
composer=Auphonic Narrator
MVNM=Auphonic Movement
MVIN=2.1
""" + "".join(
    f"""
[CHAPTER]
TIMEBASE=1/1000
START={start}
END={CHAPTERS[i + 1][0] if i + 1 < len(CHAPTERS) else int(DURATION_S * 1000)}
title={name}
"""
    for i, (start, name) in enumerate(CHAPTERS)
)


def ffmpeg(*args: str) -> None:
    subprocess.run(["ffmpeg", "-y", "-v", "error", *args], check=True)


def sine_input() -> list[str]:
    return ["-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100"]


def make_auphonic(dest_dir: Path, meta_file: Path) -> None:
    common = [*sine_input(), "-i", str(meta_file),
              "-map_metadata", "1", "-map_chapters", "1",
              "-t", str(DURATION_S)]
    ffmpeg(*common, "-codec:a", "libmp3lame", "-b:a", "32k",
           str(dest_dir / "auphonic_chapters_demo.mp3"))
    ffmpeg(*common, "-codec:a", "aac", "-b:a", "32k",
           str(dest_dir / "auphonic_chapters_demo.m4a"))
    # Vorbis comments carry chapters as CHAPTERxxx/CHAPTERxxxNAME pairs;
    # ffmetadata chapter mapping does not produce them, so set them
    # explicitly.
    ogg_meta = [
        "-metadata", "title=Auphonic Chapter Marks Demo",
        "-metadata", "artist=Auphonic",
        "-metadata", "album=Auphonic Examples",
    ]
    for i, (start, name) in enumerate(CHAPTERS, start=1):
        stamp = (f"{start // 3600000:02d}:{start // 60000 % 60:02d}:"
                 f"{start // 1000 % 60:02d}.{start % 1000:03d}")
        ogg_meta += ["-metadata", f"CHAPTER{i:03d}={stamp}",
                     "-metadata", f"CHAPTER{i:03d}NAME={name}"]
    ffmpeg(*sine_input(), "-t", str(DURATION_S),
           "-codec:a", "libvorbis", "-b:a", "32k", *ogg_meta,
           str(dest_dir / "auphonic_chapters_demo.ogg"))


def make_chpl(dest: Path) -> None:
    """30 s m4a with a Nero chpl chapter box injected into moov/udta."""
    with tempfile.TemporaryDirectory() as tmp:
        base = Path(tmp) / "base.m4a"
        ffmpeg(*sine_input(), "-t", "30", "-codec:a", "aac", "-b:a", "32k",
               str(base))
        data = base.read_bytes()
    # Walk top-level boxes to find moov. ffmpeg leaves moov at the end
    # (no faststart), so growing it does not shift mdat offsets.
    pos, moov = 0, None
    while pos + 8 <= len(data):
        size = struct.unpack(">I", data[pos:pos + 4])[0]
        if size == 1:
            size = struct.unpack(">Q", data[pos + 8:pos + 16])[0]
        if data[pos + 4:pos + 8] == b"moov":
            moov = (pos, size)
        if size <= 0:
            break
        pos += size
    if moov is None:
        raise SystemExit("generate-test-fixtures: no moov box in base m4a")
    chapters = [(0, "Introduction"), (10000, "Chapter 1"),
                (20000, "Chapter 2")]
    payload = bytes([1, 0, 0, 0]) + b"\x00\x00\x00\x00" + bytes([len(chapters)])
    for start_ms, title in chapters:
        payload += struct.pack(">Q", start_ms * 10000)  # 100 ns units
        payload += bytes([len(title)]) + title.encode()
    chpl = struct.pack(">I", 8 + len(payload)) + b"chpl" + payload
    udta = struct.pack(">I", 8 + len(chpl)) + b"udta" + chpl
    start, size = moov
    dest.write_bytes(
        data[:start] + struct.pack(">I", size + len(udta))
        + data[start + 4:start + size] + udta + data[start + size:])


def make_tag_edit(dest_dir: Path) -> None:
    ffmpeg(*sine_input(), "-t", "2", "-codec:a", "libmp3lame", "-b:a", "32k",
           str(dest_dir / "tag_edit_demo.mp3"))
    ffmpeg(*sine_input(), "-t", "2", "-codec:a", "aac", "-b:a", "32k",
           str(dest_dir / "tag_edit_demo.m4a"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=".",
                        help="repo root (default: current directory)")
    parser.add_argument("--force", action="store_true",
                        help="regenerate even if files already exist")
    args = parser.parse_args()
    root = Path(args.root)
    scanner = root / "core/scanner/src/test/resources"
    assets = root / "app/src/androidTest/assets"
    wanted = [
        scanner / "auphonic_chapters_demo.mp3",
        scanner / "auphonic_chapters_demo.ogg",
        scanner / "auphonic_chapters_demo.m4a",
        scanner / "chpl.m4a",
        scanner / "tag_edit_demo.mp3",
        scanner / "tag_edit_demo.m4a",
        assets / "auphonic_chapters_demo.m4a",
    ]
    if not args.force and all(p.is_file() for p in wanted):
        return 0
    scanner.mkdir(parents=True, exist_ok=True)
    assets.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        meta = Path(tmp) / "chapters.ffmeta"
        meta.write_text(FFMETADATA)
        make_auphonic(scanner, meta)
    make_chpl(scanner / "chpl.m4a")
    make_tag_edit(scanner)
    (assets / "auphonic_chapters_demo.m4a").write_bytes(
        (scanner / "auphonic_chapters_demo.m4a").read_bytes())
    for path in wanted:
        print(f"generated {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
