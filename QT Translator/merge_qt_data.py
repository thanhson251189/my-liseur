"""Merge QT Translator datasets from Google Drive and vBook into a clean NFC dataset."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
import re
import unicodedata

CJK_RE = re.compile(r"[\u3400-\u9fff\uf900-\ufaff]")
CJK_ADJACENT_SPACE_RE = re.compile(
    r"(?<=[\u3400-\u9fff\uf900-\ufaff])\s+(?=[A-Za-z0-9\u3400-\u9fff\uf900-\ufaff])"
    r"|(?<=[A-Za-z0-9])\s+(?=[\u3400-\u9fff\uf900-\ufaff])"
    r"|(?<=[《（「『·])\s+"
    r"|\s+(?=[》）」』·])"
)
HTML_ENTITY_RE = re.compile(r"&#\d+;|&[A-Za-z]+;")
EDGE_QUOTE_OR_PUNCT_RE = re.compile(r"^[\"'“”‘’`,;]+|[\"'“”‘’`,;]+$")
EDGE_PUNCT_RE = re.compile(r"^[.。、：:!?！？·—…]+|[.。、：:·—…]+$")
EMPTY_PUNCT_VALUE_RE = re.compile(r"^[\s()\[\]{}.,;:!?—…\-]+$")
BRACKET_PAIRS = (("(", ")"), ("（", "）"), ("《", "》"), ("「", "」"), ("『", "』"))
DISALLOWED_KEY_CHAR_RE = re.compile(
    r"[^\u3400-\u9fff\uf900-\ufaffA-Za-z0-9 \-+./%~()·・—…、，。：？！（）《》「」『』]"
)
JUNK_VALUE_RE = re.compile(r"[╰╯☆♀♂]|_{4,}")
QMARK_SPAM_RE = re.compile(r"\?{2,}|？{2,}")
QUOTE_PAIRS = (('"', '"'), ("“", "”"), ("'", "'"), ("‘", "’"))
HANGUL_RE = re.compile(r"[\uac00-\ud7af\u1100-\u11ff\u3130-\u318f]+")
MULTI_SPACE_RE = re.compile(r"\s+")
PHIEN_AM_FIXES = {"ゼ": "ze", "ロ": "ro", "忯": "thi", "嚿": "cựu"}
PHIEN_AM_DROPS = {"ッ", "壭"}
CORE_NAME_FIXES = {
    "阿尔卑斯": ("Alb", "Alps"),
    "伊拉克": ("Irag", "Iraq"),
    "巴黎铁塔": ("tháp Effiel", "tháp Eiffel"),
    "美国": (
        "Hợp chúng quốc Hoa Kỳ/United State of America",
        "Hợp chúng quốc Hoa Kỳ/United States of America",
    ),
    "格洛里厄斯群岛": ("quàn đảo Glorioso", "quần đảo Glorioso"),
    "新世界": ("New World/Thế Giới Mới (phim)", "thế giới mới"),
}
VP_VALUE_FIXES = {
    "再看第三眼": ("lại nhìn lần thứ Bao", "lại nhìn lần thứ Ba"),
    "一万两万": ("mộtt vạn hai vạn/một vạn hai vạn", "một vạn hai vạn"),
    "一个赶来禀报的密探": (
        "một tên tmật thám chạy tới bẩm báo",
        "một tên mật thám chạy tới bẩm báo",
    ),
}
LUAT_NHAN_FIXES = {"一边{0}还一边": ("vừa nói {0} vừa", "vừa {0} vừa")}


@dataclass(frozen=True)
class LoadStats:
    mapping: dict[str, str]
    valid_lines: int
    skipped_malformed: int


@dataclass
class CleanStats:
    total_input: int = 0
    kept: int = 0
    rescued_space: int = 0
    rescued_quote: int = 0
    dropped_space_dup: int = 0
    dropped_no_cjk: int = 0
    dropped_html_or_junk: int = 0
    dropped_bad_chars: int = 0
    dropped_quote_edge: int = 0
    dropped_short: int = 0

    def __add__(self, other: CleanStats) -> CleanStats:
        return CleanStats(
            total_input=self.total_input + other.total_input,
            kept=self.kept + other.kept,
            rescued_space=self.rescued_space + other.rescued_space,
            rescued_quote=self.rescued_quote + other.rescued_quote,
            dropped_space_dup=self.dropped_space_dup + other.dropped_space_dup,
            dropped_no_cjk=self.dropped_no_cjk + other.dropped_no_cjk,
            dropped_html_or_junk=self.dropped_html_or_junk + other.dropped_html_or_junk,
            dropped_bad_chars=self.dropped_bad_chars + other.dropped_bad_chars,
            dropped_quote_edge=self.dropped_quote_edge + other.dropped_quote_edge,
            dropped_short=self.dropped_short + other.dropped_short,
        )


@dataclass(frozen=True)
class NameFilterStats:
    kept: dict[str, str]
    clean_stats: CleanStats
    dropped_in_core_names: int
    dropped_in_vietphrase: int


@dataclass(frozen=True)
class WrittenFile:
    name: str
    entries: int
    size_bytes: int


def normalize_text(text: str) -> str:
    return unicodedata.normalize("NFC", text)


def normalize_meanings(
    raw: str,
    sep: str,
    *,
    strip_wrapper_brackets: bool = False,
    strip_trailing_comma: bool = False,
) -> str:
    seen: set[str] = set()
    parts: list[str] = []
    for item in raw.split(sep):
        without_hangul = HANGUL_RE.sub("", normalize_text(item))
        cleaned = MULTI_SPACE_RE.sub(" ", without_hangul).strip()
        if strip_wrapper_brackets and len(cleaned) >= 3:
            if (cleaned[0] == "{" and cleaned[-1] == "}") or (
                cleaned[0] == "[" and cleaned[-1] == "]"
            ):
                cleaned = cleaned[1:-1].strip()
        if strip_trailing_comma:
            cleaned = cleaned.rstrip(",").strip()
        if cleaned and cleaned not in seen:
            seen.add(cleaned)
            parts.append(cleaned)
    return "/".join(parts)


def first_meaning(value: str) -> str:
    return value.split("/", 1)[0].strip()


def load_kv_file(
    path: Path,
    sep: str | None = None,
    *,
    strip_key: bool = True,
    strip_wrapper_brackets: bool = False,
) -> LoadStats:
    if not path.is_file():
        raise FileNotFoundError(f"Missing required dictionary file: {path}")

    mapping: dict[str, str] = {}
    valid_lines = 0
    skipped_malformed = 0

    with path.open("r", encoding="utf-8-sig", errors="replace") as fh:
        for line in fh:
            raw_line = line.rstrip("\r\n")
            if not raw_line.strip():
                continue
            if "=" not in raw_line:
                skipped_malformed += 1
                continue
            raw_key, raw_val = raw_line.split("=", 1)
            key = normalize_text(raw_key.strip() if strip_key else raw_key)
            val = (
                normalize_meanings(
                    raw_val,
                    sep,
                    strip_wrapper_brackets=strip_wrapper_brackets,
                    strip_trailing_comma=not key.endswith(("，", ",")),
                )
                if sep is not None
                else MULTI_SPACE_RE.sub(" ", normalize_text(raw_val.strip()))
            )
            if not key or not val:
                skipped_malformed += 1
                continue
            mapping[key] = val
            valid_lines += 1

    return LoadStats(
        mapping=mapping, valid_lines=valid_lines, skipped_malformed=skipped_malformed
    )


def unwrap_symmetric_quotes(key: str, val: str) -> tuple[str, str, bool]:
    for open_q, close_q in QUOTE_PAIRS:
        if len(key) >= 3 and key.startswith(open_q) and key.endswith(close_q):
            meanings = [m.strip() for m in val.split("/")]
            if meanings and all(
                len(m) >= 3 and m.startswith(open_q) and m.endswith(close_q)
                for m in meanings
            ):
                clean_k = key[len(open_q) : len(key) - len(close_q)].strip()
                clean_v = "/".join(
                    m[len(open_q) : len(m) - len(close_q)].strip() for m in meanings
                )
                return clean_k, clean_v, True
    return key, val, False


def has_unbalanced_brackets(text: str) -> bool:
    return any(
        text.count(open_b) != text.count(close_b) for open_b, close_b in BRACKET_PAIRS
    )


def _rejection_reason(key: str, val: str, min_key_len: int) -> str | None:
    if (
        not key
        or not val
        or EMPTY_PUNCT_VALUE_RE.match(first_meaning(val))
        or HTML_ENTITY_RE.search(key)
        or HTML_ENTITY_RE.search(val)
        or QMARK_SPAM_RE.search(key)
        or JUNK_VALUE_RE.search(val)
    ):
        return "html_or_junk"
    if (
        EDGE_QUOTE_OR_PUNCT_RE.search(key)
        or EDGE_PUNCT_RE.search(key)
        or has_unbalanced_brackets(key)
    ):
        return "quote_edge"
    if len(key) < min_key_len:
        return "short"
    if CJK_RE.search(key) is None:
        return "no_cjk"
    if DISALLOWED_KEY_CHAR_RE.search(key) is not None:
        return "bad_chars"
    return None


def _record_rejection(stats: CleanStats, reason: str) -> None:
    if reason == "html_or_junk":
        stats.dropped_html_or_junk += 1
    elif reason == "quote_edge":
        stats.dropped_quote_edge += 1
    elif reason == "short":
        stats.dropped_short += 1
    elif reason == "no_cjk":
        stats.dropped_no_cjk += 1
    else:
        stats.dropped_bad_chars += 1


def clean_dictionary(
    raw: dict[str, str], *, min_key_len: int = 1
) -> tuple[dict[str, str], CleanStats]:
    stats = CleanStats(total_input=len(raw))
    clean_map: dict[str, str] = {}
    fixable: list[tuple[str, str]] = []

    for key, val in raw.items():
        if CJK_ADJACENT_SPACE_RE.search(key) or EDGE_QUOTE_OR_PUNCT_RE.search(key):
            fixable.append((key, val))
            continue
        reason = _rejection_reason(key, val, min_key_len)
        if reason is not None:
            _record_rejection(stats, reason)
            continue
        clean_map[key] = val

    for key, val in fixable:
        cand_k, cand_v, unwrapped = unwrap_symmetric_quotes(key, val)
        fixed_k = CJK_ADJACENT_SPACE_RE.sub("", cand_k).strip()
        space_fixed = fixed_k != cand_k
        reason = _rejection_reason(fixed_k, cand_v, min_key_len)
        if reason is not None:
            _record_rejection(stats, reason)
            continue
        if fixed_k in clean_map:
            stats.dropped_space_dup += 1
            continue
        clean_map[fixed_k] = cand_v
        if space_fixed:
            stats.rescued_space += 1
        if unwrapped:
            stats.rescued_quote += 1

    stats.kept = len(clean_map)
    return clean_map, stats


def check_vb_pronouns(path: Path) -> str | None:
    if not path.is_file():
        return None

    lines = path.read_text(encoding="utf-8-sig", errors="replace").splitlines()
    has_leading_eq = any(
        line.lstrip().startswith("=") for line in lines if line.strip()
    )
    kv: dict[str, str] = {}
    for line in lines:
        if "=" in line:
            k, v = line.split("=", 1)
            kv[normalize_text(k.strip())] = normalize_text(v.strip())

    # Normal Pronouns.txt maps 他人=người khác, 我=ta/tôi; a 1-line shift turns 他人->hắn and 我->các ngài.
    shifted_pronouns = kv.get("他人") == "hắn" or (
        "我" in kv and not kv["我"].startswith(("ta", "tôi"))
    )
    if has_leading_eq or shifted_pronouns:
        return (
            f"Đã phát hiện file `{path.name}` của nguồn vBook bị lỗi lệch 1 dòng "
            f"(ví dụ: `他人={kv.get('他人', '')}`, `我={kv.get('我', '')}`, "
            "có dòng bắt đầu bằng `=`). File này đã bị bỏ qua và không đưa vào bản gộp."
        )
    return None


def merge_phien_am(
    gd_path: Path, vb_path: Path
) -> tuple[dict[str, str], int, int, int]:
    gd_stats = load_kv_file(gd_path, sep="/")
    vb_stats = load_kv_file(vb_path, sep="|")
    combined = {**gd_stats.mapping, **vb_stats.mapping}

    result: dict[str, str] = {}
    dropped_non_single = 0
    for key, val in combined.items():
        if len(key) != 1 or key in PHIEN_AM_DROPS:
            dropped_non_single += 1
            continue
        reading = PHIEN_AM_FIXES.get(key) or first_meaning(val)
        if not reading or reading == key:
            dropped_non_single += 1
            continue
        result[key] = reading

    return result, len(gd_stats.mapping), len(vb_stats.mapping), dropped_non_single


def merge_vietphrase(
    gd_vp_path: Path,
    gd_vp2_path: Path,
    vb_vp_path: Path,
) -> tuple[dict[str, str], dict[str, str], dict[str, int], CleanStats]:
    gd1 = load_kv_file(gd_vp_path, sep="/")
    gd2 = load_kv_file(gd_vp2_path, sep="/")
    raw_gd = {**gd1.mapping, **gd2.mapping}
    vb = load_kv_file(vb_vp_path, sep="|")

    clean_gd, gd_clean_stats = clean_dictionary(raw_gd, min_key_len=1)
    clean_vb, vb_clean_stats = clean_dictionary(vb.mapping, min_key_len=1)
    for target_map in (clean_gd, clean_vb):
        for key, (expected_old, replacement) in VP_VALUE_FIXES.items():
            if target_map.get(key) == expected_old:
                target_map[key] = replacement
    combined_clean_stats = gd_clean_stats + vb_clean_stats

    merged_vp = {**clean_gd, **clean_vb}
    modern_override = {
        key: gd_val
        for key, gd_val in clean_gd.items()
        if key in clean_vb and first_meaning(gd_val) != first_meaning(clean_vb[key])
    }

    gd_keys = set(clean_gd)
    vb_keys = set(clean_vb)
    stats = {
        "gd_total": len(clean_gd),
        "vb_total": len(clean_vb),
        "overlap": len(gd_keys & vb_keys),
        "gd_only": len(gd_keys - vb_keys),
        "vb_only": len(vb_keys - gd_keys),
        "modern_override": len(modern_override),
        "malformed": gd1.skipped_malformed
        + gd2.skipped_malformed
        + vb.skipped_malformed,
    }
    return merged_vp, modern_override, stats, combined_clean_stats


def build_core_names(
    gd_names_path: Path, gd_names2_path: Path
) -> tuple[dict[str, str], CleanStats]:
    n1 = load_kv_file(gd_names_path, sep="/", strip_wrapper_brackets=True)
    n2 = load_kv_file(gd_names2_path, sep="/", strip_wrapper_brackets=True)
    combined = {**n1.mapping, **n2.mapping}
    cleaned, stats = clean_dictionary(combined, min_key_len=2)
    for key, (expected_old, replacement) in CORE_NAME_FIXES.items():
        if cleaned.get(key) == expected_old:
            cleaned[key] = replacement
    return cleaned, stats


def filter_extended_names(
    vb_name_path: Path,
    core_names: dict[str, str],
    merged_vp: dict[str, str],
) -> NameFilterStats:
    vb_names = load_kv_file(vb_name_path, sep="|", strip_wrapper_brackets=True)
    cleaned, clean_stats = clean_dictionary(vb_names.mapping, min_key_len=2)

    kept: dict[str, str] = {}
    dropped_in_core = 0
    dropped_in_vp = 0
    for key, val in cleaned.items():
        if key in core_names:
            dropped_in_core += 1
            continue
        if key in merged_vp:
            dropped_in_vp += 1
            continue
        kept[key] = val

    return NameFilterStats(
        kept=kept,
        clean_stats=clean_stats,
        dropped_in_core_names=dropped_in_core,
        dropped_in_vietphrase=dropped_in_vp,
    )


def write_kv_file(path: Path, mapping: dict[str, str]) -> WrittenFile:
    lines = [f"{key}={mapping[key]}" for key in sorted(mapping)]
    content = "\n".join(lines) + ("\n" if lines else "")
    path.write_text(content, encoding="utf-8", newline="\n")
    return WrittenFile(
        name=path.name, entries=len(lines), size_bytes=path.stat().st_size
    )


def format_size(size_bytes: int) -> str:
    if size_bytes >= 1024 * 1024:
        return f"{size_bytes / (1024 * 1024):.2f} MB"
    return f"{size_bytes / 1024:.1f} KB"


def write_merge_report(
    out_dir: Path,
    gd_dir: Path,
    vb_dir: Path,
    written_files: list[WrittenFile],
    vp_stats: dict[str, int],
    vp_clean: CleanStats,
    phien_am_info: tuple[int, int, int],
    core_clean: CleanStats,
    ext_stats: NameFilterStats,
    pronouns_warning: str | None,
) -> Path:
    now = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    gd_pa, vb_pa, pa_dropped = phien_am_info
    ext_c = ext_stats.clean_stats

    file_rows = "\n".join(
        f"| `{wf.name}` | {wf.entries:,} | {format_size(wf.size_bytes)} |"
        for wf in written_files
    )

    warning_block = (
        f"\n## Cảnh báo nguồn dữ liệu\n\n> **Cảnh báo:** {pronouns_warning}\n"
        if pronouns_warning
        else ""
    )

    report = f"""# Báo cáo gộp dữ liệu QT Translator

