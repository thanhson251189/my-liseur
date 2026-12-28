# OPUS-MT (`myenmt`) — dịch Trung/Việt → Anh trên máy

### Trạng thái: Đang dùng, đã xác nhận trên máy thật

- **Mục đích:** Cung cấp dịch ngoại tuyến Trung→Anh và Việt→Anh cho cả flavor `play` và `foss`, dùng lại `onnxruntime-android:1.32.0` sẵn có (không thêm dependency, giấy phép mô hình **CC-BY-4.0** của Helsinki-NLP).
- **Cách chạy:**
  - Người dùng chọn **OPUS-MT** trong Cài đặt Dịch, tải riêng cặp ngôn ngữ cần dùng (`zh→en` ~119 MB hoặc `vi→en` ~159 MB) qua `EnMtDownloadService` (`dataSync` FGS).
  - Với sách Trung, đầu vào tự chuyển Phồn thể → Giản thể bằng bảng `mymoxhimt/trad_simp.txt` sẵn có.
  - Chuẩn hóa + cắt từ bằng `UnigramTokenizer` (SentencePiece Unigram Viterbi trên trie ký tự, thuần Kotlin trong `:fork-core`).
  - Suy luận qua `MoxhiOnnxTranslator` dùng chung (giữ tối đa 1 phiên ONNX trên RAM; khóa `pad_token_id` qua `bannedIds`), hậu xử lý bằng `MoxhiPolish` và `MoxhiGlossary`.
- **Mô hình đã chốt (đã kiểm trên PC với ONNX Runtime 1.32.0):**
  - `ZH_EN`: `Xenova/opus-mt-zh-en` @ `39d480d52a9ea3065a1f117adfe4dbc55de10e6f` (`encoder_model_quantized.onnx` + `decoder_model_quantized.onnx`, ~119 MB).
  - `VI_EN`: `onnx-community/opus-mt-vi-en` @ `8906a4814585fa66e2f9b7f98b277865a51aa626` (`encoder_model_quantized.onnx` + `decoder_model_fp16.onnx`, ~159 MB).
  - **Lưu ý kỹ thuật:** Cả hai `tokenizer.json` khai báo `model.unk_id = 2` (nhưng `vocab[2]` là dấu câu `,` / `.`); `<unk>` thật ở id `1` trong `added_tokens`. `UnigramTokenizer` tra `eosId`/`unkId`/`padId` theo tên token từ `added_tokens` / `vocab`.
- **File mới:**
  - `:fork-core`: `myenmt/UnigramTokenizer.kt`, `myenmt/EnMtModelFiles.kt` + test `UnigramTokenizerTest.kt`, `EnMtModelFilesTest.kt`.
  - `:app`: `myenmt/EnMtPreferences.kt`, `EnMtDownloadService.kt`, `EnMtBenchmark.kt`, `EnMtTranslationService.kt`, `EnMtSettingsRows.kt` + test `EnMtTranslationServiceTest.kt`.
- **Chỗ nối trong code gốc / dùng chung:**
  - `fork-core/.../mymoxhimt/MoxhiTokenizer.kt`: trích interface `OnnxSeq2SeqTokenizer`.
  - `app/.../mymoxhimt/MoxhiOnnxTranslator.kt`: nhận `OnnxSeq2SeqTokenizer` + `bannedIds`.
  - `app/.../mymoxhimt/MoxhiModelStore.kt`: thêm constructor dùng chung cho repo/thư mục bất kỳ.
  - `app/src/{foss,play}/.../translate/TranslateFeatureFactory.kt`: đăng ký `EnMtTranslationService`.
  - `app/src/main/.../translate/PageTranslationBar.kt`: tách nút hành động lỗi (`action`) xuống hàng riêng căn phải dưới hàng trạng thái để nhãn dài (như `"Chọn dịch vụ khác"`) không bóp hẹp câu thông báo lỗi.
  - `app/src/main/.../translate/ServiceTranslate.kt`: cờ `bilingual` và `italicDialogue`.
  - `app/src/main/.../translate/TranslationSheet.kt`: cờ in nghiêng hội thoại.
  - `app/src/main/AndroidManifest.xml`: khai báo `EnMtDownloadService`.
  - `app/src/main/.../mymoxhimt/PageTranslationRefresh.kt`, `MoxhiReaderHooks.kt`, `reader/ReaderScreen.kt`: thêm `enMtDisplayRevision` và `enMtModelRevision` để dịch lại trang khi đổi tùy chọn.
  - `app/src/main/.../mypretranslate/PreTranslatePlan.kt`: đưa `enMtModelRevision` vào `preTranslateIdentityKey` (bỏ qua `enMtDisplayRevision`).
  - 10 file `app/src/main/res/values*/strings.xml`: chuỗi `myenmt_*`.
  - `docs/PRIVACY.md`: ghi chú tải mô hình `OPUS-MT` từ `huggingface.co`.
- **Đã kiểm tra trên máy thật (`R5CR605909X`, SM-G991B, Exynos 2100, Android 15, gói `com.chmouel.liseur.fork.dev`):**
  - Tải cả 2 mô hình trực tiếp từ Hugging Face qua FGS và xác thực SHA-256 (`zh→en`: ~119 MB, `vi→en`: ~159 MB).
  - Kiểm tra cập nhật `zh→en` báo bản mới nhất trên Hugging Face.
  - Speed test ARM64 CPU (không crash, không lọt `<pad>`): `zh→en` `aloneMs=3164`, `jointMs=8213`, `diskMb=113 MiB`, `misplits=5/7`; `vi→en` `aloneMs=3279`, `jointMs=11713`, `diskMb=151 MiB`, `misplits=7/7`.
  - Hộp thoại ⓘ (`Dịch kèm câu phía trước`), thêm/xóa thuật ngữ (`learnTerm` `iPhone` → `ApplePhone`), bảo vệ cặp không hỗ trợ (`en→fr`, `zh→vi`) hoạt động đúng.
  - Dịch trang trực tiếp trong trình đọc (`Không Có Tiền Tu Cái Gì Tiên?`, `zh→en`): 4 đoạn liên tiếp `6.6s–13.5s/đoạn`, peak RSS ~1.01 GB kèm WebView, hiển thị song ngữ đúng màu và dấu ngoặc cong (`“…”`).
  - **Chỉnh sửa UI 28/12/2026:** làm tròn MB half-up (`approxSizeMb` và `downloadedSizes`), thêm chuỗi `myenmt_bilingual_detail` & `myenmt_benchmark_detail` đủ 10 ngôn ngữ, dùng `FlowRow` cho nút Kiểm tra cập nhật/Xóa mô hình, truyền `InfoButton` qua `SwitchRow.info` để thẳng hàng công tắc, tách `action` xuống hàng riêng trong `PageTranslationBar.kt`.
- **Giới hạn mô hình gốc:** `opus-mt-vi-en` thỉnh thoảng bỏ dấu ngoặc kép đóng `”` hoặc dừng sau dấu `?` trong thoại nhiều câu (giống hệt khi chạy Python ONNX Runtime trên PC).
- **Cách gỡ bỏ:** Xóa thư mục `myenmt/` trong `:fork-core` và `:app` (cả `src/test`), xóa 1 dòng đăng ký ở 2 `TranslateFeatureFactory.kt`, `ServiceTranslate.kt`, `TranslationSheet.kt`, `PageTranslationBar.kt`, `AndroidManifest.xml`, `PageTranslationRefresh.kt`, `MoxhiReaderHooks.kt`, `ReaderScreen.kt`, `PreTranslatePlan.kt`, các dòng `myenmt_*` trong 10 file `strings.xml`.
