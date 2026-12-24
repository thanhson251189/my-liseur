# textfix — Sửa từ & Dọn rác

> **20/12/2026**: engine thuần (`TextFixEngine`, `JunkDetect`, `TextFixHtml`, `TextFixTransfer`) + entity `TextFixRule` (tách khỏi `TextFixData.kt`) và 4 test (`JunkDetectTest`, `TextFixEngineTest`, `TextFixHtmlTest`, `TextFixTransferTest`) đã chuyển sang module `:fork-core` (`docs/fork/fork-core.md`); `TextFixData.kt` (DAO/DB Room), `TextFixStore`, `TextFixFeature`, `TextFixContainer`, `TextFixPreferences`, UI vẫn ở `:app`. Test engine: `./gradlew :fork-core:testDebugUnitTest --tests "com.chmouel.liseur.mytextfix.*"`.

## Tên tính năng — trạng thái (đã nối, đã xác nhận trên máy thật 12/2026)

- **Mục đích**: hai việc đọc truyện mạng gây khó chịu:
  1. **Sửa từ** — gặp từ/câu dịch hoặc chữ trong sách không vừa ý, bôi đen,
     gõ lại đúng ý mình; lần sau những chữ đó xuất hiện (kể cả trong bản
     dịch) tự hiện theo ý đã sửa.
  2. **Xóa rác** — dọn mấy đoạn quảng cáo lặp lại ở mọi chương và mấy
     chương trùng tên chép lại nhau (bằng chứng thường gặp của EPUB quét
     từ web: cùng một tên chương lặp liên tục).
  Quy tắc do người đọc tạo, áp dụng lúc hiển thị; **file EPUB gốc không
  bao giờ bị sửa**.
  Từ 12/2026 quy tắc còn nhận **regex**, có **xem trước** ngay trong hộp
  thoại và **nhập/xuất** cả bộ luật dạng JSON.

- **Cách chạy**:

  ```
  Mở sách (ReaderViewModel.onCreatePublication / WholeBookPublication)
    ├─ TextFixFeature.wrap(container …)      → TextFixContainer: mỗi trang HTML
    │    quét text-node, thay theo quy tắc + bỏ đoạn quảng cáo lặp
    │    + bỏ dòng tiêu đề chương lặp lại trong trang + sửa tag <p> lồng hỏng
    │    (hộp "This page contains the following errors" của WebView biến mất)
    └─ TextFixFeature.cleanManifest(…)       → mục lục/spine: chương trùng tên
         nội dung giống hệt → ẩn khỏi mục lục VÀ bỏ khỏi readingOrder
         trùng tên nhưng chữ khác (converter cắt chương) → chỉ ẩn khỏi mục lục,
         vẫn đọc đủ từng mảnh

  Dịch trang (SentenceTranslations)
    └─ tham số correct: giữ bản thô trong cả cache lẫn accepted dùng chung
       với đọc to; áp quy tắc từ lúc đọc ra (resolve / resolveForPage /
       acceptedFor) để thêm/sửa quy tắc áp dụng lại ngay cả khi đang nghe
  Khung dịch đoạn (TranslationSheet) & hiển thị truyện web (WebNovelDisplayTranslator)
    └─ áp TextFix khi hiển thị (vẫn giữ bản dịch thô trong DB cache)
  ```

  Quy tắc lưu Room DB riêng `mytextfix.db` (không đụng `LiseurDatabase`);
  công tắc ở `SharedPreferences` riêng `mytextfix`.

