# Tính năng fork trong :app

Lớp Android/UI của fork nằm trong `:app`: truyện mạng, dịch trước cả cuốn nền, MoxhiMT/OPUS-MT ONNX trên máy, QT, sửa chữ/làm sạch, màu song ngữ, tốc độ đọc và tự cập nhật. Engine thuần nằm ở [fork-core.md](fork-core.md).

## File chính

- [WebNovelFeature.kt:9-24](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L9-L24) — hook mở sách: chỉ bọc sách trong `files/mywebnovel/` có trong `mywebnovel.db`; sách thường trả `null` ngay (không kiểm cờ bật/tắt — sách web chỉ tồn tại khi người dùng mở/tải truyện mạng).
- [WebNovelTxtExport.kt:51-64](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelTxtExport.kt#L51-L64) — tải bản TXT từ nguồn (`sudugu520`/`txt520`), chặn HTML/archive theo `Content-Type` và magic bytes ([WebNovelTxtExport.kt:125-145](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelTxtExport.kt#L125-L145)), lưu UTF-8 vào thư mục Tải về rồi dựng EPUB trên kệ qua engine `myimport`; state/job có khóa nằm ở `WebNovel.txtExports` ([WebNovel.kt:57-62](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovel.kt#L57-L62)).
- [WebNovelScreen.kt:1214-1333](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelScreen.kt#L1214-L1333) — duyệt nguồn tự gọi `loadMore()` khi cuộn gần cuối; dạng danh sách/lưới dùng chung preference `gridView` cho tìm kiếm, duyệt nguồn, Nhật ký và Đã lưu ([WebNovelPreferences.kt:83-84](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelPreferences.kt#L83-L84)).
- [ChapterTitleTranslation.kt:52-227](../../../app/src/main/kotlin/com/chmouel/liseur/mychaptertitles/ChapterTitleTranslation.kt#L52-L227) — dịch tên chương trong **Chuyển đến**/**Mục lục** theo dòng đang xem, giữ mã nguồn gốc ngoài `{zh, ja, en, vi}` qua `sourceTagOverride`, áp `TextFix`, dùng `WebNovelDisplayTranslator` (QT → MoxhiMT → ML Kit) + cache, công tắc lưu `SharedPreferences("mychaptertitles")`; hook ở [GoToSheet.kt:181-306](../../../app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GoToSheet.kt#L181-L306) và [ContentsScreen.kt:164-170](../../../app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ContentsScreen.kt#L164-L170); chỉ QT được dịch nền khi tìm kiếm.
- [TextFixFeature.kt:27-48](../../../app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L27-L48) — `wrap` bọc container khi mở sách: áp luật từ và bóc rác lặp, file sách gốc không bị chạm.
- [BilingualColors.kt:24-34](../../../app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt#L24-L34) — tuỳ chọn màu cho phần gốc/bản dịch trong chế độ song ngữ.
- [MyUpdateController.kt:68-80](../../../app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L68-L80) — controller tự cập nhật fork (phân loại lỗi CHECK/DOWNLOAD/VERIFY/INSTALL ở [MyUpdateController.kt:54-67](../../../app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L54-L67)).
- `myenmt/` — dịch Trung/Việt → Anh ngoại tuyến qua `EnMtTranslationService` ([EnMtTranslationService.kt:1-45](../../../app/src/main/kotlin/com/chmouel/liseur/myenmt/EnMtTranslationService.kt#L1-L45)), dùng lại `MoxhiOnnxTranslator` (truyền `lengthPenalty = pair.lengthPenalty` ở [MoxhiOnnxTranslator.kt:64-66](../../../app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiOnnxTranslator.kt#L64-L66)) và `MoxhiModelStore` (tự dọn file decoder cũ sau khi swap ở [MoxhiModelStore.kt:255-257](../../../app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiModelStore.kt#L255-L257)), kèm công tắc tách câu dài tiếng Trung ([EnMtPreferences.kt:54-61](../../../app/src/main/kotlin/com/chmouel/liseur/myenmt/EnMtPreferences.kt#L54-L61)) và giao diện cài đặt `EnMtSettingsRows.kt`.
- `mymlkit/` — `ForkDisplayOptions` và `MlKitForkPreferences` trung lập flavor ([MlKitForkPreferences.kt:14-80](../../../app/src/main/kotlin/com/chmouel/liseur/mymlkit/MlKitForkPreferences.kt#L14-L80)): 4 công tắc `bilingual`, `italicDialogue`, `polish`, `scriptGuard` đều mặc định tắt (hai công tắc sau tăng `modelRevision` vào `model()` cache và pre-translate). Helper snapshot gom tại [MoxhiReaderHooks.kt:90-115](../../../app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/MoxhiReaderHooks.kt#L90-L115) để giảm bytecode `ReaderScreen.kt`. Thêm thuật ngữ ML Kit chọn rõ mã gói nguồn/đích từ gói đã tải qua `learnTerm(source, wanted, fromCode, toCode)`, không đoán theo ký tự hay đích toàn cục.

## Ranh giới và luồng

- Quy tắc bao trùm: feature mới viết hộp riêng bật/tắt được, sửa code gốc ít nhất có thể; bảng chỗ nối và trạng thái nằm ở `MY_CHANGES.md` gốc repo ([MY_CHANGES.md:9-14](../../../MY_CHANGES.md#L9-L14)).
- Nối vào reader qua hook một lần gọi: `ReaderViewModel` gọi `WebNovelFeature`/TextFix khi mở publication; logic và state gom trong file hook của từng feature, không phình inline trong `ReaderScreen` ([reader.md](reader.md)).
- Dịch fork cài như `TranslationService` dùng chung: `ServiceTranslate` nhận diện Moxhi/QT/OPUS-MT để bật cờ song ngữ ([ServiceTranslate.kt:394-402](../../../app/src/main/kotlin/com/chmouel/liseur/translate/ServiceTranslate.kt#L394-L402)); ONNX runtime là dependency fork-only trong app ([app/build.gradle.kts:320-321](../../../app/build.gradle.kts#L320-L321)).
- Dịch trước (`mypretranslate/`) chạy nền, chốt `chapterIdentity` và kiểm lại `onDeviceOnly` để đổi dịch vụ giữa chừng không âm thầm gửi sách lên cloud; dùng chung cache fallback theo phiên với reader qua container ([AppContainer.kt:440-453](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L440-L453)).
- `WebNovelDownloader` có `pauseAndWait`/`pauseAllAndWait`/`clearStatusAndWait` để xóa cache/sách không race với chương đang tải; `DisplayTranslateSnapshot` theo dõi thêm `enMtModelRevision`, `mlKitModelRevision`, `appModelFingerprint` và `sourceTagOverride`.
- `MoxhiTranslationService` và `EnMtTranslationService` chuẩn hóa thuật ngữ Phồn→Giản khi học/dịch; cả hai cache SHA encoder và kiểm `targets()` trên `Dispatchers.IO`.

## Quy ước riêng

- Mọi điểm nối vào code gốc có comment `Fork hook (MY_CHANGES.md)`; khi merge upstream phải rà bảng chỗ nối trong `MY_CHANGES.md`.
- Các route fork (`TextFix`, `WebNovel`, `MyImport`) khai trong sealed route dùng chung ([Routes.kt:44-49](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L44-L49)).
- DB riêng cho module lớn (web novel, textfix) với schema export; xoá sách phải dọn theo sách ở `BookRemoval` (đã nối TextFix/PreTranslate tại [AppContainer.kt:234-240](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L234-L240)).
- Chuỗi UI mới thêm đủ các bản dịch values (10 gốc + `values-vi`) theo ghi chú trong `MY_CHANGES.md`.

## Khi nào cần đụng module này

- Thêm tính năng fork mới: làm đủ ba bước gồm code trong hộp riêng, file chi tiết `docs/fork/<tên>.md`
  và một dòng vào `MY_CHANGES.md` ([MY_CHANGES.md:35-41](../../../MY_CHANGES.md#L35-L41)).
- Thêm nguồn truyện mạng: phải kiểm tra truyện dài có phân trang mục lục/chương con và khử trùng theo
  đường dẫn chương ([MY_CHANGES.md:77-81](../../../MY_CHANGES.md#L77-L81)).
- Sửa hook reader: giữ nguyên tắc mỗi feature một lời gọi, logic gom ở file hook riêng của feature đó.
- Gỡ một feature: tắt hook của nó trước, app phải trở về hành vi gốc mà không cần đụng code gốc thêm.

- Sửa tính năng tự cập nhật: controller phân loại lỗi riêng cho từng khâu kiểm tra/tải/xác minh/cài đặt
  ở [MyUpdateController.kt:54-67](../../../app/src/main/kotlin/com/chmouel/liseur/myupdate/MyUpdateController.kt#L54-L67).
- Đổi tốc độ đọc fork: hook `mytts/` riêng, không đổi mặc định tốc độ của engine đọc to gốc.

## Module liên quan

- [fork-core.md](fork-core.md), [reader.md](reader.md), [translate.md](translate.md), [app-shell.md](app-shell.md)
