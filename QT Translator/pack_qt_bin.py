"""Pack merged QT Translator dictionaries into a compact gzipped QTDB binary asset."""

from __future__ import annotations

import argparse
from collections import defaultdict
import gzip
import hashlib
from pathlib import Path
import struct

MAGIC = b"QTDB"
VERSION = 1

SECTION_VIETPHRASE = 1
SECTION_MODERN_OVERRIDE = 2
SECTION_NAMES_CORE = 3
SECTION_NAMES_EXT = 4
SECTION_PHIEN_AM = 5
SECTION_LUAT_NHAN = 6
SECTION_RULES_NUMBER = 7
SECTION_PRONOUNS = 8

SOURCE_FILES = (
    "VietPhrase.txt",
    "VietPhrase_ModernOverride.txt",
    "Names.txt",
    "Names_Extended.txt",
    "ChinesePhienAmWords.txt",
    "LuatNhan.txt",
    "Rules_Number.txt",
    "Pronouns.txt",
)


def first_meaning(raw_val: str) -> str:
    return raw_val.split("/", 1)[0].strip()


def load_entries(path: Path, *, first_only: bool) -> list[tuple[str, str]]:
    if not path.is_file():
        raise FileNotFoundError(f"Missing merged dictionary file: {path}")
    entries: list[tuple[str, str]] = []
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        if not raw_line or "=" not in raw_line:
            continue
        key, raw_val = raw_line.split("=", 1)
        val = first_meaning(raw_val) if first_only else raw_val.strip()
        if key and val:
            entries.append((key, val))
    return entries


def compute_fingerprint(merged_dir: Path) -> bytes:
    hasher = hashlib.sha256()
    for name in sorted(SOURCE_FILES):
        file_path = merged_dir / name
        hasher.update(name.encode("utf-8"))
        hasher.update(b"\x00")
        hasher.update(file_path.read_bytes())
    return hasher.hexdigest()[:12].encode("ascii")


def encode_indexed_table(entries: list[tuple[str, str]]) -> tuple[bytes, int]:
    encoded: list[tuple[bytes, int, bytes, bytes]] = []
    max_key_chars = 0
    for key, val in entries:
        if ord(key[0]) > 0xFFFF:
            continue
        k_bytes = key.encode("utf-8")
        v_bytes = val.encode("utf-8")
        if len(k_bytes) > 0xFF or len(v_bytes) > 0xFFFF:
            continue
        max_key_chars = max(max_key_chars, len(key))
        encoded.append((k_bytes, ord(key[0]), k_bytes, v_bytes))

    encoded.sort(key=lambda item: item[0])

    bucket_ranges: dict[int, list[int]] = defaultdict(lambda: [len(encoded), 0])
    for idx, (_, first_char, _, _) in enumerate(encoded):
        span = bucket_ranges[first_char]
        if idx < span[0]:
            span[0] = idx
        span[1] = idx + 1

    buckets_sorted = sorted(bucket_ranges.items(), key=lambda item: item[0])

    blob = bytearray()
    offsets: list[int] = []
    for _, _, k_bytes, v_bytes in encoded:
        offsets.append(len(blob))
        blob.append(len(k_bytes))
        blob.extend(k_bytes)
        blob.extend(v_bytes)
    offsets.append(len(blob))

    out = bytearray()
    out.extend(struct.pack(">III", len(encoded), max_key_chars, len(buckets_sorted)))
    for first_char, (start_idx, end_idx) in buckets_sorted:
        out.extend(struct.pack(">III", first_char, start_idx, end_idx))
    for off in offsets:
        out.extend(struct.pack(">I", off))
    out.extend(blob)
    return bytes(out), len(encoded)


def encode_phien_am(entries: list[tuple[str, str]]) -> tuple[bytes, int]:
    valid: list[tuple[int, bytes]] = []
    for key, val in entries:
        if len(key) != 1 or ord(key[0]) > 0xFFFF:
            continue
        v_bytes = val.encode("utf-8")
        if len(v_bytes) <= 0xFFFF:
            valid.append((ord(key[0]), v_bytes))

    valid.sort(key=lambda item: item[0])
    out = bytearray(struct.pack(">I", len(valid)))
    for code, v_bytes in valid:
        out.extend(struct.pack(">HH", code, len(v_bytes)))
        out.extend(v_bytes)
    return bytes(out), len(valid)


def encode_kv_list(entries: list[tuple[str, str]]) -> tuple[bytes, int]:
    valid: list[tuple[bytes, bytes]] = []
    for key, val in entries:
        k_bytes = key.encode("utf-8")
        v_bytes = val.encode("utf-8")
        if len(k_bytes) <= 0xFFFF and len(v_bytes) <= 0xFFFF:
            valid.append((k_bytes, v_bytes))

    out = bytearray(struct.pack(">I", len(valid)))
    for k_bytes, v_bytes in valid:
        out.extend(struct.pack(">HH", len(k_bytes), len(v_bytes)))
        out.extend(k_bytes)
        out.extend(v_bytes)
    return bytes(out), len(valid)