- **File mới** (tất cả trong `app/src/main/kotlin/com/chmouel/liseur/mytextfix/`):

  | File | Việc |
  |---|---|
  | `TextFixData.kt` | entity `TextFixRule` + DAO + DB Room riêng `mytextfix.db` |
  | `TextFixStore.kt` | kho dùng chung một tiến trình (`TextFix.get`): rules flow, revision, CRUD, `correctTranslation` |
  | `TextFixPreferences.kt` | 4 công tắc: sửa chữ sách gốc / sửa bản dịch / dọn rác / bỏ qua chương copy |
  | `TextFixEngine.kt` | so khớp thuần JVM: chuẩn hóa NFC, bỏ dấu cách song ngữ (`\u2003`) / khoảng trắng ẩn, không phân biệt hoa thường, quy tắc dài thắng trước, ưu tiên quy tắc riêng sách hơn toàn cục, replace rỗng = xóa |
  | `TextFixHtml.kt` | quét HTML giữ nguyên tag/script/style/comments, escape `&`/`<`/`>` ở chữ thay thế, phẳng thẻ `<p><p>` trước khi xóa block quảng cáo |
  | `TextFixContainer.kt` | `Container<Resource>` bọc trang HTML (khuôn `MoxhiSimplifiedContainer`) |
  | `JunkDetect.kt` | thuần: chuẩn hóa, chữ ký đoạn lặp (≥3 chương và ≥½ mẫu, dài ≥12 ký tự), ghép đôi chương trùng tên, bỏ `<p>` rác, bỏ dòng tiêu đề lặp ở đầu chương và đoạn lặp liền kề đủ dài (giữ lời thoại ngắn & dấu phân cảnh), sửa tag `<p>` lồng nhiều lớp |
  | `TextFixFeature.kt` | điểm gọi cho 2 chỗ mở sách: `wrap` (lấy mẫu 16 chương rải đều tìm chữ ký rác) + `cleanManifest` (lọc TOC/spine, cache digest = cỡ file + 8KB đầu, chặn nhóm >150) |
  | `TextFixTransfer.kt` | JSON nhập/xuất bộ luật: `encode`, `decode` (giới hạn 2.000 luật, 4.000 ký tự find, 20.000 replace, 5 MiB file đọc ở màn hình), `merge` (khóa theo phạm vi + find, regex phân biệt với literal) |
  | `TextFixRuleDialog.kt` | hộp thoại từ nút "Sửa từ": ô Tìm điền sẵn chữ bôi đen, ô Thay bằng để trống kèm gợi ý "để trống để xóa", giữ input qua xoay màn hình, chọn phạm vi, nút "Xóa từ" tách riêng khỏi nút "Hủy" và gợi ý lý do khóa nút Lưu |
  | `TextFixManagerScreen.kt` | màn Quản lý trong Cài đặt: 4 công tắc + danh sách quy tắc (bật/tắt, sửa, xóa, thêm tay) |

  Test: `app/src/test/.../mytextfix/` — `TextFixEngineTest`,
  `TextFixHtmlTest`, `JunkDetectTest`, `TextFixFeatureTest` (Robolectric),
  `TextFixTransferTest` (55 test).

- **Luồng dùng**: bôi đen trong trang (kể cả trang đã dịch) → nút **"Sửa từ"**
  trên thanh công cụ chọn văn bản → ô "Tìm" và ô "Thay bằng" đều điền sẵn chữ
  bôi đen (xóa nhanh bằng nút × trên ô Thay bằng, gõ chữ mới hoặc để trống rồi
  **Lưu**) → **Xóa từ** để xóa hẳn. Nút Lưu khóa kèm lý do khi nội dung thay thế
  trùng chữ cần tìm. Chọn phạm vi
  "Mọi sách" / "Sách này". Quản lý ở Cài đặt → "Sửa từ & dọn rác".
  Đổi quy tắc/công tắc: bản dịch đang chạy tự làm lại ngay (điểm nối
  revision trong `ReaderScreen`); chữ sách gốc áp dụng từ lần mở sách kế
  tiếp (container chốt snapshot quy tắc lúc mở, giống công tắc giản thể
  Moxhi).

