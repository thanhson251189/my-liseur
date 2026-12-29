# Dịch thuật

Dịch đoạn đã chọn, dịch cả trang theo câu và dịch cả cuốn trong nền, qua hệ thống translator của máy, server OpenAI-compatible người dùng tự thêm, hoặc Gemini ở bản Play.

## File chính

- [TranslateFeature.kt:12-29](../../../app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L12-L29) — mặt hướng reader: không dịch cho tới khi người dùng chọn service; `None` không bao giờ khả dụng.
- [TranslationService.kt:22-48](../../../app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L22-L48) — interface một cách dịch: device, Gemini hoặc server; chưa gọi `translate` thì không gửi gì đi.
- [DeviceTranslationService.kt:81-93](../../../app/src/main/kotlin/com/chmouel/liseur/translate/DeviceTranslationService.kt#L81-L93) — translator hệ thống Android 12+, không rời máy, cặp ngôn ngữ có thể cần tải trước.
- [ServerTranslationService.kt:47-55](../../../app/src/main/kotlin/com/chmouel/liseur/translate/ServerTranslationService.kt#L47-L55) — impl gọi server OpenAI-compatible đã cấu hình.
- [PageTranslation.kt:223-249](../../../app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L223-L249) — lớp dịch trang fork: cờ song ngữ/in nghiêng lời thoại cho `PageSwap`, `backfillSkipped` lấp câu bị nhảy cóc (`translateSkipped` dùng `failureScope ?: return` và kiểm `if (stopped) return` sau `behind()`) và `forkPaused`/`setForkPaused` ([PageTranslation.kt:378-381](../../../app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslation.kt#L378-L381)) để Focus Reading tạm dừng lượt dịch trang.

## Ranh giới và luồng

- Factory `ServiceTranslate` gom các service khả dụng rồi bọc thành `TranslateFeature` cho reader; service fork (Moxhi, QT, OPUS-MT, `ForkDisplayOptions` cho ML Kit bản Play) được nhận diện tại đây để lấy cờ song ngữ/in nghiêng hội thoại ([ServiceTranslate.kt:394-405](../../../app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L394-L405)).
- Chọn cặp ngôn ngữ thủ công từ `⋮ → Dịch` mở `PageTranslationStartSheet` ([PageTranslationSheet.kt:273-471](../../../app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationSheet.kt#L273-L471)); `stage` hủy `stageJob` trước khi đổi dịch vụ, kiểm tra `ensureActive()` sau `defaultTargetFor` và đọc lại `staged` mới nhất để không ghi đè lựa chọn vừa sửa lúc chờ; `LaunchedEffect(reseed)` sau khi đóng Cài đặt cũng hủy `stageJob` và cập nhật đích qua `reseedTargetAction` khi dịch vụ hoặc ngôn ngữ đích trong Cài đặt thay đổi.
- Thanh dịch trang nổi `PageTranslationBar` tách nút hành động lỗi (`action`) xuống hàng riêng căn phải dưới câu thông báo lỗi để nhãn dài không bóp hẹp chữ ([PageTranslationBar.kt:128-186](../../../app/src/main/kotlin/com/chmouel/liseur/translate/PageTranslationBar.kt#L128-L186)).
- Bản dịch trang được cache trong DB riêng `TranslationCacheDatabase`, mở lazy trong container và được sweep khi sách rời thư viện ([AppContainer.kt:245-269](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L245-L269)).
- Xoá bản dịch của một sách phải xoá cả phía tài khoản khi có peer và dừng job cả cuốn nền ([AppContainer.kt:278-293](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L278-L293)).
- Cả cuốn chạy bằng `WholeBookTranslationService` nền và được resume khi app lên foreground ([AppContainer.kt:308-315](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L308-L315)).

## Quy ước riêng

- Dịch là opt-in: dù máy có translator hệ thống chạy sẵn, feature vẫn `ready = false` cho tới khi người dùng chọn ([TranslateFeature.kt:24-29](../../../app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L24-L29)).
- Impl độc quyền (Gemini, ML Kit) chỉ nằm ở `app/src/play/` theo flavor ([flavors.md](flavors.md)); bản foss chỉ có device/server/fork engine.
- Engine dịch của fork (Moxhi ONNX, QT, OPUS-MT) là `TranslationService` nên cài vào đúng đường này ([fork-features.md](fork-features.md)) thay vì đường riêng trong reader.

## Khi nào cần đụng module này

- Thêm một cách dịch mới: implement `TranslationService` (đủ `configured`/`translate`/nhãn nguồn,
  [TranslationService.kt:38-48](../../../app/src/main/kotlin/com/chmouel/liseur/translate/TranslationService.kt#L38-L48))
  rồi cho `ServiceTranslate` nhận diện khi cần cờ riêng như song ngữ.
- Sửa dịch cả trang: luồng qua `openPage` trả `SentenceTranslator` theo câu ([TranslateFeature.kt:72-80](../../../app/src/main/kotlin/com/chmouel/liseur/translate/TranslateFeature.kt#L72-L80)),
  tiến độ và Stop nằm ở `PageBar` cùng interface.
- Sửa xoá/dọn bản dịch: đi qua đường xoá của container ở trên, kèm xoá phía tài khoản nếu có peer.
- Sửa engine fork: sang [fork-features.md](fork-features.md) (Moxhi/QT/OPUS-MT) và [fork-core.md](fork-core.md) phần thuần.

- Sửa chọn ngôn ngữ đích/mặc định theo sách: quyết định nằm ở `pageLanguages` của feature,
  không tự suy trong UI reader.
- Sửa dịch nền cả cuốn: dừng/resume qua container ([AppContainer.kt:308-315](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L308-L315)).

## Module liên quan

- [reader.md](reader.md), [companion.md](companion.md), [fork-features.md](fork-features.md), [flavors.md](flavors.md)