def build_qtdb(merged_dir: Path, out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    fingerprint = compute_fingerprint(merged_dir)

    vp_bytes, vp_count = encode_indexed_table(
        load_entries(merged_dir / "VietPhrase.txt", first_only=True)
    )
    mo_bytes, mo_count = encode_indexed_table(
        load_entries(merged_dir / "VietPhrase_ModernOverride.txt", first_only=True)
    )
    names_core_bytes, names_core_count = encode_indexed_table(
        load_entries(merged_dir / "Names.txt", first_only=True)
    )
    names_ext_bytes, names_ext_count = encode_indexed_table(
        load_entries(merged_dir / "Names_Extended.txt", first_only=True)
    )
    pa_bytes, pa_count = encode_phien_am(
        load_entries(merged_dir / "ChinesePhienAmWords.txt", first_only=True)
    )
    ln_bytes, ln_count = encode_kv_list(
        load_entries(merged_dir / "LuatNhan.txt", first_only=False)
    )
    rn_bytes, rn_count = encode_kv_list(
        load_entries(merged_dir / "Rules_Number.txt", first_only=False)
    )
    pr_bytes, pr_count = encode_kv_list(
        load_entries(merged_dir / "Pronouns.txt", first_only=True)
    )

    sections = [
        (SECTION_VIETPHRASE, vp_bytes),
        (SECTION_MODERN_OVERRIDE, mo_bytes),
        (SECTION_NAMES_CORE, names_core_bytes),
        (SECTION_NAMES_EXT, names_ext_bytes),
        (SECTION_PHIEN_AM, pa_bytes),
        (SECTION_LUAT_NHAN, ln_bytes),
        (SECTION_RULES_NUMBER, rn_bytes),
        (SECTION_PRONOUNS, pr_bytes),
    ]

    header_size = 4 + 4 + 12 + 4
    dir_size = len(sections) * 12
    cursor = header_size + dir_size

    binary = bytearray()
    binary.extend(MAGIC)
    binary.extend(struct.pack(">I", VERSION))
    binary.extend(fingerprint)
    binary.extend(struct.pack(">I", len(sections)))

    for section_id, payload in sections:
        binary.extend(struct.pack(">III", section_id, cursor, len(payload)))
        cursor += len(payload)

    for _, payload in sections:
        binary.extend(payload)

    bin_gz_path = out_dir / "qt_dict.qtgz"
    tmp_gz_path = out_dir / "qt_dict.qtgz.part"
    old_gz_path = out_dir / "qt_dict.bin.gz"
    if old_gz_path.exists():
        old_gz_path.unlink()
    with tmp_gz_path.open("wb") as raw_fh:
        with gzip.GzipFile(
            fileobj=raw_fh, mode="wb", compresslevel=9, mtime=0
        ) as gz_fh:
            gz_fh.write(binary)
    tmp_gz_path.replace(bin_gz_path)

    meta_text = "\n".join(
        [
            f"fingerprint={fingerprint.decode('ascii')}",
            f"vietphrase={vp_count}",
            f"modern_override={mo_count}",
            f"names_core={names_core_count}",
            f"names_ext={names_ext_count}",
            f"phien_am={pa_count}",
            f"luat_nhan={ln_count}",
            f"rules_number={rn_count}",
            f"pronouns={pr_count}",
            "",
        ]
    )
    meta_path = out_dir / "qt_dict.meta"
    meta_path.write_text(meta_text, encoding="utf-8", newline="\n")

    raw_mb = len(binary) / (1024 * 1024)
    gz_mb = bin_gz_path.stat().st_size / (1024 * 1024)
    print(
        f"Packed QTDB v{VERSION} [{fingerprint.decode('ascii')}]: "
        f"raw={raw_mb:.2f} MB -> gz={gz_mb:.2f} MB at {bin_gz_path}"
    )


def parse_args() -> argparse.Namespace:
    script_dir = Path(__file__).resolve().parent
    repo_root = script_dir.parent
    parser = argparse.ArgumentParser(
        description="Pack merged QT dataset to QTDB binary."
    )
    parser.add_argument(
        "--merged-dir",
        type=Path,
        default=script_dir / "QT Translator_Merged",
        help="Path to QT Translator_Merged directory.",
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=repo_root / "app" / "src" / "main" / "assets" / "myqt",
        help="Target Android assets/myqt directory.",
    )
    return parser.parse_args()


if __name__ == "__main__":
    args = parse_args()
    build_qtdb(args.merged_dir, args.out_dir)