- **Chỗ nối trong code gốc** (đều có comment `Fork hook`; khớp bảng
  MY_CHANGES.md):

  | File | Chỗ nối |
  |---|---|
  | `reader/ReaderViewModel.kt` | tham số ctor `textFix` (mặc định null cho test); 2 dòng trong `onCreatePublication` (wrap nhận `webNovelContainer`, `cleanManifest` nhận `rawForManifest`); 1 dòng gắn trong factory |
  | `translate/WholeBookPublication.kt` | 1 `private val textFix`; `wrap` (dùng `bookUrl` + `webNovelContainer`) + `cleanManifest` (dùng `rawForManifest`) trong `onCreatePublication` |
  | `AppContainer.kt` | dọn rule riêng sách trong `BookRemoval.onBooksForgotten` (`TextFix.get(context).deleteBook`) |
  | `translate/SentenceTranslations.kt` | tham số `correct` (mặc định nguyên văn); giữ nguyên bản thô trong cache và `accepted`, chỉ áp `applyCorrection` khi trả về cho trang/giọng đọc |
  | `translate/TranslationSheet.kt` | áp `TextFix.correctTranslation` lên `Outcome.Done` theo `revision` để dịch đoạn chọn cũng theo quy tắc từ |
  | `reader/annotations/SelectionPopup.kt` | trường `onFixText` + 1 nút cuối hàng ActionButtons |
  | `reader/ReaderScreen.kt` | state `fixSelection`; truyền `correct` khi dựng `SentenceTranslations`; LaunchedEffect revision chạy lại `changeTranslation`; cung cấp `onFixText`; render dialog |
  | `ui/navigation/Routes.kt` | route `TextFix` (4 dòng nhỏ) |
  | `MainActivity.kt` | `onOpenTextFix` + nhánh render route |
  | `ui/settings/SettingsScreen.kt` | tham số `onOpenTextFix` + 1 `ConnectionRow` |
  | 10 file `res/values*/strings.xml` | chuỗi `textfix_*` (22; kèm thư mục mới `values-vi`) |
  | `app/build.gradle.kts` | khối `lint { disable += "MissingTranslation" }` — `values-vi` chỉ dịch chuỗi của fork, không dịch hết kho chuỗi gốc |

