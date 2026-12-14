# mypretranslate — Dịch trước N chương & Toàn bộ sách chạy nền

## Tên tính năng — trạng thái (đã nối, đã pass unit test JVM)

- **Mục đích**: Khi đọc truyện dài hoặc nghe đọc to bằng MoxhiMT trên máy, `PageTranslation` mặc định chỉ dịch trước `12` câu (~1–2 màn hình) nên lật qua chương mới rất dễ khựng chờ dịch. Module `mypretranslate` bổ sung tùy chọn:
  1. **Dịch trước N chương cuốn chiếu (mặc định bật, `N = 5`, chỉnh `1..20`)**: dịch nốt phần còn lại của chương đang đọc và tự động dịch tiếp `N` chương kế tiếp; tự trượt cửa sổ khi lật sang chương mới và nhường ưu tiên tuyệt đối cho trang đang xem.
  2. **Dịch toàn bộ sách chạy nền**: chạy qua Foreground Service `PreTranslateService` (`dataSync`), xuất phát từ chương đang đọc trở đi rồi vòng lại các chương đầu để chương sắp đọc xong trước, giữ sống khi chuyển app hoặc tắt màn hình, hỗ trợ Tạm dừng / Tiếp tục / Dừng.
  3. **Bảo vệ dịch vụ tốn phí (mặc định bật)**: chỉ tự chạy nền với công cụ dịch trên máy (`destination == null`, tức MoxhiMT / ML Kit), tránh tự gọi API trả phí trừ khi người dùng chủ động tắt công tắc bảo vệ.
  4. **Lưu cache cho truyện web chưa lên kệ (`mywebnovel`) & sách ngoài thư viện**: giữ bản dịch câu và mode trang cho file EPUB tồn tại trong `files/mywebnovel/` (tự dọn khi xóa truyện web đó), đồng thời bọc `AppContainer.pageTranslations` bằng `SessionFallbackPageTranslationCache` theo `stamp` để cả EPUB mở ngoài không thuộc thư viện cũng không mất bản dịch khi bấm Ngừng rồi bật lại với cùng mô hình.

- **Cách chạy**:
  ```
  ReaderScreen (đang bật dịch trang)
    ├─ pageTranslation.state == Translating ──▶ PreTranslateController.setVisiblePageBusy(true)
    │                                           (luồng nền nhường trước khi gọi translator)
    └─ LaunchedEffect(chương hiện tại, mode, N, onDeviceOnly, identityKey)
         ├─ mode = AHEAD_CHAPTERS ──▶ PreTranslateController dùng publication đang mở
         │     duyệt [k .. min(k + N, last)]:
         │     (nếu là mywebnovel chưa có nội dung thì tải chương theo giãn cách mạng)
         │     ──▶ preTranslateChapter ──▶ lưu bản dịch thô vào SavedTranslations
         └─ mode = WHOLE_BOOK ──▶ PreTranslateService (FGS dataSync)
               mở TranslationPublicationOpener (có overlay WebNovelFeature + MoxhiScript + TextFix)
               duyệt [k .. last] + [0 .. k-1] ──▶ lưu vào SavedTranslations
  ```
  `PageTranslation` và Đọc to (TTS) đọc trực tiếp hit từ `SavedTranslations`, nên lật trang sang chương đã dịch trước là hiện bản dịch ngay lập tức; `TextFix`, song ngữ và in nghiêng vẫn áp dụng động bình thường vì cache lưu bản dịch thô.

- **File mới** (`app/src/main/kotlin/com/chmouel/liseur/mypretranslate/`):

  | File | Việc |
  |---|---|
  | `PreTranslatePlan.kt` | Thuần JVM: enum chế độ, tính danh sách chương (`orderedChapterIndices`), kiểm tra on-device, lọc file EPUB `mywebnovel`, khóa định danh không phụ thuộc chế độ hiển thị, phân loại lỗi |
  | `PreTranslatePreferences.kt` | `SharedPreferences` riêng `mypretranslate` dùng chung `StateFlow` (chế độ mặc định `AHEAD_CHAPTERS`, `N = 5`, `onDeviceOnly = true`) |
  | `PreTranslateEngine.kt` | Coroutine engine `preTranslateChapter` dịch từng câu trong 1 chương, nhường theo `visiblePageBusy`, bỏ qua hit cache và lỗi câu đơn lẻ |
  | `PreTranslateController.kt` | Singleton `PreTranslate.get`: điều phối job cuốn chiếu / FGS toàn bộ sách, Pause / Resume / Stop |
  | `PreTranslateService.kt` | Foreground Service `dataSync` giữ tiến trình dịch toàn bộ sách khi tắt màn hình hoặc đổi app, kèm notification Tạm dừng / Dừng |
  | `PreTranslateUi.kt` | Card cài đặt `PreTranslateSettingsGroup` (dùng `SegmentedChoiceRow`/`Segment`) và thanh trạng thái gọn `PreTranslateReaderStrip` trong reader |
  | `SessionFallbackPageTranslationCache.kt` | Lớp bọc cache trong RAM theo `stamp` cho `AppContainer.pageTranslations` để sách chưa nhập thư viện vẫn giữ bản dịch khi Ngừng → bật dịch lại, và tự xóa khi cache gốc đổi `stamp` |

  Test: `app/src/test/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateTest.kt`.

- **Chỗ nối trong code gốc** (đều có comment `Fork hook (MY_CHANGES.md)`):

  | File | Chỗ nối |
  |---|---|
  | `AndroidManifest.xml` | Khai báo `<service>` `PreTranslateService` (`foregroundServiceType="dataSync"`) |
  | `AppContainer.kt` | Mở rộng `present` trong `savedTranslationsOpening` cho các file EPUB hiện có trong `files/mywebnovel/` (chạy kiểm tra file trên `Dispatchers.IO`), và bọc `pageTranslations` bằng `SessionFallbackPageTranslationCache` |
  | `translate/WholeBookPublication.kt` | Gọi `WebNovelFeature.wrap` trong `onCreatePublication` để dịch nền đọc được các chương web đã tải offline |
  | `translate/TranslationSettingsScreen.kt` | Chèn `PreTranslateSettingsGroup()` trước `WholeBookTranslationsGroup()` |
  | `reader/ReaderScreen.kt` | Theo dõi chương hiện tại + trạng thái bận của trang hiển thị để gọi `syncReaderWindow` / `stopAheadForBook`, và vẽ `PreTranslateReaderStrip` phía trên `PageBar` |
  | 10 file `res/values*/strings.xml` | Các chuỗi `pretranslate_*` |

- **Đã kiểm tra**:
  - Chưa test trực tiếp trên máy thật (cần cài bản `app-play-dev.apk` mới để kiểm chứng luồng FGS, lật chương cuốn chiếu và tiêu thụ bộ nhớ trên truyện dài).

- **Cách gỡ bỏ**: Xóa thư mục `mypretranslate/` (main + test), `docs/fork/mypretranslate.md`, các chuỗi `pretranslate_*`, khối `<service android:name=".mypretranslate.PreTranslateService">` và các khối `Fork hook` liệt kê ở trên.
