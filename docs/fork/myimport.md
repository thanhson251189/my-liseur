# myimport — nhập TXT/Markdown/HTML thành sách EPUB

## Nhập sách văn bản (`myimport`) — đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật

> **20/12/2026**: engine thuần (`ImportModels`, `ImportTextDecoder`, `ImportChapterSplitter`, `ImportDocumentParser`, `ImportCleaner`, `ImportEpubBuilder`) và 2 file test (`ImportTextParserTest`, `ImportCleanerTest`) đã chuyển sang module `:fork-core` (`docs/fork/fork-core.md`), giữ nguyên package; `ImportController`, `ImportScreen` vẫn ở `:app`. Test chạy bằng `./gradlew :fork-core:testDebugUnitTest --tests "com.chmouel.liseur.myimport.*"`.

- **Mục đích**: truyện convert Trung (và truyện tải về) thường là file
  `.txt`/`.md`/`.html` thô, trong khi Liseur chỉ mở EPUB. Module này đọc file
  người dùng chọn, tự nhận mã hóa, chia chương, dựng EPUB 3 rồi đưa lên kệ
  bằng đúng `LocalLibraryRepository.importExternalBook` sẵn có. Nhờ vậy sách
  nhập xong dùng được mọi thứ sẵn có: dịch, TTS, `mytextfix`, MoxhiMT…

- **Cách chạy**:

  ```
  Thư viện → nút "+" → "Nhập sách văn bản"   (hoặc Cài đặt → hàng Import text books)
    └─ ImportScreen (Route.MyImport)
         ├─ Chọn file (SAF OpenDocument, */* rồi tự kiểm đuôi/MIME)
         ├─ ImportController.preview(uri)   [CoroutineScope IO của singleton MyImport]
         │    ├─ readAll: đọc tối đa 64 MiB
         │    ├─ ImportTextDecoder: BOM → UTF-8 strict → GB18030 vs Big5 (chấm điểm)
         │    ├─ ImportDocumentParser: TXT giữ nguyên; MD bỏ marker nội dòng;
         │    │   HTML qua Jsoup, thẻ h1–h3 thành dòng "# …"
         │    ├─ detectMetadata / stripMetadata: 书名/作者, Title/Author
         │    └─ ImportChapterSplitter.split: 第X章/序章/Chapter N/# heading
         │        (hoặc regex người dùng); file không có tiêu đề → cắt phần ≤20k ký tự
         └─ Import (sửa được tựa/tác giả/ngôn ngữ)
              ├─ ImportEpubBuilder: EPUB 3 ghi nguyên tử (temp + move)
              ├─ đường dẫn cố định files/myimport/<sha256>.epub
              └─ importExternalBook(file://…) → sách lên kệ
  ```

- **File mới** (engine ở `fork-core/src/main/kotlin/com/chmouel/liseur/myimport/`, controller/screen ở `app/src/main/kotlin/com/chmouel/liseur/myimport/`):

  | File | Việc |
  |---|---|
  | `ImportModels.kt` | `SplitChapter`, `ParsedDocument`, `ImportError`, `ImportException`, `ImportState` dùng chung |
  | `ImportTextDecoder.kt` | Nhận mã hóa: BOM, UTF-16 không BOM, UTF-8 strict, rồi chọn GB18030/Big5 bằng tỉ lệ chữ Hán thông dụng; giới hạn 64 MiB |
  | `ImportChapterSplitter.kt` | Thuần JVM: nhận tiêu đề chương (Trung/Anh/Markdown/regex riêng), đọc `书名/作者`, cắt chương quá dài theo đoạn, `paragraphsOf` (nối dòng bị wrap cứng, giữ từng đoạn Hán) |
  | `ImportDocumentParser.kt` | Phân loại TXT/MD/HTML, HTML→text qua Jsoup, bỏ marker Markdown nội dòng, nhận diện ngôn ngữ sách |
  | `ImportEpubBuilder.kt` | Sinh EPUB 3 (mimetype STORED trước, OPF/nav/NCX, XHTML từng chương), `escapeXml` theo code point |
  | `ImportController.kt` | Singleton `MyImport`: đọc URI có giới hạn, giữ trạng thái qua xoay màn hình, dựng EPUB và gọi `importExternalBook`; kèm `ImportPreferences` (công tắc bật/tắt) |
  | `ImportScreen.kt` | `ImportScreen` (chọn file, mã hóa, mẫu chia chương, xem trước chương, nhập) và `ImportSettingsRow` (Cài đặt) |

  Test: `fork-core/src/test/.../myimport/ImportTextParserTest.kt` (23 test) + `ImportCleanerTest.kt` (12 test).

