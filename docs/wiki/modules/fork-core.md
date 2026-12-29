# Fork Core (engine thuần)

Module thư viện `:fork-core` của fork: chứa engine thuần Kotlin của các tính năng fork để test JVM độc lập với Android — từ điển QT, sửa chữ, nhập văn bản thành EPUB, nguồn truyện mạng, phần thuần của MoxhiMT và OPUS-MT (`myenmt`).

## File chính

- [fork-core/build.gradle.kts:3-9](../../../fork-core/build.gradle.kts#L3-L9) — khai báo fork-owned: engine thuần của fork (QT, myimport), vẫn là Android library để chứa mảnh gắn asset.
- [QtEngine.kt:51-71](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L51-L71) — `QtEngine.translate` thuần Kotlin, xử lý theo dòng và theo mode HAN_VIET/VIETPHRASE.
- [TextFixEngine.kt:11-25](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixEngine.kt#L11-L25) — chuẩn hoá input luật sửa chữ (NFC) trước khi khớp bằng `java.util.regex.Pattern` (luật người dùng; RE2J tuyến tính chỉ dùng ở `ImportChapterSplitter.kt`).
- [ImportEpubBuilder.kt:25-65](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myimport/ImportEpubBuilder.kt#L25-L65) — dựng EPUB từ các chương đã tách, đặt tên chương `ch_%05d.xhtml`, hỗ trợ cờ `cancelled` thoát sạch.
- [ImportDocumentParser.kt:70-152](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myimport/ImportDocumentParser.kt#L70-L152) — nhận diện ngôn ngữ tách riêng `hasVietnameseSpecificChars` khỏi nguyên âm Latin-1 dùng chung và bổ sung Cyrillic (`ru`).
- [WebNovelSourceRegistry.kt:3-29](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourceRegistry.kt#L3-L29) — registry nguồn truyện mạng dựng sẵn và khớp URL trực tiếp.
- [WebNovelModels.kt:73-90](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelModels.kt#L73-L90) — `WebNovelBrowsePage(items, nextPagePath)` và `WebNovelTxtDownload(parts, fileName)`; `WebNovelSource.browse` nhận `pagePath`, `txtDownload` mặc định `null` ([WebNovelModels.kt:131-145](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelModels.kt#L131-L145)). `WebNovelHttp.getFileBytes` tải file TXT lớn kèm Referer và từ chối `Content-Type` HTML/XML/archive ([WebNovelHttp.kt:135-170](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelHttp.kt#L135-L170), [WebNovelHttp.kt:311-315](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelHttp.kt#L311-L315)).
- [MoxhiTokenizer.kt:12-15](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiTokenizer.kt#L12-L15) — interface `OnnxSeq2SeqTokenizer` dùng chung cho BPE (`MoxhiTokenizer`) và Unigram ([UnigramTokenizer.kt:17-24](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myenmt/UnigramTokenizer.kt#L17-L24)).
- [EnMtModelFiles.kt:10-57](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myenmt/EnMtModelFiles.kt#L10-L57) — mô hình OPUS-MT đã ghim revision/SHA-256 (`ZH_EN` `decoder_model_fp16.onnx` ~177 MB, `VI_EN` ~159 MB, `lengthPenalty = 1.0f`, `gen = 3`) và `approxSizeMb` làm tròn half-up.
- [ChineseClauseSplitter.kt:13-57](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myenmt/ChineseClauseSplitter.kt#L13-L57) — tách câu tiếng Trung dài hơn 24 ký tự theo dấu `，`/`；` (giữ nguyên ngoặc thoại ngoài và dấu phẩy trong số) rồi ghép lại sau khi dịch.
- [SourceScriptGuard.kt:9-109](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mymoxhimt/SourceScriptGuard.kt#L9-L109) — kiểm tra hệ chữ theo ngôn ngữ nguồn chọn thủ công để giữ nguyên văn câu sai ngôn ngữ; nhánh `vi` đếm từ Latin nguyên vẹn (kể cả dấu Latin-1/NFD), chấp nhận câu tiếng Việt chỉ dùng dấu Latin-1 đủ mật độ và câu tiếng Việt xen chú thích ngắn chữ Hán, vẫn chặn tiếng Anh lẫn từ mượn (`café`/`résumé`) và câu Trung.
- [MoxhiBeamSearch.kt:62-99](../../../fork-core/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiBeamSearch.kt#L62-L99) — `expand()` xếp hạng toàn cục trên mọi nhánh và chỉ nhận `eos` trong top `beamWidth`; `best()` nhận `lengthPenalty` (mặc định `0.6f`, OPUS-MT truyền `1.0f`).

## Ranh giới và luồng

- Phụ thuộc tối giản: jsoup, RE2J, OkHttp, coroutines core, Room runtime chỉ cho annotation entity ([fork-core/build.gradle.kts:45-58](../../../fork-core/build.gradle.kts#L45-L58)); UI/context/Compose ở lại lớp `:app` ([fork-features.md](fork-features.md)).
- Cùng package Kotlin với phía `:app` (`com.chmouel.liseur.myqt`, `.mytextfix`...): một tính năng tách hai nửa thuần/Android nhưng chung package, module `:app` phụ thuộc qua Gradle ([app/build.gradle.kts:257-258](../../../app/build.gradle.kts#L257-L258)).
- Build type `dev`/`devOptimized` được khai khớp với app để `assemblePlayDev` resolve ([fork-core/build.gradle.kts:22-31](../../../fork-core/build.gradle.kts#L22-L31)); minSdk/compileSdk khớp app ([fork-core/build.gradle.kts:18-20](../../../fork-core/build.gradle.kts#L18-L20)).
- Dữ liệu từ điển QT đóng gói bằng script ở thư mục `QT Translator/` gốc repo; engine đọc dữ liệu đã đóng gói qua `QtDictionarySource` ([QtEngine.kt:22-35](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L22-L35)).

## Quy ước riêng

- Giữ engine thuần: không import Android UI, không giữ Context; mảnh cần asset tách qua interface nguồn dữ liệu.
- Test của module nằm ở `fork-core/src/test/` (JUnit, MockWebServer cho nguồn mạng) — chạy cùng lệnh test của app ([build-tooling.md](build-tooling.md)).
- Thêm engine mới: đặt ở đây trước, lớp Android bọc sau ở fork-features; sửa code gốc không nằm trong phạm vi module này.

## Khi nào cần đụng module này

- Thuật toán fork mới (biến đổi chữ, tách chương, khớp nguồn): viết ở đây trước để test JVM độc lập.
- Cần thêm thư viện ngoài: xét kỹ whitelist FOSS của repo và khai trong catalog dùng chung,
  không tự thêm repository lạ vào file build của module.
- Đổi dữ liệu từ điển QT: đóng gói lại bằng script trong `QT Translator/` rồi engine đọc qua
  `QtDictionarySource` ([QtEngine.kt:22-35](../../../fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt#L22-L35)).
- Sửa phần cần Android (UI, Context, Room): sang nửa `:app` ở [fork-features.md](fork-features.md).

- Sửa nguồn truyện mạng có tải trang: giữ engine thuần không phụ thuộc Android; phần HTTP/throttle đặt cùng module
  này khi thuần, còn UI tải xuống ở [fork-features.md](fork-features.md).
- Kiểm chứng nhanh: chạy test của module này cùng lệnh test chuẩn ở [build-tooling.md](build-tooling.md).

## Module liên quan

- [fork-features.md](fork-features.md), [build-tooling.md](build-tooling.md)