- **Thời gian gộp:** {now}
- **Nguồn Google Drive:** `{gd_dir.name}`
- **Nguồn vBook:** `{vb_dir.name}`
- **Chuẩn hóa:** UTF-8 (không BOM), LF (`\\n`), Unicode NFC, dấu phân tách nghĩa thống nhất `/`

## Các file đã tạo

| File | Số mục | Dung lượng |
|---|---|---|
{file_rows}

## Chi tiết gộp & lọc sạch

### 1. VietPhrase (`VietPhrase.txt` & `VietPhrase_ModernOverride.txt`)
- Google Drive (`VietPhrase.txt` + `VietPhrase2.txt`, sau lọc): **{vp_stats["gd_total"]:,}** mục
- vBook (`VietPhrase.txt`, sau lọc): **{vp_stats["vb_total"]:,}** mục
- Trùng khóa giữa 2 nguồn: **{vp_stats["overlap"]:,}** mục (bản nền ưu tiên văn phong vBook)
- Riêng Google Drive được giữ thêm: **{vp_stats["gd_only"]:,}** mục
- Riêng vBook được giữ thêm: **{vp_stats["vb_only"]:,}** mục
- Khác nghĩa đầu giữa GD và VB (`VietPhrase_ModernOverride.txt`): **{vp_stats["modern_override"]:,}** mục
- Thống kê làm sạch (tổng 2 nguồn):
  - Cứu được cụm dính khoảng trắng cạnh chữ Hán: **{vp_clean.rescued_space:,}** mục (loại trùng bản bẩn đã có bản sạch: **{vp_clean.dropped_space_dup:,}**)
  - Gỡ ngoặc kép bọc đối xứng: **{vp_clean.rescued_quote:,}** mục
  - Loại khóa không có chữ Hán: **{vp_clean.dropped_no_cjk:,}** | Ký tự rác/Pinyin/chống copy: **{vp_clean.dropped_bad_chars:,}**
  - Loại HTML entity / giá trị rác: **{vp_clean.dropped_html_or_junk:,}** | Ngoặc/dấu câu lệch ở rìa: **{vp_clean.dropped_quote_edge:,}** | Dòng lỗi cú pháp: **{vp_stats["malformed"]:,}**