- **Chỗ nối trong code gốc** (đều có comment `Fork hook (MY_CHANGES.md)`):
  `ui/navigation/Routes.kt` (`Route.MyImport`), `MainActivity.kt`
  (`onOpenImport` cho Library/Settings + nhánh `Route.MyImport`),
  `ui/library/LibraryScreen.kt` (tham số + 1 mục trong menu "+"),
  `ui/settings/SettingsScreen.kt` (tham số + `ImportSettingsRow`),
  10 file `res/values*/strings.xml` (`myimport_*`). Không đụng reader,
  sync, DB chính hay luồng import EPUB sẵn có.

- **Đã kiểm tra** (17/12/2026, máy dev Windows):
  - `testPlayDebugUnitTest --tests "com.chmouel.liseur.myimport.*"` → 19/19 pass.
  - `testFossDebugUnitTest` cùng bộ lọc → pass; `assembleFossDebug` thành công.
  - `lintPlayDebug` → 0 lỗi; `assemblePlayDev` thành công.
  - `RoutesTest` (play + foss) → pass sau khi thêm route.
  - **Chưa kiểm tra trên máy thật**: chọn file qua SAF, nhập một truyện Trung
    lớn, mở đọc và dịch.

- **Cách gỡ bỏ**: xóa thư mục `myimport/` (main + test), các chuỗi
  `myimport_*`, và các khối `Fork hook` ở 4 file gốc (route `MyImport`).
  App về như bản gốc; sách đã nhập vẫn nằm trên kệ như sách thường.

- **Bất biến cần giữ**:
  - Không gọi mạng; chỉ SAF + đọc/ghi file nội bộ.
  - Mọi lần đọc URI đều có giới hạn kích thước; không đọc cả file vào bộ nhớ mà không chặn.
  - EPUB ghi qua file tạm rồi đổi tên nguyên tử; không bao giờ để file nửa vời trên đường dẫn cuối.
  - Đường dẫn `files/myimport/<sha256>.epub` ổn định theo nội dung + metadata:
    nhập lại cùng sách thì cập nhật đúng sách cũ, không tạo bản trùng.
  - `dc:identifier` = `urn:myimport:<sha256>`, href chương cố định theo thứ tự.
  - Không sửa file nguồn của người dùng.

- **Lưu ý / giới hạn**:
  - Giới hạn file 64 MiB (đủ cho omnibus vài triệu chữ); file lớn hơn báo lỗi.
  - Nhận mã hóa là suy đoán: BOM/UTF-8 chắc chắn; GB18030 vs Big5 chỉ chấm điểm
    512 KiB đầu, nên người dùng chọn tay được trong màn hình nếu sai.
  - Sách sinh ra không có bìa (thư viện tự hiện bìa chữ).
  - Regex chia chương chạy trên từng dòng ngắn và phải khớp từ đầu dòng; regex
    sai bị từ chối; regex backtracking nặng là do người dùng tự nhập.
  - HTML dùng Jsoup: chỉ h1–h3 là mốc chương; nội dung là text thuần (mất
    ảnh/định dạng gốc) — đúng ý "nhập văn bản", muốn giữ định dạng thì đọc EPUB.

- **Cập nhật UX (18/12/2026)**:
  - `ImportController` nhớ request gần nhất (`lastPreviewRequest`/`lastImportRequest`)
    và trạng thái xem trước gần nhất: `retry()` chạy lại đúng file + mã hóa + mẫu
    chia chương hoặc đúng thao tác nhập; `cancel()` hủy giữa chừng và quay về
    trạng thái trước (xem trước cũ hoặc Idle), không biến hủy chủ động thành lỗi.
  - `ImportScreen`: thêm nút **Hủy** khi đang đọc/chia chương/dựng EPUB, nút
    **Thử lại** + **Chọn file khác** ở trạng thái lỗi, mã hóa/mẫu chia chương
    gom vào mục **Tùy chọn nâng cao** thu gọn (tự mở nếu có lỗi mẫu), và hiển thị
    chi tiết lỗi đọc/nhập/không hỗ trợ (`myimport_error_*_detail`).
  - Đã thêm các chuỗi mới vào đủ 10 `strings.xml`.

