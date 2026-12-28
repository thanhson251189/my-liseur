# Tùy chọn fork cho Google trên máy (`mymlkit`)

### Trạng thái: Đang dùng, đã xác nhận trên máy thật

- **Mục đích:** Áp dụng các tùy chọn hiển thị và hậu xử lý giống MoxhiMT/OPUS-MT (song ngữ + màu song ngữ, in nghiêng hội thoại, bảng thuật ngữ `learnTerm`, sửa dấu câu `MoxhiPolish`, chặn dịch sai hệ chữ `SourceScriptGuard`) cho dịch vụ **`Google trên máy này` (ML Kit)** ở bản `play`, giữ bản `foss` sạch tuyệt đối khỏi ML Kit.
- **Cách chạy:**
  - `MlKitForkPreferences` (trong `app/src/main/`, không import ML Kit) lưu trong `SharedPreferences("mymlkit_prefs")`, mặc định tắt `bilingual` và `italicDialogue` để khi không bật hành vi giống hệt upstream.
  - `MlKitTranslationService` (chỉ trong `app/src/play/`) implement `ForkDisplayOptions`:
    - Trước khi gọi ML Kit: nếu `source != null` và `SourceScriptGuard.matchesSourceScript(source, text)` là `false`, trả nguyên văn không gọi engine.
    - Sau khi ML Kit trả kết quả: chạy `MoxhiPolish.repair(source, raw)` rồi `MoxhiGlossary.apply(source, polished, terms)`.
    - `model()` trả `"gl<revision>"` khi có thuật ngữ để tự làm mới cache dịch.
    - `learnTerm(source, wanted, targetTag)` tự suy ngôn ngữ nguồn từ ký tự chữ (Hán → `zh`, Latin có dấu → `vi`, khác → mô hình khác đã tải), dịch thử bằng ML Kit rồi lưu `MoxhiTerm`.
- **File mới:**
  - `app/src/main/kotlin/com/chmouel/liseur/mymlkit/MlKitForkPreferences.kt`
  - `app/src/play/kotlin/com/chmouel/liseur/mymlkit/MlKitForkSettingsRows.kt`
  - `app/src/testPlay/kotlin/com/chmouel/liseur/mymlkit/MlKitForkOptionsTest.kt`
- **Chỗ nối trong code gốc / dùng chung:**
  - `app/src/play/.../translate/MlKitTranslationService.kt`: tham số `preferences` tùy chọn (giữ test gốc không đổi), `ForkDisplayOptions`, `model()`, `postProcess()`, `SourceScriptGuard`, `learnTerm()`, gọi `MlKitForkSettingsRows`.
  - `app/src/main/.../translate/ServiceTranslate.kt`: đọc `bilingual`/`italicDialogue` qua `ForkDisplayOptions`.
  - `app/src/main/.../translate/TranslationSheet.kt`: đọc `italicDialogue` qua `ForkDisplayOptions`.
  - `app/src/main/.../mymoxhimt/PageTranslationRefresh.kt`, `MoxhiReaderHooks.kt`, `reader/ReaderScreen.kt`: thêm `mlKitDisplayRevision`/`mlKitModelRevision` (tách `currentTranslationSettingsSnapshot` sang `MoxhiReaderHooks.kt` để giảm bytecode `ReaderScreen.kt`).
  - `app/src/main/.../mypretranslate/PreTranslatePlan.kt`: thêm `snapshot.mlKitModelRevision`.
  - 10 file `app/src/main/res/values*/strings.xml`: 5 chuỗi `mymlkit_*`.
- **Không áp dụng:** `contextWindow` (ML Kit được huấn luyện từng câu đơn) và đo tốc độ/tải mô hình Hugging Face (ML Kit có màn quản lý gói ngôn ngữ riêng).
- **Cách gỡ bỏ:** Xóa `mymlkit/` trong `src/main`, `src/play`, `src/testPlay`, gỡ `preferences`/`ForkDisplayOptions`/`MlKitForkSettingsRows` ở `MlKitTranslationService.kt`, gỡ `ForkDisplayOptions` ở `ServiceTranslate.kt`/`TranslationSheet.kt`, gỡ `mlKitDisplayRevision`/`mlKitModelRevision` và các dòng `mymlkit_*` trong 10 file `strings.xml`.
