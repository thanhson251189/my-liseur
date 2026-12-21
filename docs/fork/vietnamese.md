# Tiếng Việt — đủ chuỗi + chọn ngôn ngữ (`vietnamese`)

- Trạng thái: đã nối, chưa kiểm tra trên máy thật.
- **Mục đích**: fork hướng người Việt nhưng trước đây `values-vi` chỉ có chuỗi
  riêng của fork (398/2673 khoá), phần lớn giao diện gốc vẫn tiếng Anh; và
  `AppLanguage` không có `vi` nên không ép được tiếng Việt trong Cài đặt.
- **Cách chạy**:
  - `app/src/main/res/values-vi/strings.xml`: đủ **2673 khoá** (mọi
    `<string>`/`<plurals>` không `translatable="false"` của `values/strings.xml`).
    `<plurals>` chỉ có `quantity="other"` (tiếng Việt chỉ một dạng số nhiều,
    cùng kiểu `values-b+zh+Hans`). Giữ nguyên 398 bản dịch tay sẵn có của fork;
    phần còn lại dịch máy EN→VI (`translate.googleapis.com`) rồi chuẩn hoá
    thuật ngữ (`Focus Reading`, `Đồng bộ`…), giữ nguyên tên riêng
    (`MoxhiMT`, `QT Translator`, `Liseur`, `Google Drive`…) và placeholder
    `%1$s`/`%d`/`%%` (kiểm tra tự động: 0 lệch, 0 thiếu). Chưa rà tay từng câu.
  - Chuỗi nằm ngoài `strings.xml` cũng có bản riêng (lint `MissingTranslation`
    kiểm từng file): `main/res/values-vi/offline_dictionary.xml` (21 chuỗi),
    `foss/res/values-vi/crash.xml` (4), `play/res/values-vi/strings.xml` (261 —
    Gemini, ML Kit, Hardcover, Google Drive; dịch tay) và
    `play/res/values-vi/reporting.xml` (4).
  - **Rà bản dịch máy (20/12/2026)**: soát theo nhóm thuật ngữ, sửa 98 chuỗi
    trong `main/res/values-vi/strings.xml`: highlights → "đoạn tô sáng"/"tô sáng",
    `Clear` → "Xóa"/"Bỏ chọn", rating/review → "xếp hạng"/"nhận xét", review từ
    vựng → "ôn tập", speech service → "dịch vụ giọng nói", Calibre không còn bị
    dịch thành "tầm cỡ", `liseur-sync` giữ nguyên tên, thống nhất "tệp"/"Chạm".
    Placeholder giữ nguyên, XML hợp lệ.
  - **Sửa lỗi hiển thị tiếng Việt (20/12/2026, sau `v0.39.0-fork.17`)**:
    `codex_title` "Companion" → "Đồng hành" (trước viết thường), 33 nhãn viết
    hoa chữ đầu, sửa dịch sai nghĩa (Accent hex → "Màu nhấn (hex)", Justified →
    "Căn đều", Westerns → "Truyện miền Tây", Shelf actions → "Thao tác kệ",
    Imprint → "Ấn hiệu", privacy của Đọc to → "không có văn bản nào rời khỏi
    máy", "chuyển văn bản thành giọng nói"), `home_browse_all` →
    "Xem tất cả các sách" (bỏ số đếm), `home_recently_added` → "Mới lên kệ".
    Layout: màn Đọc to bị ép chữ 1 ký tự/dòng khi tiếng Việt + font hệ thống
    lớn — khối ghi chú + nút "Cài đặt chuyển văn bản thành giọng nói" xếp dọc
    lại (`DeviceSpeechService.kt`, `Fork fix`).
  - **Khôi phục mytts (20/12/2026)**: thanh trượt tốc độ 0,5×–3× bước 0,1 trở
    lại thay cho thanh 0,75×–3× bước 0,05 của bản gốc — xem `docs/fork/mytts.md`.
  - `AppLanguage.VIETNAMESE("vi", "Tiếng Việt")`: danh sách chọn ngôn ngữ
    trong Cài đặt tự lấy từ `AppLanguage.entries`; `fromTag("vi-VN")` →
    `VIETNAMESE`. Android 13+ tự thêm tiếng Việt vào per-app language nhờ
    `generateLocaleConfig` (thư mục `values-vi` đi kèm).
  - `app/build.gradle.kts`: đã **gỡ khối tắt `MissingTranslation`** — lint lại
    báo chuỗi nào thiếu bản dịch ở bất kỳ ngôn ngữ nào (kể cả `vi`).
- **Chỗ nối / file sửa**: `values-vi/strings.xml` (đủ chuỗi), `AppLanguage.kt`
  (1 dòng enum), `AppLanguageTest.kt` (1 dòng test vùng miền),
  `app/build.gradle.kts` (gỡ khối lint — trở về nguyên bản upstream).
- **Đã kiểm tra** (20/12/2026): đối chiếu khoá/placeholder `values` vs `values-vi`
  (cả 3 flavor): 0 thiếu, 0 lệch; XML hợp lệ;
  `testPlayDebugUnitTest --tests "...ui.settings.AppLanguageTest"` (7 test) +
  `lintPlayDebug` + `lintFossDebug` → **BUILD SUCCESSFUL** (đã bật lại
  `MissingTranslation`). Chưa kiểm tra trên máy thật.
- **Cách cập nhật khi thêm chuỗi**: thêm chuỗi vào `values/strings.xml` + 9
  ngôn ngữ gốc như upstream, **và** thêm bản dịch vào `values-vi/strings.xml`;
  quên là lint `MissingTranslation` báo. Khi kéo code gốc: dò xem upstream có
  thêm `<string>` mới nào trong `values/strings.xml` thì dịch bổ sung vào
  `values-vi` (cùng tên). Muốn sửa câu dịch chưa vừa ý: sửa trực tiếp nội dung
  giữa hai thẻ trong `values-vi/strings.xml`, không cần đổi gì khác.
- **Rà lại nghĩa tiếng Việt (21/12/2026)**: người dùng báo nút Lưu hiện "Cứu" —
  key `save` và `vocabulary_badge_save` bị dịch máy theo nghĩa "cứu hộ". Đợt
  này rà lại toàn bộ nhãn ngắn (857 chuỗi ≤ 14 ký tự) và sửa 100+ chuỗi dịch
  sát từng chữ: `save` → "Lưu", `remove` → "Xóa" (không phải "Di dời"),
  `back/reader_back/jump_back/page_taps_back` → "Quay lại" (không phải "Mặt
  sau"), `dismiss/catalog_partial_dismiss` → "Đóng" (không "Miễn nhiệm"),
  `reader_advanced/settings_advanced/calibre_show_advanced` → "Nâng cao" (không
  "Trình độ cao"), `settings_intelligence` → "AI" (không "Tình báo"),
  `reader_theme_custom`/`server_kind_custom` → "Tùy chỉnh" (không "Phong tục"),
  `colour_orange` → "Màu cam", `go_to_position` → "Vị trí" (không "Chức vụ"),
  `read_aloud_settings_server_model`/`companion_details_model`/
  `companion_settings_model` → "Mô hình" (không "Người mẫu"), `reader_contents`
  → "Mục lục" (không "Nội dung"), `library_folders`/`book_details_from_folder`
  → "Thư mục theo dõi", `reader_page_turn_style_lift/slide` → "Nhấc lên"/
  "Trượt", `reader_orientation_portrait/landscape` → "Dọc"/"Ngang",
  `reader_text_align_ragged` → "Không căn đều", `reader_hyphens_on`/
  `settings_volume_keys_on`/`eink_on` → "Bật", `footer_field_battery` → "Pin",
  `reader_font_weight`/`_light` → "Độ đậm"/"Mảnh", `tap_zones_left/right` →
  "Chỉ bên trái/phải", `reader_progress` → "Tiến độ", `settings_appearance`/
  `reader_typography` → "Giao diện"/"Giao diện đọc" (không "Vẻ bề ngoài"/
  "Ngoại hình đọc"), `export_annotations`/`book_actions_manage_export` →
  "Xuất", `about_title`/`settings_about` → "Giới thiệu", `whole_book_resume` →
  "Tiếp tục" (không "Bản tóm tắt"), `book_metadata_cover_label`/`_remove_cover`
  → "Bìa"/"Xóa bìa", `audiobook_play` → "Phát sách nói", `vocabulary_hard` →
  "Khó", `vocabulary_definition` → "Định nghĩa"; sửa các câu dài sai nghĩa:
  `translation_settings_saved_none` → "Chưa lưu bản dịch nào",
  `clear_account_translations_choice_hint`/"Các thiết bị khác vẫn giữ những
  bản dịch chúng đã có.", `read_aloud_settings_key_*`/`server_api_key_storage_note`
  dùng "khóa" (không "chìa khóa"), `settings_dictionary_on_long_press_detail`,
  `companion_settings_recaps_summary` (Aa → Nâng cao), `reader_bookorbit_choice_saved`
  ("vị trí đọc"), `welcome_restore_backup_hint`, nhóm "loạt bài" → "bộ truyện",
  `hidden_books_put_back` → "Đưa trở lại", `series_status_*`, `starter_category_*`,
  `the_end` → "Hết", `more_options` → "Thêm", `read_aloud_problem_skip` → "Bỏ qua",
  `companion_setup_action` → "Thiết lập", `reading_stats_sessions` → "Lần đọc",
  `book_details_description` → "Mô tả", `book_metadata_field_reset`/
  `selection_reset_short`/`reader_advanced_reset_section` → "Đặt lại", v.v.
  Ghi chú: chỉ sửa phần `values-vi/strings.xml`; các ngôn ngữ khác giữ nguyên.
- **Cách gỡ**: xóa mọi thư mục `values-vi` (main: `strings.xml` +
  `offline_dictionary.xml`; foss: `crash.xml`; play: `strings.xml` +
  `reporting.xml`), xóa dòng `VIETNAMESE` trong `AppLanguage.kt` (+ comment
  `Fork hook`) và dòng test `vi-VN` trong `AppLanguageTest.kt`. Không cần thêm
  gì khác vì upstream không có `values-vi`.