- **Đã kiểm tra** (12/2026, máy dev Windows):
  - `testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `--tests com.chmouel.liseur.mytextfix.*` → pass 100% (kể cả sau đợt vá `v0.38.0-fork.2`).
  - `lintPlayDebug` → 0 lỗi; build & kiểm tra chữ ký `assemblePlayRelease` + `assembleFossRelease` thành công (`v0.38.0-fork.2`, `v0.38.0-fork.3`, `v0.38.0-fork.5`).
  - **Đợt `v0.38.0-fork.5` (15/12/2026)**: thêm `writeMutex` tuần tự hóa `TextFixStore.add()` tránh chèn rule trùng khi bấm lưu nhanh; pass `testPlayDebugUnitTest` + `testFossDebugUnitTest`, `lintPlayDebug` + `lintFossDebug`, `assemblePlayRelease` + `assembleFossRelease` + `apksigner`.
  - `testPlayDebugUnitTest` toàn sàn: các suite liên quan chỗ nối đều xanh
    (`SentenceTranslationsTest` 18, `PageTranslationTest` 31, `RoutesTest` 21,
    `WholeBookPublicationTest` 2, tts `TranslatedSpeech`/`ReadAloudPlayback`).
    224 test khác đỏ vì **lỗi môi trường Windows có sẵn** (Robolectric sqlite
    từ chối đường dẫn temp Windows; `SegmentedChoiceRowTest` dò đường dẫn
    POSIX) — đã đối chứng bằng baseline `git stash`: đỏ y hệt khi không có
    thay đổi này.
  - `compilePlayDebugKotlin`, `compileFossDebugKotlin`: pass.
  - `lintPlayDebug`: 0 lỗi; `assemblePlayDebug`: build được APK.
  - **Đã xác nhận trên máy thật** (Galaxy S21, Android 15, build `.dev`):
    mở sách Việt → giữ từ → "Sửa từ" (nút hiện cuối thanh hành động, kéo
    thanh sang trái để thấy) → dialog điền sẵn chữ bôi đen ở cả hai ô →
    sửa "rồi"→"xong" phạm vi Mọi sách → Save → tắt/mở lại app →
    trang hiện `"Đến xong sao?"`. Quy tắc XÓA: bôi đen cả dòng
    "Nguồn: truyenyy.pro" (kéo handle phủ hết dòng) → "Xóa sạch" → mở lại
    sách → dòng quảng cáo biến mất. Sách dịch Trung→Việt (诡舍 qua
    txt2epub): mỗi chương lặp tiêu đề 3 lần + tag `<p><p>` hỏng — bật dọn
    rác rồi mở lại → trang chỉ còn 1 dòng tiêu đề, **hộp lỗi XML của
    WebView mất hẳn**, bản dịch cũng không dịch hai dòng tiêu đề dư.
    Sách không rác (`Thời Gian Chi Chủ`, 1939 mục TOC duy nhất) → TOC giữ
    nguyên, không ẩn nhầm. Màn Quản lý trong Cài đặt → Reading hiển thị
    đúng 4 công tắc tiếng Việt. Lưu ý khi test: sửa race seed rules bằng
    `TextFixStore.awaitLoaded()`; kéo handle/scroll bar phải làm TRƯỚC khi
    mở dialog vì ESC đóng luôn dialog.
  - **Chưa kiểm tra trên máy thật**: luồng bản dịch (cần tải mô hình
    MoxhiMT + sách Trung), tự động dọn quảng cáo lặp và chương trùng tên
    trên sách rác thật.

- **Cách gỡ bỏ**: xóa thư mục `mytextfix` (main + test + assets không có gì),
  `values-vi`, `app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/`,
  khối `lint` trong `app/build.gradle.kts`, các khối `Fork hook (MY_CHANGES.md): word…`, các
  dòng `textfix_`, route `TextFix`. App về đúng như bản gốc.

- **Lưu ý / giới hạn đã biết**:
  - Quy tắc khớp chuỗi con không phân biệt hoa thường và có **ánh xạ entity HTML** (`decodeEntitiesMapped`): quy tắc như `"Tom & Jerry"` khớp được với `Tom &amp; Jerry`, đồng thời giữ nguyên mọi entity gốc không nằm trong vùng khớp (như `&nbsp;`, `&amp;`).
  - Quy tắc khớp trong từng text-node; một từ bị tag chẽ đôi (rất hiếm vì
    converter thường để câu nguyên khối) nằm ngoài phạm vi.
  - Sửa chữ sách gốc làm **dịch chuyển nhẹ bookmark/highlight** cũ nằm quanh
    chỗ sửa (Readium định vị theo text). Trang mới mở tính lại locator từ
    bytes đã sửa nên vị trí đọc mới luôn đúng.
  - `bookUrl` của quy tắc theo sách lấy từ identifier phía reader (`bookId`);
    `WholeBookPublication` đã truyền `bookUrl` thay vì URI file cục bộ để quy tắc
    riêng-sách áp được ở cả dịch cả cuốn. Khi xóa sách khỏi thư viện, `AppContainer`
    tự xóa luôn rule riêng sách đó qua `TextFix.deleteBook`.
  - Truyện mạng `WebNovelContainer` được bỏ qua khỏi `cleanManifest` và không đọc
    các chương chưa cache khi lấy mẫu quảng cáo.
  - Chữ ký rác phát hiện từ 16 chương rải đều; quảng cáo chỉ xuất hiện ở
    một số chương khác mẫu thì không bắt được — người dùng tự bôi đen "Xóa sạch".
  - Chương bị ẩn khỏi readingOrder: chỉ so trùng theo từng cấp anh/em (sibling level)
    để không xóa nhầm sách ghép nhiều quyển (omnibus); nếu đang đọc dở trong chương
    bị ẩn, app rơi về vị trí kế tiếp theo cơ chế `resumeTarget` của Readium/Liseur.
  - Module thuần Kotlin + Room + Compose, không gọi mạng, không Gemini/ML
    Kit → `foss` an toàn; `mytextfix.db` nằm ngoài backup/sync (không thuộc
    `liseur.db`, không đụng `RemoteAccountRepository`).
  - Lưu quy tắc khi **đang nghe đọc bản dịch** qua instance SentenceTranslations
    chung: câu đã chấp nhận trong phiên giữ nguyên chữ cũ; câu mới đọc tới
    hoặc mở lại sách sẽ theo quy tắc mới.
  - `values-vi` là thư mục mới của fork (app gốc không có tiếng Việt); khi
    merge repo gốc chỉ việc giữ nguyên thư mục này.

- **Bug đã phát hiện và cách sửa (12/2026)**:

  | Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
  |---|---|---|
  | Ký tự `&`, `<`, `>` trong chữ thay thế làm vỡ trắng trang XHTML (lỗi XML đỏ) | `fixHtml` chép thẳng chuỗi `hit.replace` vào nội dung XHTML | Thêm `formatReplacement` vào `TextFixEngine.apply` và truyền `escapeXmlText` trong `TextFixHtml` (chỉ escape phần thay thế, giữ nguyên entity gốc) (`TextFixEngine.kt`, `TextFixHtml.kt`, `TextFixHtmlTest.kt`) |
  | Quảng cáo trong thẻ `<p><p>` lồng nhau làm vỡ trang & chỉ phẳng được 2 lớp | `stripBlocks` chạy trước `repairParagraphs`, nhánh xóa text-node chạy trước để sót `<p></p>`, `NESTED_CLOSE` chỉ gộp 2 `</p>` | Chạy `repairParagraphs` trước `stripBlocks`, không xóa sớm text-node nằm trực tiếp trước `</p>`, đổi `NESTED_CLOSE` thành `</p>(?:\s*</p>)+` lặp đến sạch (`TextFixHtml.kt`, `JunkDetect.kt`, `JunkDetectTest.kt`) |
  | Dọn lặp xóa nhầm lời thoại ngắn (`"Không."`), dấu phân cảnh (`"* * *"`) và câu giữa chương trùng tên chương | `stripRepeats` xóa mọi đoạn giống block đầu tiên hoặc giống đoạn liền trước không giới hạn độ dài/vị trí | Chỉ lấy block đầu có chữ/số làm tiêu đề, chỉ xóa lặp tiêu đề trong 4 block đầu, và chỉ xóa lặp liền kề khi dài ≥ 8 ký tự (`JunkDetect.kt`, `JunkDetectTest.kt`) |
  | Quy tắc riêng sách luôn thua quy tắc toàn cục cùng từ khóa | `TextFixEngine.of` sắp xếp theo `.thenBy { it.id }` nên quy tắc toàn cục tạo trước đứng trước | Sắp xếp ưu tiên độ dài `find` → `bookUrl != null` → `updatedAt` → `id` giảm dần (`TextFixEngine.kt`, `TextFixEngineTest.kt`) |
  | Hộp thoại Sửa từ dễ bấm nhầm nút "Xóa sạch" vì nằm ở chỗ nút Hủy & xoay màn hình mất chữ đang gõ | Đặt `save("")` ở `dismissButton` và dùng `remember` | Đổi `dismissButton` thành nút Hủy chuẩn, tách nút "Xóa sạch" màu đỏ vào thân hộp thoại, đổi sang `rememberSaveable` (`TextFixRuleDialog.kt`) |
  | Ẩn chương trùng khỏi Mục lục bỏ sót EPUB có `mediaType = null` và làm mất chương con | `dropLinks` lọc `it.mediaType in HTML` trên TOC và xóa luôn nhánh con khi ẩn mục cha | Tách `dropHiddenLinks`, bỏ điều kiện `mediaType` (tập `hidden` vốn chỉ gồm HTML) và trả về `children` khi mục cha bị ẩn (`TextFixFeature.kt`, `TextFixFeatureTest.kt`) |
  | Dịch cả cuốn bỏ qua quy tắc riêng sách cho sách từ server | Truyền file URI cục bộ thay vì `bookUrl` | Thêm tham số `bookUrl` vào `withPublication` và truyền đúng `bookUrl` từ `withTranslationPublication` (`WholeBookPublication.kt`) |
  | Khoảng trắng thay thế bị trim; ký tự ẩn/entity HTML làm lệch vị trí sửa; `<p/>` self-closing và encoding non-UTF-8 gây lỗi | Dùng chung `normalize` cho `replace`; `decodeEntities` 2 lượt lỗi `&amp;lt;`; không có offset map; `TextFixContainer` ép UTF-8; `BLOCK` khớp `<p/>` | Tách `normalizeRuleInput` vs `normalizeReplaceInput`; thêm khớp ánh xạ offset (zero-width/NBSP/fullwidth/NFD); `decodeEntities`/`decodeEntitiesMapped` 1 lượt an toàn; viết lại từng XML text node giữ entity chưa chạm; sửa regex bỏ `<p/>`; dò BOM/XML/`<meta charset=>` (`TextFixEngine.kt`, `JunkDetect.kt`, `TextFixHtml.kt`, `TextFixContainer.kt`) |
  | Sửa nhầm sách ghép nhiều quyển, chậm CPU, dịch thừa khi bật/tắt công tắc và quên dọn rule khi xóa sách | Nhóm trùng TOC toàn sách không phân cấp; dựng lại `TextFixEngine` mỗi lần đọc; tăng `revision` khi chỉ đổi switch; bỏ sót `WebNovelContainer` | Chỉ nhóm trùng TOC ở từng cấp sibling; giữ `WebNovelContainer` khỏi `cleanManifest` & chương chưa cache khi `sampleJunk`; cache `TextFixEngine` theo `bookUrl`; khử trùng `(find, bookUrl)`; chỉ tăng `revision` khi rule thay đổi; thêm tìm kiếm + `LazyColumn` + Undo Snackbar ở Quản lý, mặc định `"Sách này"` khi đang đọc + chặn `find == replace` ở Dialog, dọn `deleteBook` ở `AppContainer` (`TextFixFeature.kt`, `TextFixStore.kt`, `TextFixManagerScreen.kt`, `TextFixRuleDialog.kt`, `AppContainer.kt`) |
| Bấm lưu quy tắc nhanh 2 lần có thể tạo rule trùng trong `mytextfix.db` (`v0.38.0-fork.5`) | `TextFixStore.add()` đọc danh sách rồi `upsert` trên coroutine không có khóa tuần tự | Thêm `writeMutex.withLock` bao quanh đọc–ghi trong `TextFixStore.add()` (`TextFixStore.kt`) |

- **Bất biến cần giữ (tránh lặp lỗi)**:
  - Luôn escape XML (`&`, `<`, `>`) cho phần chữ thay thế trong `TextFixHtml` bằng ánh xạ entity (`decodeEntitiesMapped`), giữ nguyên mọi entity gốc không nằm trong vùng khớp.
  - Tách `normalizeRuleInput` (dùng cho `find`) khỏi `normalizeReplaceInput` (giữ nguyên khoảng trắng hợp lệ ở `replace`).
  - Trong `fixHtml`: phẳng thẻ `<p><p>` (`repairParagraphs`, hỗ trợ nhiều lớp) **trước** `stripBlocks` và không nhận diện `<p/>` self-closing là thẻ mở block.
  - `stripRepeats`: chỉ xóa lặp tiêu đề trong vài block đầu chương và chỉ xóa lặp liền kề với dòng đủ dài (≥ 8 ký tự) để không mất lời thoại ngắn hay dấu phân cảnh.
  - `TextFixEngine.of`: sắp xếp ưu tiên độ dài từ → quy tắc riêng sách (`bookUrl != null`) → mới hơn (`updatedAt`, `id`), và cache engine theo `bookUrl`.
  - `cleanManifest`: luôn nhận container gốc chưa bọc (`rawForManifest`) để bỏ qua `WebNovelContainer`, chỉ nhóm trùng theo cùng cấp sibling của TOC, và không làm mất `children` trong `dropHiddenLinks`.
  - Chỉ tăng `revision` khi dữ liệu rule thực sự đổi (thêm/sửa/xóa/bật/tắt rule); các công tắc chế độ (`setFixReading`/`setCleanJunk`/`setSkipCopies`) không tăng để `ReaderScreen` khỏi dịch lại thừa. Ngoại lệ: `setFixTranslation` (công tắc "Sửa từ trong bản dịch") chủ động tăng `revision` để trang đang dịch vẽ lại ngay với/không bản sửa — cờ này là hiển thị thuần, bị loại khỏi khoá `preTranslateIdentityKey` nên không làm dịch trước chạy lại.
  - `WholeBookPublication.kt` & `ReaderViewModel.kt`: truyền `webNovelContainer` cho `textFix.wrap` và `bookUrl` (định danh sách) thay vì file URI cục bộ; dọn rule theo sách trong `AppContainer` khi xóa sách.
  - `TextFixRuleDialog`: giữ `rememberSaveable` qua xoay màn hình, mặc định `"This book"` khi đang đọc, chặn lưu khi `find == replace`, tách riêng nút "Xóa sạch", điền sẵn chữ bôi đen vào cả hai ô (21/12/2026), và luôn truyền `fillMaxWidth()` + `weight(1f)` cho hàng phạm vi để chữ font lớn không bị cắt (21/12/2026).

## Bổ sung 12/2026: regex, xem trước, nhập/xuất

- **Regex**: `TextFixRule.regex` (cột `is_regex`, DB `mytextfix.db` lên
  version 2 qua `MIGRATION_1_2` `ALTER TABLE … ADD COLUMN is_regex INTEGER
  NOT NULL DEFAULT 0`; entity khai `defaultValue = "0"` để Room kiểm schema
  khớp). Engine gom match của luật regex và luật thường, tại mỗi vị trí chọn
  match **dài nhất**, hòa thì luật riêng sách → mới hơn → id lớn hơn. Regex
  chạy không phân biệt hoa thường (`(?-i)` để tắt), trên chữ đã chuẩn hóa
  NFC/khoảng trắng như luật thường; replacement hỗ trợ `$1`, `${name}`,
  `\$`. Match rỗng bị bỏ; mỗi luật tối đa 20.000 match, tổng 50.000 ứng viên.
- **Xem trước**: hộp thoại Sửa từ có ô "Văn bản mẫu" (≤20.000 ký tự), chạy
  engine trên `Dispatchers.Default` và hiện số chỗ khớp + kết quả; regex sai
  hiện lỗi và chặn Lưu.
- **Nhập/xuất**: Quản lý có nút Nhập/Xuất, định dạng
  `{"format":"liseur-textfix","version":1,"rules":[{"find","replace","regex","enabled","bookUrl","bookTitle"}]}`
  (chấp nhận cả mảng trần). Nhập gộp theo khóa (regex + phạm vi + find),
  luật cũ giữ id và nhận replace/enabled/bookTitle mới; báo thêm/cập nhật/bỏ qua.
- **Đã kiểm tra**: `testPlayDebugUnitTest`/`testFossDebugUnitTest` cho
  `com.chmouel.liseur.mytextfix.*` pass (Engine 21, Transfer 8, Html 9,
  Junk 16, Feature 1), `RoutesTest` pass, `lintPlayDebug` 0 lỗi,
  `assemblePlayDev` + `assembleFossDebug` thành công.
- **Bất biến thêm**: regex không được chuẩn hóa `find` khi lưu (chỉ trim);
  literal vẫn đi qua `normalizeRuleInput`. Với regex, `find == replace` không
  có nghĩa là vô tác dụng (chuỗi thay thế y nguyên find vẫn có thể là chủ
  đích), nên không được lọc như luật thường. Luật regex không compile được bị
  engine bỏ qua nhưng vẫn hiện trong Quản lý. Mọi chỗ đọc file luật đều giới
  hạn 5 MiB; số luật ≤2.000.
- **Cập nhật UX hộp thoại (18/12/2026)**: `TextFixRuleDialog` khởi tạo `replace`
  rỗng thay vì `cleanedInitial` để nút Lưu bật ngay khi mở từ vùng chọn; thêm
  gợi ý dưới ô Thay bằng, gợi ý lý do khóa Lưu (`textfix_find_required` /
  `textfix_same_find_replace`), đổi nhãn `textfix_remove_it` thành "Xóa từ" ở
  đủ 10 ngôn ngữ; thêm 3 chuỗi `textfix_*` mới vào 10 `strings.xml`.
- **Sửa UX 21/12/2026 (phản hồi máy thật)**: khôi phục khởi tạo ô Thay bằng
  bằng `cleanedInitial` (bản 18/12 để trống làm mất thói quen bản cũ); hàng
  phạm vi "Mọi sách | Sách này" dùng `SegmentedChoiceRow(Modifier.fillMaxWidth())`
  + mỗi `Segment` `Modifier.weight(1f)` — trước đây `SingleChoiceSegmentedButtonRow`
  ép `width(IntrinsicSize.Min)` nên hàng co còn ~nửa chiều ngang, chữ tiếng Việt
  font lớn bị xuống dòng và cắt dòng 2 (Material3 1.5.0); thêm `InfoButton`
  (`ui/settings/SettingsRows.kt` có sẵn) cho "Biểu thức chính quy"
  (`textfix_regex_help`) và công tắc "Sửa chữ trong bản dịch" (`textfix_translation_help`).
  Hộp thoại vẫn chặn lưu khi `find == replace` và có gợi ý dưới.
- **Nhãn & phản hồi sau lưu (21/12/2026)**: đổi `textfix_remove_it` từ "Xóa từ"
  thành **"Xóa chữ khớp"** ở 10 ngôn ngữ (cập nhật câu dẫn `textfix_same_find_replace`)
  vì "Xóa từ" dễ hiểu nhầm là xóa quy tắc/từ vựng hoặc xóa ngay trên trang; sau
  khi lưu (cả nút Lưu lẫn Xóa chữ khớp) `TextFixRuleDialog` hiện **Toast**
  `textfix_rule_saved`: "Đã lưu quy tắc. Bản dịch đổi ngay; chữ trong sách gốc
  đổi từ lần mở sách kế tiếp." — người dùng mới biết quy tắc đã lưu và khi nào
  thấy kết quả (chữ trong sách gốc chỉ đổi khi mở lại sách).
- **Cách gỡ phần bổ sung**: xóa `TextFixTransfer.kt`, `TextFixTransferTest.kt`,
  `app/schemas/...TextFixDatabase/2.json`, trả `version = 1` và bỏ migration,
  xóa các chuỗi `textfix_regex*`/`textfix_preview*`/`textfix_import*`/
  `textfix_export*`/`textfix_transfer*`.

## Kiểm tra sau khi kéo code gốc

1. Dò lại bảng chỗ nối ở MY_CHANGES.md (đặc biệt `SentenceTranslations.translated`
   và `onCreatePublication` hay bị đổi).
2. `gradlew testPlayDebugUnitTest --tests "com.chmouel.liseur.mytextfix.*"`
   (play).
3. Mở một sách EPUB rác thật trên máy: thử bôi đen → Sửa từ → tắt/bật sách;
   kiểm tra mục lục sạch và lật trang nhảy qua chương copy.

## Sửa lỗi rà soát 18/12/2026

- Nhập JSON có nhiều luật trùng khóa trong cùng file chỉ ghi một bản ghi (`writes` theo khóa) (`TextFixTransfer.kt`).
- `update` / `delete` / `setEnabled` / `restore` / `deleteBook` dùng chung `writeMutex` với `add`/`importRules` (`TextFixStore.kt`).
- Xem trước trong hộp thoại sửa từ không hiện kết quả cũ khi đang tính lại (`previewKey`/`previewState`) (`TextFixRuleDialog.kt`).
- `repairParagraphs` lặp tới khi hết thẻ `<p>` lồng nhau thay vì dừng ở 8 lớp (`JunkDetect.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.mytextfix.*"` pass (thêm test gộp luật trùng và lồng 20 lớp).