### 2. Phiên âm Hán–Việt (`ChinesePhienAmWords.txt`)
- Nguồn GD: **{gd_pa:,}** mục | Nguồn vBook: **{vb_pa:,}** mục (vBook ghi đè khóa trùng, giữ 1 nghĩa đầu)
- Bỏ khóa không phải 1 ký tự Unicode: **{pa_dropped:,}** mục

### 3. Names cốt lõi (`Names.txt`) & Names mở rộng (`Names_Extended.txt`)
- `Names.txt` (GD `Names.txt` + `Names2.txt`): loại **{core_clean.dropped_short:,}** khóa 1 ký tự và **{core_clean.dropped_no_cjk:,}** khóa không có chữ Hán.
- `Names_Extended.txt` (lọc từ vBook `Name.txt`, tổng đầu vào **{ext_c.total_input:,}** mục):
  - Cứu được cụm dính khoảng trắng: **{ext_c.rescued_space:,}** (trùng bản sạch: **{ext_c.dropped_space_dup:,}**) | Gỡ ngoặc đối xứng: **{ext_c.rescued_quote:,}**
  - Loại khóa 1 ký tự: **{ext_c.dropped_short:,}** | Không chứa CJK: **{ext_c.dropped_no_cjk:,}** | Ký tự rác/Pinyin: **{ext_c.dropped_bad_chars:,}** | HTML/rác: **{ext_c.dropped_html_or_junk:,}** | Ngoặc/dấu câu rìa: **{ext_c.dropped_quote_edge:,}**
  - Loại khóa trùng `Names.txt`: **{ext_stats.dropped_in_core_names:,}** | Trùng `VietPhrase.txt`: **{ext_stats.dropped_in_vietphrase:,}**
  - Còn lại giữ vào `Names_Extended.txt`: **{len(ext_stats.kept):,}**
{warning_block}
## Cập nhật lại sau khi thay đổi dữ liệu nguồn