## Sửa lỗi rà soát 18/12/2026

- Nhận diện UTF-16 không BOM cho văn bản toàn chữ Hán bằng điểm hợp lệ của cặp byte (ưu tiên sau UTF-8/zero-byte heuristic để không nhận nhầm file ASCII/GBK) (`ImportTextDecoder.kt`).
- Đổi mã hóa xong các ô tiêu đề/tác giả/ngôn ngữ cập nhật lại theo giao diện mới (khóa `rememberSaveable` gồm `uri` + `charset`) (`ImportScreen.kt`).
- Hủy lúc đang đưa sách lên kệ không còn báo đã hủy trong khi sách vẫn được thêm (`ImportController.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.myimport.*"` pass (thêm test UTF-16LE/BE không BOM).

## Ghi chú UI (21/12/2026)

- Tiêu đề "Tự dọn rác khi nhập" trong `CleanupCard` (`ImportScreen.kt`) có thêm
  `InfoButton` mở hộp thoại giải thích cả 4 tùy chọn con (`myimport_clean_help`,
  đủ 10 ngôn ngữ + `values-vi`), vì 4 checkbox chỉ có nhãn ngắn. Không đụng code gốc.

## Sửa lỗi nhận diện tiếng Trung thành tiếng Nhật (18/12/2026)

- **Lỗi**: file TXT tiếng Trung có một ký tự `ー` (dấu kéo dài katakana, U+30FC)
  hoặc vài kana/hangul lẻ là bị `ImportDocumentParser.detectLanguage` trả về
  `ja`/`ko` (do luật cũ `kana > 0 -> "ja"` và dải kana `3040..30FF` gồm cả
  dấu câu `・`/`ー`). EPUB sinh ra có `dc:language = ja`, nên khi bấm Dịch,
  app coi sách là tiếng Nhật; MoxhiMT/QT chỉ nhận nguồn tiếng Trung nên báo
  không hỗ trợ (`targets("ja") = emptyMap`).
- **Sửa** (`ImportDocumentParser.kt`):
  - `KANA` chỉ còn chữ cái hiragana `3041..3096` và katakana `30A1..30FA`
    (bỏ `・`, `ー` và dấu câu).
  - Chỉ nhận `ja` khi `kana * 10 >= cjk` (hoặc không có kanji), nhận `ko`
    khi `hangul * 4 >= cjk + kana` (hoặc không có chữ Hán/kana); chữ Hán vẫn
    thắng khi đa số ký tự là CJK.
- **Test mới** (`ImportTextParserTest.kt`): tiếng Trung có `ー`/`の` lẻ/`한` lẻ
  vẫn ra `zh`; tiếng Nhật có kanji + kana ra `ja`; tiếng Hàn ra `ko`.
- **File mẫu** `没钱修什么仙？(1-500章).txt` trước sửa ra `ja`, sau sửa ra `zh`.
- **Lưu ý**: sách đã nhập từ bản cũ vẫn giữ `dc:language = ja` trong file EPUB
  đã lưu; cần xoá sách cũ và nhập lại file TXT để có lại đúng tiếng Trung.

## Tự dọn rác khi nhập (18/12/2026)

- **Mục đích**: file TXT truyện convert thường có chương trùng, tiêu đề lặp và
  quảng cáo web truyện chèn giữa chương. Dọn ngay lúc nhập để sách lên kệ sạch
  và không phải sửa file gốc của người dùng.
- **Cách chạy**:

  ```
  ImportScreen: công tắc "Tự dọn rác khi nhập" (mặc định bật) + 4 tùy chọn con
    └─ ImportController.preview: split chương thô (rawPreview)
         └─ ImportCleaner.clean(chapters, options) → chapters sạch + cleanStats
              └─ Preview(chapters sạch, cleanStats) → hiện dòng "Đã dọn: ..."
    └─ đổi công tắc/tùy chọn → ImportController.reclean() chạy lại trên rawPreview
    └─ Import → dùng chapters đã dọn để dựng EPUB + tính sha256
  ```

- **File mới**: `ImportCleaner.kt` (`ImportCleanOptions`, `ImportCleanStats`,
  `ImportCleanResult`, `ImportCleaner.clean/normalize`) — thuần JVM, không đụng
  Android/mạng; test `ImportCleanerTest.kt` (12 test).
- **Chỗ nối**: chỉ trong module `myimport` (không thêm chỗ nối code gốc ngoài
  các chuỗi `myimport_clean_*` trong 10 `strings.xml`):
  - `ImportModels.kt`: `ImportState.Preview.cleanStats` (mặc định rỗng).
  - `ImportController.kt`: `rawPreview`, `applyClean`, `reclean()`; `ImportPreferences`
    lưu `clean_enabled/clean_duplicates/clean_title_echo/clean_ads_pattern/clean_ads_repeated`
    trong SharedPreferences `myimport` (mặc định `true`) và phát `StateFlow<ImportCleanOptions>`.
  - `ImportScreen.kt`: `CleanupCard` (công tắc + 4 checkbox `CleanupOptionRow`),
    `LaunchedEffect(cleanOptions) { controller.reclean() }`, dòng tóm tắt
    `myimport_clean_summary` trong `PreviewHeader`.
- **Quy tắc dọn** (theo thứ tự, mỗi bước tắt được riêng):
  1. **Tiêu đề lặp** (`titleEcho`): trong 4 dòng có chữ đầu tiên của chương, bỏ
     dòng trùng tiêu đề chương (bỏ khoảng trắng/không phân biệt hoa thường); nếu
     chương không có tiêu đề thì lấy dòng đầu làm mốc và giữ dòng đầu. Không
     đụng câu chữ giữa chương.
  2. **Quảng cáo theo mẫu** (`adsByPattern`): dòng (≤200 ký tự) khớp một trong:
     URL `http(s)://`/`www.`, dòng chỉ là tên miền, cụm quảng cáo Trung/Việt/Anh/
     Nhật/Hàn (`观看访问`, `想看更多精彩章节`, `章节来源于`, `提醒您查看最新内容`,
     `看本书，`, `记住本站`, `笔趣阁`, `本章未完`, `点击下一页`, `Đọc truyện tại`,
     `Nguồn:`, `Read more at`, `Advertisement`, `無料で読む`, `무료로 보기`…), hoặc
     dòng lỗi font chứa `??` (ngắn ≤12 ký tự, có dấu chấm, hoặc từ 3 dấu `?` trở lên).
     Dòng mẫu xóa cả khi ngắn hơn 12 ký tự.
  3. **Quảng cáo lặp theo thống kê** (`adsRepeated`): dòng đã chuẩn hóa khoảng
     trắng, dài ≥12 ký tự, xuất hiện ở ≥ một nửa số chương và ≥3 chương (chỉ chạy
     khi có ≥3 chương). Không xóa dòng ngắn và dòng chỉ lặp ở 1–2 chương.
  4. **Chương rỗng sau dọn**: bỏ chương không còn dòng chữ nào.
  5. **Chương trùng** (`duplicates`): cùng tiêu đề (chuẩn hóa khoảng trắng, không
     phân biệt hoa thường) **và** cùng nội dung (SHA-256 của text đã chuẩn hóa) →
     giữ bản đầu, bỏ bản sau. Cùng tiêu đề khác nội dung → giữ cả hai. Nếu dọn
     xong không còn chương nào (sách toàn rác) → trả lại nguyên bản gốc, không lỗi.
- **Đã kiểm tra** (18/12/2026):
  - `testPlayDebugUnitTest --tests "com.chmouel.liseur.myimport.*"` → pass (thêm 12 test).
  - Thử trên file mẫu thật `没钱修什么仙？(1-500章).txt` (5.27 MB, UTF-8):
    489 chương thô → 485 chương; bỏ 4 chương trùng (`第354章…`, `第431章…`,
    `第445章…`, `第446章…`), bỏ 369 dòng quảng cáo; còn 1 dòng là thông báo sự kiện
    của tác giả (không phải quảng cáo web) → giữ nguyên.
  - `lintPlayDebug` → BUILD SUCCESSFUL; `assemblePlayDev` → BUILD SUCCESSFUL.
  - `testFossDebugUnitTest --tests "com.chmouel.liseur.myimport.*"` → pass;
    `assemblePlayRelease` + `assembleFossRelease` → BUILD SUCCESSFUL.
  - Chưa bấm thử UI trên máy thật.
- **Cách gỡ bỏ**: xóa `ImportCleaner.kt` + `ImportCleanerTest.kt`, bỏ `cleanStats`
  khỏi `ImportState.Preview`, `rawPreview/applyClean/reclean` và các khóa `clean_*`
  trong `ImportPreferences`, `CleanupCard/CleanupOptionRow/LaunchedEffect` trong
  `ImportScreen.kt`, và 6 chuỗi `myimport_clean_*` ở 10 `strings.xml`.
- **Lưu ý / giới hạn**: quảng cáo nằm chung dòng với văn truyện (không xuống dòng)
  chưa xử lý; luật `??` là suy đoán cho file lỗi font, có thể bỏ nhầm một câu thoại
  hiếm gặp chứa `??` ASCII; danh sách mẫu viết trong `ImportCleaner.AD_PATTERN`,
  thêm nguồn mới thì bổ sung cụm đặc trưng tại đó + test.

## Vá lỗi rà soát 21/12/2026

- **Regex treo**: mẫu tùy chỉnh chạy qua `DeadlineCharSequence` (ngân sách 100ms/dòng) vì Java regex không hủy được giữa chừng; quá hạn → `ImportException(BAD_PATTERN, pattern)` thay vì quay lui vô hạn và làm `cancelAndJoin()` của lệnh sau treo theo.
- **Hủy giữa chừng**: `splitLines`/`splitLong`/`paragraphsOf`/`ImportCleaner.clean` nhận `cancelled: () -> Boolean` (mặc định `{ false }`) và kiểm tra mỗi dòng/chương; controller truyền `Job.isActive` và thêm `ensureActive()` giữa các bước.
- **Bộ nhớ**: controller dùng `stripMetadataLines` + `splitLines` (không copy toàn văn lần 2 qua `stripMetadata`+`split`); mẫu nhận diện ngôn ngữ chỉ ghép 200k ký tự; `ImportScreen` gọi `releasePreview()` khi rời màn hình thật (không phải xoay) để singleton không giữ `rawPreview`.
- Test mới: `customHeadingMatches` hết ngân sách thời gian ném `BAD_PATTERN` (mô phỏng ReDoS bằng `budgetNanos` âm vì JDK mới không quay lui với `(a+)+$`), pattern bình thường vẫn khớp; hủy giữa split và clean.
- **Nhóm trung bình (21/12/2026)**: `importNow` đọc lại preview mới nhất sau `cancelAndJoin` (reclean chen giữa không còn làm dùng bản cũ); hủy/lỗi lúc `BUILDING` xóa `.epub` vừa tạo (trừ khi file đã có từ trước) và catch gọi `ensureActive()` để không ghi đè trạng thái `Failed` sau khi đã hủy; regex tùy chỉnh đứng trước nhánh `MD_HEADING` (ghi đè được heading `.md`/`.html`); `picker.launch` bọc `runCatching`.
- **21/12/2026 — RE2J**: biểu mẫu chia chương chạy trên RE2J (`com.google.re2j:re2j:1.8`, fork-only trong `fork-core`), engine tuyến tính không quay lui nên `(a+)+$`/`(a|aa)+` không bao giờ treo ICU/Android; `ImportChapterSplitter.chapterPatternError` báo lỗi cú pháp (kể cả lookaround/backreference không được RE2 hỗ trợ) trước khi đọc file; `split(text/splitLines)` nhận `custom: String?` và khớp đầu dòng bằng `lookingAt()`; bỏ `looksCatastrophic`/`DeadlineCharSequence`/ngân sách thời gian; `launchPicker` dùng chung cho cả nút ở thẻ lỗi.