## Vá lỗi rà soát 21/12/2026

- **Charset**: `TextFixContainer` dùng `encodeHtmlBytes`: rule thay chữ Việt vào trang GBK/ISO-8859-1 không còn biến thành `?` — nếu charset gốc không mã hóa được thì ghi UTF-8 và đổi khai báo `encoding`/`charset` ở đầu file (`TextFixCharsetTest.kt`).

## Vá lỗi rà soát 21/12/2026 (nhóm trung bình)

- **Hộp thoại sửa từ**: nút "Xóa chữ khớp" dùng `canRemove` (regex phải hợp lệ, chuỗi thường phải còn chữ sau chuẩn hóa); `save` chặn cùng điều kiện. Xem trước chờ 200ms rồi mới chạy và dùng `TextFixEngine.applyPreview` (một lượt thay vì `findMatches` + `apply`).
- **Store**: đặt `mutableRules.value` trước rồi mới `cachedEngines.clear()` (tránh ghim engine cũ); `update`/`restore` xóa bản ghi trùng khóa `(bookUrl, regex, find)` theo `sameKey`.
- **Nhập/xuất JSON**: `optText` kiểm `isNull` — `"bookUrl": null` trở lại rule toàn cục thay vì chuỗi `"null"`.
- **Container/manifest**: `TextFixContainer` nhận cả `.xml`; `chapterDigest` đọc tới 1 MiB thay vì 8 KB (tránh trùng digest khi `<style>` đầu trang lớn).

## Vá lỗi rà soát 24/12/2026

- `TextFixManagerScreen`: hai nút Nhập/Xuất bọc `runCatching` quanh `launcher.launch(...)` (máy thiếu app quản lý tệp không văng app, ghi `Log.w`); khối đọc/ghi file không còn dùng `runCatching` nuốt `CancellationException` (rời màn giữa lúc nhập không báo "thất bại" oan); hộp thêm/sửa rule lưu `adding`/`editingId` bằng `rememberSaveable` nên xoay màn hình không mất hộp thoại.
- `TextFixFeature`: bỏ hàm chết `flattenLinks()` và wrapper `dropLinks` (gọi thẳng `dropHiddenLinks`).