Chạy lại lệnh sau trong thư mục `QT Translator`:

```bash
python merge_qt_data.py
```
"""
    report_path = out_dir / "MERGE_REPORT.md"
    report_path.write_text(report, encoding="utf-8", newline="\n")
    return report_path


def run_merge(gd_dir: Path, vb_dir: Path, out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)

    phien_am, gd_pa_count, vb_pa_count, pa_dropped = merge_phien_am(
        gd_dir / "ChinesePhienAmWords.txt",
        vb_dir / "PhienAm.txt",
    )
    merged_vp, modern_override, vp_stats, vp_clean = merge_vietphrase(
        gd_dir / "VietPhrase.txt",
        gd_dir / "VietPhrase2.txt",
        vb_dir / "VietPhrase.txt",
    )
    core_names, core_clean = build_core_names(
        gd_dir / "Names.txt",
        gd_dir / "Names2.txt",
    )
    ext_stats = filter_extended_names(
        vb_dir / "Name.txt",
        core_names=core_names,
        merged_vp=merged_vp,
    )
    luat_nhan = load_kv_file(gd_dir / "LuatNhan.txt", sep=None)
    for key, (expected_old, replacement) in LUAT_NHAN_FIXES.items():
        if luat_nhan.mapping.get(key) == expected_old:
            luat_nhan.mapping[key] = replacement
    rules_number = load_kv_file(vb_dir / "Rule.txt", sep=None)
    pronouns_path = vb_dir / "Pronouns.txt"
    pronouns_warning = check_vb_pronouns(pronouns_path)

    written = [
        write_kv_file(out_dir / "VietPhrase.txt", merged_vp),
        write_kv_file(out_dir / "VietPhrase_ModernOverride.txt", modern_override),
        write_kv_file(out_dir / "Names.txt", core_names),
        write_kv_file(out_dir / "Names_Extended.txt", ext_stats.kept),
        write_kv_file(out_dir / "ChinesePhienAmWords.txt", phien_am),
        write_kv_file(out_dir / "LuatNhan.txt", luat_nhan.mapping),
        write_kv_file(out_dir / "Rules_Number.txt", rules_number.mapping),
    ]
    out_pronouns = out_dir / "Pronouns.txt"
    if pronouns_path.is_file() and pronouns_warning is None:
        pronouns_stats = load_kv_file(pronouns_path, sep="|")
        written.append(write_kv_file(out_pronouns, pronouns_stats.mapping))
    elif out_pronouns.exists():
        out_pronouns.unlink()

    report_path = write_merge_report(
        out_dir=out_dir,
        gd_dir=gd_dir,
        vb_dir=vb_dir,
        written_files=written,
        vp_stats=vp_stats,
        vp_clean=vp_clean,
        phien_am_info=(gd_pa_count, vb_pa_count, pa_dropped),
        core_clean=core_clean,
        ext_stats=ext_stats,
        pronouns_warning=pronouns_warning,
    )

    print(f"Merged dataset written to: {out_dir}")
    for wf in written:
        print(f"  - {wf.name}: {wf.entries:,} entries ({format_size(wf.size_bytes)})")
    print(f"  - {report_path.name}")
    if pronouns_warning:
        print(f"WARNING: {pronouns_warning}")


def parse_args() -> argparse.Namespace:
    base_dir = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(
        description="Merge QT Translator datasets (GD + vBook)."
    )
    parser.add_argument(
        "--gd-dir",
        type=Path,
        default=base_dir / "QT Translator_Google Driver",
        help="Path to Google Driver QT dataset directory.",
    )
    parser.add_argument(
        "--vb-dir",
        type=Path,
        default=base_dir / "QT Translator_vbook",
        help="Path to vBook QT dataset directory.",
    )
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=base_dir / "QT Translator_Merged",
        help="Output directory for merged dataset.",
    )
    return parser.parse_args()


if __name__ == "__main__":
    args = parse_args()
    run_merge(args.gd_dir, args.vb_dir, args.out_dir)
