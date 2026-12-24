# mychaptertitles — Dịch tên chương trong Chuyển đến & Mục lục

## Dịch tên chương (`mychaptertitles`) — đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật

- **Mục đích**: tên chương trong file EPUB/TXT (thường là chữ Hán) hiện nguyên văn ở màn **Chuyển đến** và **Mục lục** của trình đọc, người đọc không biết chương nào. Tính năng dịch tên chương hiển thị (kèm tên gốc nhỏ hơn), dịch dần theo dòng đang xem, lưu cache và có nút bật/tắt nhớ lựa chọn; không sửa file sách.
- **Cách chạy**:
  ```
  Trình đọc → Chuyển đến → tab Chương / Mục lục
    └─ chip / nút Dịch tên chương (hiện khi có tên chương cần dịch so với ngôn ngữ đích)
         └─ rememberChapterTitleTranslation(bookLanguage) → ChapterTitleTranslation
              ├─ chapterTitleSourceLanguage(title, bookLanguage) → SourceLanguage
              ├─ chapterTitleTargetTag(snapshot, locale) → ngôn ngữ đích thực tế
              ├─ rememberTranslatedChapterTitle(): WebNovel.displayTranslator.translate(...)
              │     (WebNovelDisplayTranslator: QT → MoxhiMT → ML Kit/Hệ thống ở chế độ Tự động;
              │      cache bộ nhớ + bảng web_translations) rồi TextFix.correctTranslation(...)
              └─ UI: tên tiếng Việt ở dòng chính, tên gốc nhỏ bên dưới
  ```
- **File mới** (`app/src/main/kotlin/com/chmouel/liseur/mychaptertitles/`):
  - `ChapterTitleTranslation.kt`: `ChapterTitlePreferences` (`SharedPreferences("mychaptertitles")`, khóa `translate_chapter_titles`, mặc định `false`); `rememberChapterTitleTranslation(bookLanguage)`; `rememberTranslatedChapterTitle(...)` (áp cả `TextFix.correctTranslation`); `chapterTitleTargetTag`, `chapterSourceLanguageTag`, `chapterTitleSourceLanguage`, `chapterTitleNeedsTranslation` (so tên chương với ngôn ngữ đích thực tế, dùng mã ngôn ngữ sách làm gợi ý khi chữ Latin nhập nhằng).
  - Test: `app/src/test/.../mychaptertitles/ChapterTitleTranslationTest.kt` (3 test: nhận diện zh/ja/en/vi/und, gợi ý ngôn ngữ sách cho tiêu đề Latin nhập nhằng, chỉ dịch khi khác ngôn ngữ đích).
- **Chỗ nối trong code gốc** (đều có comment `Fork hook`):
  - `reader/progress/GoToPage.kt`: `GoToQuestions.bookLanguage: String? = null`; `ReaderViewModel.goToQuestions()` truyền `publication?.metadata?.language?.code` để đoán ngôn ngữ tên chương chính xác (không đụng `ReaderScreen`).
  - `reader/chrome/GoToSheet.kt`: tab Chương lấy `rememberChapterTitleTranslation(questions.bookLanguage)`, chip `FilterChip` bật/tắt; `ChapterRow` nhận tên dịch + tên gốc; tìm kiếm khớp tên gốc + `searchTitles` cục bộ (không bị `sessionCache.clear()` xóa khi >2000 chương) + cache; chỉ tự dịch nền toàn mục lục khi engine hiệu lực là **QT Translator** (tức thì trên máy) và đã nạp `appSettings`, còn MoxhiMT/Gemini/Server chỉ dịch lười dòng đang xem; row dịch xong tự cập nhật `searchTitles`.
  - `reader/chrome/ContentsScreen.kt`: nút icon dịch trong TopAppBar tab Mục lục (icon `theme.chromeForeground`, nền tròn mờ khi bật — theo theme trang, kể cả E-Ink); truyền `ChapterTitleTranslation` xuống `ContentsList`/`ContentsRow` để hiện bản dịch + tên gốc.
  - `mywebnovel/WebNovelDisplayTranslator.kt` (file fork): tách `selectedService(...)` và thêm `effectiveService(context, sourceLang)` để `mychaptertitles` biết engine sắp dùng.
  - 10 file `res/values*/strings.xml`: chuỗi `mychaptertitles_toggle`.
- **Bất biến cần giữ**:
  - Tắt công tắc là trả lại nguyên văn 100% (không ghi đè tên chương trong EPUB/file sách).
  - Không tự gọi dịch vụ trả phí khi chưa bật; bật rồi dùng đúng cấu hình Dịch hiển thị của `mywebnovel` (Tự động chỉ dùng trên máy; chọn tay Server/Gemini mới gửi đám mây).
  - Không dịch nền toàn mục lục với engine trả phí/chậm (Gemini/Server/MoxhiMT) — tránh bắn hàng nghìn request/ONNX và đẩy cache truyện mạng khác; QT thì được phép dịch nền khi người dùng đang gõ tìm kiếm.
  - Tên chương đã cùng ngôn ngữ đích không dịch.
- **Cách gỡ bỏ**: xóa thư mục `mychaptertitles/` và test, gỡ khối `Fork hook` ở `GoToSheet.kt`, `ContentsScreen.kt`, `GoToPage.kt`, `ReaderViewModel.kt`, khôi phục `WebNovelDisplayTranslator` (bỏ `effectiveService`/`selectedService` tách riêng), xóa các dòng `mychaptertitles_` ở 10 `strings.xml`.
- **Đã kiểm tra**: `testPlayDebugUnitTest --tests "com.chmouel.liseur.mychaptertitles.*"` — BUILD SUCCESSFUL (3 test). Chưa kiểm tra trên máy thật.
- **Vá rà soát 24/12/2026**: tiêu đề rỗng/toàn số trả `null` trước khi fallback `bookLanguage`; vòng dịch nền QT kiểm tra thẳng `SourceLanguage.ZH` nên chương mở đầu tiếng Anh/Việt không làm tắt cả mục lục; `searchTitles` reset theo `allChapters`/`snapshot`/`textFixRevision` và cả nhánh cache/`searchTitles` đều áp `correct(...)`; test thêm `"123"`/`""` với `bookLanguage = ZH`.
- **Lưu ý**: chưa hiện thông báo khi bật mà không có engine dịch phù hợp (ví dụ tiếng Anh trên bản foss chưa có dịch hệ thống) — nút vẫn bật nhưng tên chương giữ nguyên.
