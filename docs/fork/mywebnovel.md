# mywebnovel — Nguồn truyện mạng, tìm kiếm gộp & đọc online/offline

## Nguồn truyện mạng (`mywebnovel`) — đã nối, đã xác nhận trên máy thật

> **20/12/2026**: engine thuần đã chuyển sang module `:fork-core`
> (`docs/fork/fork-core.md`): `WebNovelModels`, `WebNovelHttp`, `Sudugu520Source`,
> `PiaotiaSource`, `Txt520Source`, `XszjSource`, `WebNovelThrottle`, `WebNovelSourceRegistry`.
> Test engine nằm trong module (`WebNovelModelsTest`, `WebNovelEngineLogicTest`,
> `WebNovelSourcesTest` — chạy `./gradlew :fork-core:testDebugUnitTest --tests
> "com.chmouel.liseur.mywebnovel.*"`); test phần app (`WebNovelLogicTest`,
> `WebNovelSourcesParserTest` còn lại, `WebNovelEpubBuilderTest`,
> `WebNovelPairStateTest`) vẫn ở `:app`. `WebNovelEpubBuilder` ở lại app vì dùng
> entity Room (`WebBookEntity`/`WebChapterEntity`).

- **Mục đích**: Kéo truyện chữ từ các nguồn web vào đọc trực tuyến ngay trên trình đọc Readium sẵn có (hưởng trọn MoxhiMT dịch trang/song ngữ/thuật ngữ, `mytextfix` sửa từ/dọn rác, đọc to, highlight, bookmark) hoặc tải offline thành file `.epub` đưa lên kệ sách Liseur.

- **Cách chạy**:

  ```
  Library → menu ⋮ → "Truyện mạng" (hoặc Cài đặt → Nguồn truyện mạng)
    └─ WebNovelHost (Route.WebNovel, giữ trạng thái tìm kiếm/duyệt & DisplayTranslateSnapshot)
         ├─ WebNovelHomeScreen: Tìm kiếm gộp song song (+ dịch từ khóa độc lập sang ngôn ngữ nguồn)
         │    ├─ Lọc động theo ContentType / SourceLanguage / SourceTag đang có + nút Ẩn nguồn 18+ (ẩn khi không tìm kiếm, ở tab Nhật ký và Đã lưu)
         │    ├─ Chỉ hiện nguồn có kết quả (≥ 1) với header thu gọn/mở rộng
         │    ├─ Tab Nguồn: bật/tắt từng nguồn, sửa domain dự phòng (tự đè khi app cập nhật URL mới),
         │    │    kiểm tra kết nối, reset toàn bộ nguồn, dán link trực tiếp, duyệt từng nguồn (có dịch từ khóa)
         │    ├─ Tab Nhật ký: mọi truyện đã mở/tải trong mywebnovel.db (kèm huy hiệu Tạm dừng/Lỗi tải)
         │    │    + nút đánh dấu (bookmark) trên từng dòng để lưu/bỏ lưu nhanh
         │    └─ Tab Đã lưu: chỉ truyện có cờ `favorite = 1` (bấm bookmark để bỏ lưu, không xóa chương/cache)
         └─ WebNovelDetailScreen: bìa, tác giả, tóm tắt, mục lục (lọc cả tên gốc & tên đã dịch + đảo thứ tự)
              ├─ Đọc trực tuyến / Đọc → tạo EPUB khung ở files/mywebnovel/<slug>.epub → ReaderActivity
              │    └─ ReaderViewModel wraps mọi sách thuộc files/mywebnovel/ bằng WebNovelContainer:
              │         - networkAllowed = false lúc open() (TextFix / PositionsService không gọi mạng)
              │         - networkAllowed = true sau open(): nạp on-demand + tải trước N chương cuốn chiếu
              │           (LRU cache 20 chương, mặc định 3 chương, nghỉ 8s/chương; lỗi mạng không lưu cache rác)
              └─ Tải offline → WebNovelDownloader (App-scoped, SmartThrottlePolicy mặc định 1s + random backoff, bỏ qua 404/410)
                   → cập nhật EPUB nguyên tử dưới khóa Mutex (kiểm tra ảnh bìa thật, giữ nguyên href/dc:identifier) → đưa lên kệ Library
  ```

- **File mới** (`app/src/main/kotlin/com/chmouel/liseur/mywebnovel/`):

  | File | Việc |
  |---|---|
  | `WebNovelModels.kt` | Enums `ContentType`/`SourceLanguage`/`SourceTag`, `SourceFilter`, `WebNovelSource`, helper đường dẫn tương đối |
  | `WebNovelHttp.kt` | Client OkHttp kèm CookieJar in-memory, phát hiện charset GBK/UTF-8, `ping()`, phân loại lỗi rate-limit |
  | `WebNovelThrottle.kt` | `SmartThrottlePolicy`: jitter ±25%, backoff random tăng dần theo `Retry-After`, tự nâng/hạ giãn cách, tạm dừng an toàn |
  | `Sudugu520Source.kt` | Adapter `sudugu520.com` (UTF-8, tự nối các trang con `-2.html`, `-3.html`) |
  | `PiaotiaSource.kt` | Adapter `piaotia.com` (GBK, search POST GBK, xử lý cả redirect 1 kết quả lẫn bảng kết quả) |
  | `Txt520Source.kt` | Adapter `txt520.com` (UTF-8, search POST EmpireCMS) |
  | `XszjSource.kt` | Adapter `xszj.org` (UTF-8; mục lục phân trang `/b/{id}/cs/N`, chương chia trang `?page=N`, tìm kiếm `/s` bị captcha → trả rỗng) |
  | `WebNovelSourceRegistry.kt` | Danh sách nguồn cài sẵn và khớp URL dán trực tiếp |
  | `WebNovelPreferences.kt` | `SharedPreferences("mywebnovel")` + logic `resolveEffectiveBaseUrl` (tự đè domain tùy chỉnh khi app cập nhật `defaultBaseUrl`) |
  | `WebNovelData.kt` | Entities `WebBookEntity`/`WebChapterEntity`/`WebTranslationEntity`, DAO và Room DB riêng `mywebnovel.db` (v3, `MIGRATION_1_2` + `MIGRATION_2_3` thêm cột `favorite`) |
  | `WebNovelEpubBuilder.kt` | Đóng gói EPUB 3 nguyên tử với `href` và `dc:identifier` cố định theo `(sourceId, bookPath, chapterIndex)` |
  | `WebNovelContainer.kt` | `Container<Resource>` cho Readium: chặn mạng lúc `open()`, `length()` trả ước lượng không chặn, tải on-demand + sliding window prefetch |
  | `WebNovelFeature.kt` | Điểm nối gọi từ `ReaderViewModel`, chỉ bọc sách nằm trong `files/mywebnovel/` |
  | `WebNovelDownloader.kt` | Bộ tải offline phạm vi app (50 chương kế / từ X→Y / toàn bộ), giữ tiến độ qua xoay màn hình & rời màn hình |
  | `WebNovelTxtExport.kt` | Tải bản TXT từ nguồn (sudugu520/txt520), lưu UTF-8 vào Tải về và chuyển thành EPUB trên kệ qua engine `myimport` |
  | `WebNovel.kt` | Singleton `WebNovel.get(context)` quản lý DB (kèm `MIGRATION_1_2`), tải/gộp mục lục không làm dịch `href` cũ, dọn cache |
  | `WebNovelQueryTranslator.kt` | Dịch từ khóa tìm kiếm độc lập với mô hình đọc sách: mặc định **Google Dịch trực tuyến** (`sl=auto`, tự chọn `tl` theo nguồn, tự dự phòng sang app), hoặc chọn thủ công công cụ đa chiều trong app; nhận diện đầy đủ nguyên âm tiếng Việt có dấu |
  | `WebNovelDisplayTranslator.kt` | Dịch hiển thị tên truyện, mô tả và tên chương cuốn chiếu (`Semaphore(2)`), bỏ qua dòng chỉ có dấu câu (`……`), cấp timeout riêng từng đoạn văn, giữ ngắt đoạn `\n\n`, không lưu cache bản dịch dở, tách chọn công cụ tiếng Trung vs tiếng Anh/khác |
  | `WebNovelDialogs.kt` | Hộp thoại Sửa nguồn (test kết nối/khôi phục), Dán link, Reset nguồn, Xác nhận xóa cache, Chọn khoảng tải |
  | `WebNovelSettingsSheet.kt` | `WebNovelSettingsRow` (trong Cài đặt) và hộp thoại Cài đặt nhanh (⚙) |
  | `WebNovelDetailScreen.kt` | Trang Chi tiết truyện + tóm tắt 6 dòng kèm nút Xem thêm/Thu gọn + mục lục lọc nhanh/đảo thứ tự + thanh tiến độ tải + nút tải file TXT + mở trình đọc |
  | `WebNovelScreen.kt` | `WebNovelHost`, Tìm kiếm gộp song song (chỉ hiện nguồn ≥1 kết quả, thu gọn/mở rộng), Duyệt nguồn (tự tải tiếp khi cuộn), dạng danh sách/lưới dùng chung, 3 tab Nguồn/Nhật ký/Đã lưu; tiêu đề TopAppBar 1 dòng (`titleMedium`, `maxLines = 1`, ellipsis) |

- **Bất biến cần giữ**:
  - `WebNovelContainer` tuyệt đối **không** gọi mạng trong `length()` hoặc trước khi `enableNetwork()` được gọi sau `publicationOpener.open(...)`.
  - Khi làm mới mục lục (`saveBookAndMergeChapters` / `mergeChaptersList`), không bao giờ thay đổi `chapterIndex` / `href` hoặc ghi đè `content_text` của các chương đã có và luôn giữ nguyên `urn:mywebnovel:$sourceId:$bookPath`.
  - Mọi thao tác build/sửa/xóa EPUB đều đi qua `epubLocks` (`Mutex` không re-entrant — helper nội bộ `rebuildEpubLocked` không tự lock lại); `WebNovelEpubBuilder` kiểm tra magic bytes trước khi nhúng ảnh bìa.
  - Chương lỗi mạng / HTML rỗng **không bao giờ** ghi vào `web_chapters.content_text`.
  - Tách biệt hoàn toàn `onlineDelaySeconds` (mặc định 8s) và `offlineDelaySeconds` (mặc định 1s).
  - Dịch mô tả nhiều đoạn (`translateDescriptionParts`) cấp ngân sách timeout riêng cho từng đoạn, bỏ qua dòng chỉ có dấu câu/ký tự đặc biệt, ghép bằng `\n\n`, và **không** ghi vào cache (`web_translations` / `resolvedCache`) khi có đoạn lỗi hoặc timeout giữa chừng (`complete == false`).
  - `WebNovelDisplayTranslator` và `WebNovelQueryTranslator` giữ cấu hình chọn công cụ độc lập hoàn toàn khỏi `appSettings.translationProvider` (chế độ Tự động của dịch hiển thị chỉ chọn công cụ trên máy, không tự kéo API trả phí từ trình đọc sách; chỉ dùng dịch vụ đám mây khi người dùng chọn tường minh).
  - `WebNovelPreferences.effectiveBaseUrl` phải thuần đọc (không ghi prefs trong lúc Compose render); `WebNovelFeature.wrap` luôn bọc mọi sách nằm trong `files/mywebnovel/` bất kể công tắc nút thư viện.
  - Phân loại Nhật ký / Đã lưu: `web_books.favorite` (mặc định `0`) là nguồn sự thật duy nhất. Tab **Nhật ký** hiển thị toàn bộ `web_books` (`observeHistoryBooks`), tab **Đã lưu** chỉ hiển thị `favorite = 1` (`observeFavoriteBooks`). `saveBookAndMergeChapters` bắt buộc giữ nguyên `existing.favorite` khi làm mới mục lục (nếu không, refresh chi tiết sẽ tự bỏ lưu). Bỏ lưu chỉ đổi cờ, không xóa chương/cache/EPUB và không xóa khỏi Nhật ký.
  - Migration DB: `MIGRATION_2_3` chỉ chạy `ALTER TABLE web_books ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0`, dữ liệu cũ giữ nguyên và mặc định chưa đánh dấu; schema `app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json` phải khớp entity.

## Kiến trúc & Quy tắc kỹ thuật chi tiết

1. **Thứ tự bọc Container trong `ReaderViewModel.onCreatePublication`**:
   `WebNovelContainer` phải bọc `container` **trước** `MoxhiScriptConversion.wrapIfTraditional(...)` và `TextFixFeature.wrap(...)`. Nhờ đó mọi chương tải động khi đọc online vẫn tự động đi qua lớp chuyển Phồn → Giản của MoxhiMT và lớp sửa từ / dọn rác của `mytextfix`.
2. **Chống treo máy khi mở sách (`networkAllowed` & `length()`)**:
   - Trong lúc `publicationOpener.open(...)` chạy, Readium và `PositionsService` / `TextFix` có thể đọc thử tài nguyên hoặc quét kích thước các mục reading order. `networkAllowed` giữ `false` để mọi chương chưa tải trả placeholder cục bộ tức thì; ngay sau khi `open(...)` trả về mới gọi `enableNetwork()`.
   - `length()` trên `ChapterResource` **không** được `suspend` chờ mạng: đã có cache thì trả đúng kích thước bytes thật, chưa có thì trả kích thước ước lượng (`OEBPS/ch_XXXXX.xhtml` ~6 KB).
3. **Định danh EPUB & Ghi nguyên tử (`WebNovelEpubBuilder` & `WebNovel`)**:
   - `<dc:identifier>` cố định theo `urn:mywebnovel:$sourceId:$bookPath` và mỗi chương giữ nguyên `OEBPS/ch_%05d.xhtml` (1-based từ `chapterIndex`).
   - `saveBookAndMergeChapters` chạy trong `@Transaction` bằng `HashMap` O(N) để giữ index/nội dung cũ và nối chương mới vào cuối mà không bao giờ ghi đè mất chương vừa tải song song.
   - Mọi thao tác build/xóa EPUB đồng bộ qua `epubLocks: ConcurrentHashMap<String, Mutex>` (`rebuildEpubLocked`), ghi qua file temp duy nhất `createTempFile` rồi thay nguyên tử bằng `Files.move(REPLACE_EXISTING)`. Kiểm tra magic bytes ảnh bìa (JPEG/PNG/GIF/WebP) và gắn đúng `media-type`; bỏ qua ảnh lỗi HTML. `escapeXml` duyệt theo Unicode code point (`codePointAt`/`Character.charCount`) để giữ nguyên emoji và chữ Hán ngoài BMP (CJK Ext B+) cho cả đọc trực tuyến qua `WebNovelContainer` lẫn EPUB offline, đồng thời loại surrogate lẻ và ký tự XML không hợp lệ.
4. **Chống tải trùng & Xử lý chương lỗi (`WebNovelContainer` & `WebNovel`)**:
   - Các yêu cầu tải cùng `(bookKey, chapterIndex)` chạy trên `scope.async(LAZY)` tách khỏi `prefetchJob` để hủy prefetch hoặc cuộn trang không hủy ngang yêu cầu của người đọc. `renderedCache` giới hạn LRU 20 chương.
   - Khi tải mạng lỗi hoặc HTML trả nội dung rỗng: chỉ trả về trang XHTML báo lỗi tạm thời cho lần đọc đó, **tuyệt đối không** lưu vào `web_chapters.content_text` để lần mở lại vẫn thử tải lại từ web.
5. **Tách nhịp đọc online và tải offline (`WebNovelDownloader` & `SmartThrottlePolicy`)**:
   - **Đọc online**: chỉ dùng `onlineDelaySeconds` (mặc định `8s`, chỉnh `0–30s`) cho vòng lặp prefetch cuốn chiếu `N` chương kế (`onlinePrefetchCount`, mặc định `3` chương), giữ `lastPrefetchIndex` tránh reset timer khi read lặp cùng chương.
   - **Tải offline**: `WebNovelDownloader` chạy trên Application scope; bọc rebuild khi Pause trong `withContext(NonCancellable)`; bỏ qua retry khi gặp HTTP `404`/`410` và chỉ tăng bộ đếm pause an toàn với lỗi rate-limit/timeout (`isRateLimitedOrBlocked`).
6. **Cơ chế domain dự phòng (`WebNovelPreferences.resolveEffectiveBaseUrl`)**:
   - Khi người dùng sửa domain tay cho một nguồn, app lưu kèm `defaultUrlWhenEdited`. Nếu phiên bản app mới thay đổi `source.defaultBaseUrl`, `migrateOutdatedCustomUrls` dọn sạch override cũ ngay khi khởi tạo (không ghi đè side-effect bên trong hàm đọc của Compose).
7. **HTTP, Cookie & Charset (`WebNovelHttp`)**:
   - `InMemoryCookieJar` hỗ trợ khớp cookie theo cả domain cha để redirect/tìm kiếm hoạt động ổn định.
   - `detectCharset(...)` ưu tiên `Content-Type` → quét **4 KiB đầu** bằng regex tìm `gb18030`/`gbk`/`gb2312` (map sang `GB18030`) hoặc `utf-8`; giới hạn stream đọc qua `readBoundedBytes` cho ảnh bìa (`5 MB`), HTML (`8 MB`) và JSON (`256 KB`), chặn OOM kể cả khi server gửi chunked (`contentLength() == -1`).
   - `toRelativePath` giữ nguyên URL tuyệt đối khi ảnh bìa nằm ở CDN khác host; 4 adapter nguồn dùng chung helper `matchedRelativePath(...)` trong `WebNovelModels.kt`.
8. **Dịch hiển thị giao diện nguồn truyện (`WebNovelDisplayTranslator` & `web_translations`)**:
   - Hai bộ chọn công cụ tách biệt (`zhDisplayProvider` cho nguồn tiếng Trung và `otherDisplayProvider` cho tiếng Anh & nguồn khác) + `displayTargetLang` (`""` = theo `AppSettings.translationTarget`).
   - Chính sách ưu tiên (`selectDisplayServiceIds`) tách hoàn toàn khỏi `AppSettings.translationProvider`: nguồn Trung → Việt ở chế độ Tự động chỉ thử các công cụ trên máy (`myqt` → `moxhimt` → `"mlkit"` → `"device"`; riêng `myqt` chạy trực tiếp không qua `concurrencyGate`); nguồn khác tự loại `ZH_TO_VI_ONLY_DISPLAY_PROVIDERS` và chỉ thử `"mlkit"` → `"device"`. Chỉ khi người dùng chọn tường minh mới dùng Gemini/Server AI. Cả hiển thị và dịch tìm kiếm dùng chung `resolvePairState` (có fallback cắt mã vùng `substringBefore('-')`).
   - Gom 8 trạng thái cài đặt thành 1 `DisplayTranslateSnapshot` qua `LocalDisplayTranslateSnapshot` (chặn chạy lặp trước khi `appSettingsLoaded == true`), thực thi `t2sConverter` và DB trên `Dispatchers.IO`, dùng `webNovel.scope.async` cho `inFlight` và giới hạn bảng `web_translations` ở 5.000 dòng (`pruneTranslations`).
   - Dịch mô tả nhiều đoạn (`translateDescriptionParts`) bỏ qua dòng chỉ có dấu câu như `"……"`, cấp timeout `12s` riêng cho từng đoạn, cô lập lỗi từng đoạn (giữ nguyên văn đoạn lỗi thay vì bỏ trắng cả mô tả), nối đoạn bằng `\n\n` và chỉ lưu `web_translations`/`resolvedCache` khi `complete == true`; `WebNovelDetailScreen` xem trước 6 dòng kèm nhãn `Xem thêm`/`Thu gọn` khi tràn.
9. **Dịch từ khóa tìm kiếm độc lập (`WebNovelQueryTranslator`, `v0.38.0-fork.3`)**:
   - Tách riêng hoàn toàn khỏi `appSettings.translationProvider` thông qua `WebNovelPreferences.queryTranslateProvider`: mặc định `QUERY_PROVIDER_GOOGLE_WEB` (**Google Dịch trực tuyến** qua `https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=...`), tự nhận diện ngôn ngữ gõ kể cả tiếng Việt có dấu/không dấu và dịch sang ngôn ngữ của từng nguồn (`zh-CN`/`en`/`ja`/`vi`); nếu Google lỗi hoặc bị chặn thì tự dự phòng sang các công cụ đa chiều trong app (ML Kit / Hệ thống / Gemini / Server AI).
   - Cho phép chọn thủ công công cụ dịch tìm kiếm trong `WebNovelQuickSettingsDialog`; sửa `inferQuerySourceTag` nhận diện đủ toàn bộ nguyên âm có dấu tiếng Việt (cả nhóm Latin-1 như *à, á, è, é, ò, ó, ù, ú, ý…*).

## Hướng dẫn thêm nguồn truyện mới (tránh bug)

1. Tạo object mới implement `WebNovelSource` trong `app/src/main/kotlin/com/chmouel/liseur/mywebnovel/`.
2. Khai báo đủ `contentType`, `language`, `tags` và `isNsfw` (để bộ lọc tag và công tắc `Ẩn nguồn 18+` tự hoạt động đúng).
3. Chuẩn hóa mọi URL sách/chương qua `toRelativePath(...)` và `resolveUrl(...)`, đồng thời cài `matchBookPath(url, effectiveBaseUrl)` sao cho khớp **cả** `effectiveBaseUrl` (domain người dùng sửa) **lẫn** `defaultBaseUrl`.
4. Kiểm tra cấu trúc mục lục và trang chương trên truyện dài (>1.000 chương):
   - Nếu web **phân trang mục lục** (`p-2.html#dir` như `sudugu520`, `/b/{id}/cs/2` như `xszj.org`), lặp lấy đủ mọi trang mục lục, resolve link tương đối theo URL thư mục sách (không phải gốc domain) và khử trùng theo `chapterPath`.
   - Nếu web chia 1 chương thành nhiều trang con (`-2.html`, `-3.html` như `sudugu520`, `?page=2` như `xszj.org`), nối vòng lặp lấy đủ các trang trước khi trả text sạch.
5. Kiểm tra trực tiếp HTML thật của trang chủ/xếp hạng/tìm kiếm/chi tiết/chương bằng request thực tế để xác nhận encoding (`UTF-8` hay `GBK`) và phát hiện sớm WAF/Cloudflare trả `403`.
6. Đăng ký nguồn mới vào `WebNovelSourceRegistry` (và cập nhật tên/chuỗi nếu cần).
7. Lưu HTML mẫu tối giản vào test và bổ sung unit test parser trong `app/src/test/kotlin/com/chmouel/liseur/mywebnovel/WebNovelSourcesParserTest.kt`.

## Các bẫy kỹ thuật đã gặp & cách tránh

- **Android Lint `NonObservableLocale` & `LocalContextGetResourceValueCall`**: không gọi `context.getString(...)` hay `Locale.getDefault()` trực tiếp bên trong `@Composable`; dùng `stringResource(...)` / `LocalResources.current.getString(...)` và `LocalLocale.current.platformLocale`.
- **Chạy Gradle 2 flavor + Room schema**: khi bật `exportSchema = true`, chạy tuần tự `play` rồi mới `foss` (tránh `-ksp` hai flavor ghi đè file `2.json` trong `app/schemas/` cùng lúc).
- **OkHttp 5 `mockwebserver3` trong unit test**: thư viện dùng gói `mockwebserver3.MockWebServer` và `MockResponse(body = ...)`, nhớ `server.close()` (không dùng `shutdown()` kiểu mockwebserver cũ).
- **Mở chương cụ thể trong `ReaderActivity`**: khi truyền `at = locator`, Liseur hiện pill `Back to place` ở lần lật đầu — gửi `KEYCODE_BACK` lần 1 sẽ đóng pill trước, lần 2 mới thoát `ReaderActivity`.
- **HTML gốc từ server lỗi sẵn encoding**: một số truyện cũ trên `txt520.com` (ví dụ `/kehuan/43947.html`) bản thân HTML server trả về đã chứa sẵn `\xef\xbf\xbd` (`U+FFFD`) xen byte GBK; cần kiểm tra raw bytes trên nhiều đầu sách khác nhau trước khi kết luận lỗi charset của app.
- **Tách flavor `foss` / `play` & ID dịch vụ dịch**: `WebNovelQueryTranslator` và `WebNovelDisplayTranslator` bắt buộc chỉ gọi qua interface `ServiceTranslate`/`TranslationService` trong `src/main/` (không tham chiếu trực tiếp ML Kit/Gemini của `src/play/`), lọc bỏ `MoxhiTranslationService.ID` cho cặp không phải Trung→Việt vì MoxhiMT chỉ dịch một chiều `Trung → Việt`, và lưu ý ID của Server AI là `ServerSettings.SERVER_PROVIDER` (`"openai"`, không phải `"server"`).
- **Escape dấu nháy trong `strings.xml`**: Android AAPT bắt buộc escape `\'` trong chuỗi tiếng Pháp/Ý (`values-fr`, `values-it`); tránh để script sinh XML nuốt mất dấu `\`.
- **Mục lục phân trang trên `sudugu520`**: truyện dài (~>968 chương, như `/14/`) chia mục lục sang `p-2.html#dir`, `p-3.html#dir`… trong `#pages a` (`"下一页"`). Khi parse phải resolve link tương đối theo URL thư mục sách (`/14/`) thay vì gốc domain và cắt bỏ `#dir`, đồng thời khử trùng theo `chapterPath`. (Đã kiểm tra trực tiếp 2 nguồn tiếng Trung còn lại trên truyện dài: `piaotia` `/html/1/1705/` trả đủ 2.694 chương và `txt520` `/kehuan/43947.html` trả đủ 1.479 chương trên một trang duy nhất, không phân trang mục lục.)
- **Mục lục phân trang & chương nhiều trang trên `xszj.org`** (kiểm tra trực tiếp 24/12/2026): sách dài `/b/347269` (`大爱仙尊`) có mục lục `/b/{id}/cs/1…12` (200 chương/trang, trang hiện `第 1/12 页`); `nav[aria-label="目录分页"] a[rel=next]` ("下一页") trỏ trang kế — resolve theo URL trang hiện tại (không theo gốc domain), khử trùng theo `chapterPath`. Chương dài chia trang `?page=2…` (chương `/b/347269/c/4000024` 3 trang): chỉ nối tiếp khi `nav[aria-label="章节翻页"] a[rel=next]` vẫn trỏ cùng path `/b/{id}/c/{id}` (trang cuối `rel=next` đã là chương kế tiếp). Nội dung chương trong `#booktxt` có `<script>` và `<canvas class="sec-last">` chèn giữa các `<p>` — phải xoá `script/style/canvas/ins/iframe/noscript/.sec-last` trước khi lấy chữ; bìa lấy `meta[property=og:image]` (CDN `cdn.tongjiba.top`), bỏ ảnh mặc định `/static/default/`.
- **Tìm kiếm `xszj.org` bị captcha**: `/s?keyword=…` trả trang "搜索验证" (`input[name=code]`, `#captcha-img`, `POST /code` lấy ảnh) khi gọi tự động — `XszjSource.search` trả danh sách rỗng khi gặp trang này; parser kết quả bám khuôn card của site (`section.card a[href]` có `h2/h3`). Trang kết quả thật chưa xác minh trực tiếp được vì captcha.
- **Xóa cache dịch khi đổi mô hình (`WebNovelDisplayTranslator` & `MoxhiTranslationService`)**:
  - `displaySessionKey(...)` trong `rememberTranslatedText` và `DisplayTranslateBar` phải đưa đủ `zhDisplayProvider`, `otherDisplayProvider`, `moxhiModel`, `moxhiContext`, `moxhiTermsRevision`, `qtRevision`, `appTarget` và `cacheEpoch` vào key để Compose tự hủy cache phiên và dịch lại ngay khi đổi mô hình/thuật ngữ/công cụ.
  - `WebNovel` theo dõi `MoxhiPreferences.modelChoice` (cả lúc khởi tạo qua `lastMoxhiModel` lẫn khi đang chạy) để gọi `dao.clearTranslations()` và `displayTranslator.clearMemoryCache()`.
  - `MoxhiTranslationService.switchModel()` đóng session giữ sẵn và xóa `savedTranslations` **trước** khi phát `preferences.setModelChoice(set)` để `ReaderScreen`/`WebNovel` không dịch lại dính cache cũ.

## Kiểm tra sau khi kéo code gốc (upstream merge)

1. Rà lại 5 file `Fork hook` ở bảng dưới (`Routes.kt`, `MainActivity.kt`, `LibraryScreen.kt`, `SettingsScreen.kt`, `ReaderViewModel.kt`) để đảm bảo chữ ký `factory` và thứ tự wrap container không bị trôi.
2. Chạy đủ cả 2 flavor:
   - `.\gradlew.bat testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.ui.navigation.RoutesTest"`
   - `.\gradlew.bat testFossDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.ui.navigation.RoutesTest"`
   - `.\gradlew.bat lintPlayDebug assemblePlayDebug assembleFossDebug`

- **Chỗ nối trong code gốc** (đều có comment `Fork hook (MY_CHANGES.md)`):

  | File | Chỗ nối |
  |---|---|
  | `ui/navigation/Routes.kt` | Thêm `Route.WebNovel` vào `Route`, `Route.tag`, `objectRoutes` |
  | `MainActivity.kt` | Truyền `onOpenWebNovel` vào `LibraryRoute`/`SettingsScreen`, thêm nhánh `Route.WebNovel` |
  | `ui/library/LibraryScreen.kt` | Thêm tham số `onOpenWebNovel` + 1 nút `IconButton` trên `TopAppBar` khi module bật |
  | `ui/settings/SettingsScreen.kt` | Thêm tham số `onOpenWebNovel` + 1 hàng `WebNovelSettingsRow` dưới `TextFix` |
  | `reader/ReaderViewModel.kt` | Tham số `webNovel` (mặc định null), wrap `container` trong `onCreatePublication`, gọi `enableNetwork()` sau `open()` |
  | 10 file `res/values*/strings.xml` | Thêm các chuỗi `webnovel_*` |
  | `docs/PRIVACY.md` | Mục "Web novel search query translation (fork builds)" cho `translate.googleapis.com` |

- **Đã kiểm tra** (15/12/2026):
  - `./gradlew testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` và `testFossDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` đều pass 100% (bao gồm các test mới cho cover PNG/lỗi, CDN URL, `mergeChaptersList`, `txt520 <br>`, `GB18030`, `inferQuerySourceTag` tiếng Việt đầy đủ, `parseGoogleTranslateResponse` và `MockWebServer` cho `translateViaGoogleWeb`).
  - `./gradlew lintPlayDebug` → 0 errors.
  - `./gradlew assemblePlayDev assembleFossDebug assemblePlayRelease assembleFossRelease` → build thành công cả hai APK release và xác minh `apksigner` khớp chữ ký fork ở `v0.38.0-fork.2` và `v0.38.0-fork.3`.
  - **Đã kiểm tra trên máy thật** (`SM_G991B` / `R5CR605909X`, gói `com.chmouel.liseur.dev`, 14/12/2026):
    - Cài đè `app-play-dev.apk` lên bản đang có dữ liệu v1: xác nhận `MIGRATION_1_2` giữ nguyên `5` đầu sách cũ trong `Đã lưu`.
    - Mở màn hình `Nguồn truyện mạng` từ TopAppBar, dialog cài đặt nhanh với mục `Dịch giao diện nguồn truyện` và 3 bộ chọn (`Ngôn ngữ dịch sang`, `Công cụ dịch nguồn tiếng Trung`, `Công cụ dịch tiếng Anh & nguồn khác`), `Sửa địa chỉ nguồn` (`Kiểm tra kết nối` → `Kết nối tốt (HTTP 200)` trên `sudugu520`).
    - Bật nút `Dịch hiển thị` trên `txt520` và màn chi tiết `在柯南里選擇當渣男`: hiển thị `Tiếng Việt · MoxhiMT`, tự chuyển Phồn→Giản trước khi dịch qua `MoxhiMT`, dịch tên truyện, mô tả và từng tên chương trong mục lục; bảng `web_translations` lưu cache.
    - Tìm kiếm gộp song song, đọc trực tuyến `sudugu520`/`piaotia`/`txt520` trên Readium rõ chữ không lỗi font và không ghi nhận crash trong `logcat`.
  - **Đã kiểm tra đợt `v0.38.0-fork.4` (15/12/2026 — sửa dịch mô tả, nút Xem thêm/Thu gọn & tách dịch hiển thị ưu tiên QT)**: `./gradlew testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `com.chmouel.liseur.mywebnovel.*` pass 100%, `lintPlayDebug` + `lintFossDebug` pass, `assemblePlayRelease` (`232.8 MB`) + `assembleFossRelease` (`171.6 MB`) + `apksigner` khớp chữ ký fork; trên máy thật `SM_G991B` (`com.chmouel.liseur.dev`) đã xác nhận nút `Dịch hiển thị` (`Tiếng Việt · QT Translator`) ở tab `Đã lưu` và chi tiết `Mãng hoang kỷ`.
  - **Đã kiểm tra đợt `v0.38.0-fork.5` (15/12/2026)**: `testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `com.chmouel.liseur.mywebnovel.*` (bao gồm test mới cho `getBytes` `contentLength == -1` và `escapeXml` ký tự ngoài BMP) pass 100%, `lintPlayDebug` + `lintFossDebug` 0 lỗi, `assemblePlayRelease` (`232.8 MB`) + `assembleFossRelease` (`171.6 MB`) + `apksigner` khớp chữ ký fork.
  - **Đã kiểm tra đợt tách tab Nhật ký/Đã lưu (18/12/2026)**: `.\gradlew.bat testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` pass, `assemblePlayDev` + `lintPlayDebug` thành công (0 lỗi); schema `3.json` được Room sinh đúng cột `favorite INTEGER NOT NULL DEFAULT 0`. **Chưa kiểm tra trên máy thật**: thao tác bấm bookmark ở chi tiết/danh sách, nâng cấp DB v2→v3 từ bản cài cũ và hiển thị tiêu đề 1 dòng trên màn hình hẹp.
  - **Bổ sung test logic thuần (20/12/2026)**: thêm `WebNovelModelsTest.kt` (5 test: `resolveUrl` protocol-relative/gốc/tương đối, `matchedRelativePath` host hiệu lực/host mặc định/từ chối host lạ, `fileSlugOf`/`bookKeyOf`, `extractHost`/`extractNormalizedPath`) và `WebNovelPairStateTest.kt` (5 test: `resolvePairState` — service nhận mọi ngôn ngữ, khớp chính xác/không hỗ trợ, fallback về ngôn ngữ gốc khi tag đầy đủ lỗi, bí danh `nb`↔`no`, service lỗi coi như Ready). `testPlayDebugUnitTest` 2 lớp này: pass.
  - **Chưa kiểm tra trực tiếp trên máy thật cho `fork.3`**: luồng gọi thật `translate.googleapis.com` trên mạng điện thoại (chỉ mới xác nhận qua `MockWebServer` trong unit test).

- **Bug đã phát hiện và cách sửa (`v0.38.0-fork.2` & `v0.38.0-fork.3`)**:

  | Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
  |---|---|---|
  | Hỏng EPUB khi đọc & tải đồng thời; ảnh bìa CDN bị 404 hoặc chèn nhầm HTML vào bìa; đọc `files/mywebnovel/` khi tắt nút Thư viện bị mất wrapper | Thiếu lock theo sách; `toRelativePath` cắt nhầm domain ngoài; không kiểm tra magic bytes bìa; `WebNovelFeature.wrap` chặn theo `prefs.enabled` | Khóa `Mutex` theo `bookKey` + thay file nguyên tử; kiểm tra JPEG/PNG/GIF/WebP; `saveBookAndMergeChapters` transaction; kiểm tra `importExternalBook` (`shelveBook`); `clearAllCaches` dọn sạch file chưa lên kệ; giữ nguyên URL bìa khác host; bỏ chặn `prefs.enabled` ở `WebNovelFeature` (`WebNovel.kt`, `WebNovelData.kt`, `WebNovelEpubBuilder.kt`, `WebNovelModels.kt`, `WebNovelFeature.kt`) |
  | Hủy prefetch làm chết tải chương đang đọc; RAM tăng khi mở nhiều chương; `txt520` dính đoạn; GBK sau 1 KiB lỗi; bookmark chia sẻ có `?`/`#` không khớp | Prefetch & reader chia sẻ job cha bị hủy; `renderedCache` không giới hạn; `txt520` bỏ qua `<br>`; `detectCharset` chỉ đọc 1 KiB | Dùng `scope.async` tách job cho `inFlight` và LRU 20 chương ở `WebNovelContainer`; giữ `<br>` làm `\n\n` ở `Txt520Source`; quét 4 KiB `GB18030` + giới hạn HTML 8 MB + cookie domain cha ở `WebNovelHttp`; `absUrl` cho subpage ở `Sudugu520Source`; cắt `?`/`#` qua `extractNormalizedPath` (`WebNovelContainer.kt`, `WebNovelHttp.kt`, `Txt520Source.kt`, `Sudugu520Source.kt`, `PiaotiaSource.kt`) |
  | Mất kết quả tìm kiếm khi mở chi tiết rồi quay lại; lag khi cuộn danh sách dịch hiển thị; lọc chương không khớp tên đã dịch; lỗi mạng hiện đỏ dù đã có cache | State tìm kiếm gắn trong screen con; 9 `collectAsState` lặp trên mỗi item; lọc TOC chỉ nhìn tên gốc; `refreshDetail` luôn hiện lỗi | Hoist state tìm kiếm & duyệt lên `WebNovelHost` + job ownership guard; gom `DisplayTranslateSnapshot` qua `CompositionLocal` + cache DB 5.000 dòng; lọc chương theo cả tên gốc & tên dịch, ẩn bộ lọc thừa/tab Đã lưu, silent refresh khi đã có cache, thêm nút đóng & snackbar hoàn thành tải (`WebNovelScreen.kt`, `WebNovelDetailScreen.kt`, `WebNovelDialogs.kt`, `WebNovelDisplayTranslator.kt`, `WebNovelPreferences.kt`) |
  | Tìm kiếm bằng tiếng Việt bị gãy ở bản dùng `inferQuerySourceTag` và phụ thuộc mô hình đọc sách (như MoxhiMT) | Bộ nhận diện thiếu nguyên âm có dấu Latin-1 (`à, á, è, é, ù, ú…`) và dùng `appSettings.translationProvider` | Tách `queryTranslateProvider` độc lập (mặc định `google_web` qua Google Dịch `sl=auto`, tự fallback sang app), mở rộng nhận diện toàn bộ nguyên âm tiếng Việt và thêm dropdown chọn ở Cài đặt (`WebNovelQueryTranslator.kt`, `WebNovelPreferences.kt`, `WebNovelHttp.kt`, `WebNovelSettingsSheet.kt`, `WebNovelScreen.kt`, `docs/PRIVACY.md`) |
  | Mô tả truyện dài hoặc có dòng dấu câu `……` không dịch được; mặc định cắt 3 dòng không có nút mở rộng | `multiline` gửi cả dòng `……` cho MoxhiMT gây `TranslationError.Empty` và gộp toàn bộ đoạn vào 1 timeout `12s`; `Text` giới hạn 3 dòng không có gợi ý bấm | Thêm `translateDescriptionParts` bỏ qua dòng không có chữ cái, timeout `12s` + cô lập lỗi từng đoạn, ghép `\n\n`, không cache kết quả dở; nâng lên 6 dòng kèm nhãn `Xem thêm`/`Thu gọn` (`WebNovelDisplayTranslator.kt`, `WebNovelDetailScreen.kt`, `WebNovelLogicTest.kt`, 10 `strings.xml`) |
| Tải ảnh bìa chunked có nguy cơ OOM; mất emoji/chữ Hán ngoài BMP; `!!` khi bấm Thử lại tìm kiếm; trùng lặp nhỏ nội bộ | `getBytes` kiểm tra `contentLength() > MAX` rồi gọi `body.bytes()` không giới hạn khi `-1`; `escapeXml` lọc từng `Char` làm rụng cặp surrogate; `onRetry` dùng `state.activeSearchQuery!!`; trùng `matchBookPath`/`pairStateFor` & 2 hàm chết | Dùng `readBoundedBytes` trong `getBytes`; sửa `escapeXml` duyệt theo Unicode `codePointAt`; đổi `onRetry` sang `?.let`; gom `matchedRelativePath` & `resolvePairState` (có fallback mã vùng); xóa `isSourceEnabled`/`resetSourceUrl` (`WebNovelHttp.kt`, `WebNovelEpubBuilder.kt`, `WebNovelScreen.kt`, `WebNovelModels.kt`, `*Source.kt`, `WebNovelDisplayTranslator.kt`, `WebNovelQueryTranslator.kt`, `WebNovelPreferences.kt`) |

- **Cập nhật UX (18/12/2026)**:
  - **Thư viện**: bỏ icon quả địa cầu trên TopAppBar, thêm mục "Truyện mạng" có nhãn trong menu ⋮ (và sửa mô tả `webnovel_enable_module_desc`).
  - **Chi tiết truyện**: `ensureBookSaved()` lưu sớm dòng sách khi mở màn nên bookmark/"Thêm vào kệ sách" dùng `savedBook != null` (không còn bị khóa khi mục lục chưa tải); tiêu đề rỗng dùng `webnovel_untitled_book`; mục lục rỗng hiện gợi ý đang tải/cần cập nhật; lỗi tải hiện câu thân thiện `webnovel_load_failed`/`webnovel_open_reader_failed`; lỗi tiến độ tải thay `errorMessage` thô bằng `webnovel_download_error_hint`.
  - **Tìm kiếm**: đọc trực tiếp `prefs.translateSearchQuery.value` trong coroutine (tránh trạng thái cũ), khi rỗng có gợi ý + nút bật dịch từ khóa (`webnovel_search_empty_translate_hint`/`webnovel_translate_query_enable`), giữ nút Thử lại.
  - **Danh sách nguồn**: `SourceRow` không hiện URL thô mà hiện mô tả nguồn tích hợp/tùy chỉnh; nguồn đang tắt có dòng gợi ý + snackbar khi chạm.
  - **Hộp thoại tải**: tóm tắt tổng số chương/đã tải, gom độ trễ + smart throttle vào "Tùy chọn nâng cao" thu gọn.
  - Đã thêm các chuỗi mới vào đủ 10 `strings.xml`.

- **Cách gỡ bỏ**: Xóa thư mục `app/src/main/kotlin/com/chmouel/liseur/mywebnovel/`, `app/src/test/kotlin/com/chmouel/liseur/mywebnovel/`, `app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/`, các chuỗi `webnovel_*` trong `strings.xml`, và gỡ các khối `Fork hook` ở 5 file gốc trên.

- **Lưu ý**: `ixdzs8.com` hiện trả `403 Forbidden` (Tengine WAF) khi gọi HTTP trực tiếp nên chưa đưa vào Bước 1; có thể bổ sung adapter riêng vào `WebNovelSourceRegistry` ở bước sau khi có đường truy cập/HTML mẫu.

## Sửa lỗi rà soát 18/12/2026

- Tìm kiếm gộp / dịch từ khóa: `TimeoutCancellationException` không còn bị coi là hủy tác vụ; nguồn quá 15 giây chỉ báo lỗi riêng nguồn đó, Google Dịch quá 8 giây tự dự phòng sang công cụ trong app, dịch tiêu đề/mô tả quá 12 giây trả `null` thay vì hủy hiệu ứng hiển thị (`WebNovelQueryTranslator.kt`, `WebNovelScreen.kt`, `WebNovelDisplayTranslator.kt`).
- Xóa ô tìm kiếm ở màn Nguồn tải lại danh sách nguồn đúng (`loadedSectionIndex = -1`, xóa kết quả cũ khi bắt đầu tìm) (`WebNovelScreen.kt`).
- Giữ trạng thái tìm kiếm/tab/lịch sử duyệt qua xoay màn hình bằng `WebNovelUiViewModel` + chạy job tìm/duyệt trên scope của ViewModel; các cờ hộp thoại chuyển sang `rememberSaveable` (`WebNovelScreen.kt`, `WebNovelDetailScreen.kt`, `WebNovelSettingsSheet.kt`).
- Nhận diện tiếng Nhật có Kanji + Kana ưu tiên Kana trước chữ Hán (`WebNovelQueryTranslator.kt`).
- Lọc chương theo tên đã dịch tự cập nhật khi bản dịch về (`translationRevision` trong `WebNovelDisplayTranslator.kt`, dùng ở `WebNovelDetailScreen.kt`).
- Mọi request OkHttp bị hủy theo coroutine khi rời màn hình (`WebNovelHttp.kt`).
- Xóa toàn bộ cache chạy trên scope của `WebNovel`, không bị hủy khi đóng hộp thoại (`WebNovelSettingsSheet.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` pass (thêm test nhận diện tiếng Nhật).

## Vá lỗi rà soát 21/12/2026 (nhóm trung bình)

- **Dịch hiển thị**: `inFlight` là `Flight` đếm waiter; waiter cuối bị hủy thì `deferred.cancel()` → cuộn nhanh không còn xếp hàng trăm request chờ `Semaphore(2)` hay đốt quota. `runCatching` quanh `configured.first()`/`targets()` được thay bằng try/catch giữ `CancellationException` (`WebNovelDisplayTranslator.kt`, `WebNovelQueryTranslator.kt`).
- **Chương đã cache**: thêm DAO `hasChapterContent` (`content_text IS NOT NULL`), `isChapterCached` không còn `SELECT *` kéo cả nội dung (`WebNovelData.kt`, `WebNovelContainer.kt`).
- **Parse nền**: `browse/search/detail/chapterContent` của 4 nguồn bọc `withContext(Dispatchers.IO)` để Jsoup không chạy trên Main; `WebNovelHttp` nâng GBK/GB2312 (header/khai báo) lên GB18030.
- **Chi tiết truyện**: "Thêm vào kệ" chỉ bật khi đã có mục lục (`totalCount > 0`) và `shelveBook` từ chối khi 0 chương → không còn bản nháp tên/bìa giả trong thư viện. Xóa cache/lưu kệ/xóa sách/chặn yêu thích (cả ở chi tiết lẫn danh sách) chạy trên `webNovel.scope` (`launchPersistent`), sống qua xoay màn hình.
- **Kiểm tra lại (21/12/2026)**: `Flight(deferred, waiters = 1)` được tạo trước `putIfAbsent` (creator giữ chỗ từ đầu, không còn khe hủy nhầm); `leaveFlight(cacheKey, flight)` gỡ `inFlight` ngay khi hủy để LAZY flight bị hủy không để lại entry chết.
## Phân trang, dạng lưới, tải TXT & lỗi màn hình tắt (24/12/2026)

- **Phân trang danh sách duyệt**: `WebNovelSource.browse(client, baseUrl, sectionId, pagePath)` trả `WebNovelBrowsePage(items, nextPagePath)`; `nextPagePath` tương đối theo `baseUrl` (hoặc URL tuyệt đối khác host), `null` khi hết trang.
  - `sudugu520`: `.page a` có chữ `下一页` (`/zuixin/2.html`…), trang cuối là `<li>下一页</li>` không có `a` → dừng.
  - `piaotia`: `#pagelink a.next` (xếp hạng/mới `/booktop*/0/N.html`, hoàn thành `/modules/article/index.php?fullflag=1&page=N`); page sâu có thể bị site trả 404 → footer báo lỗi + Thử lại.
  - `txt520`: `.page a` "下一页" (`/ranking/index_2.html`, `/latest/index_2.html`); tab **Mới** giờ dùng `/latest/` thay trang chủ.
  - `xszj`: trang chủ 20 sách và `/t/week` 102 sách không phân trang → `nextPagePath = null`.
  - `WebNovelScreen`: `loadBrowse` đặt lại `nextPagePath`/`loadingMore`/`loadMoreError`, hủy `loadMoreJob`; `loadMore()` khử trùng theo `bookPath`, dừng nếu `nextPagePath` lặp lại; `derivedStateOf` trên `LazyListState`/`LazyGridState` gọi khi còn ≤ 4 mục cuối; lỗi không tự thử lại cho tới khi bấm **Thử lại**.
- **Dạng xem lưới**: `WebNovelPreferences.gridView` (`grid_view`, mặc định `false`) − nút `Dashboard`/`ViewAgenda` trên TopAppBar màn chính và màn duyệt; `LazyVerticalGrid(Adaptive(104.dp))` dùng `NovelSummaryCard` / `SavedBookCard` cho kết quả tìm kiếm gộp, duyệt nguồn, Nhật ký, Đã lưu. Hộp thoại/nút thao tác từng sách (bookmark, hủy tải…) vẫn ở dạng danh sách.
- **Tải TXT**:
  - `WebNovelSource.txtDownload(...)` mặc định `null`; `sudugu520` (tag `TXT_DOWNLOAD`) đọc `/…/txt.html` lấy các phần `/txt/?id=…&p=…`; `txt520` đọc trang chi tiết tìm link `DownSys`, trang tải tìm `a#downurl` (`../doaction.php?...`, cần đúng Referer trang tải).
  - `WebNovelHttp.getFileBytes(url, maxBytes, referer)` (tối đa `MAX_DOWNLOAD_BYTES = 64 MB`) trả bytes hoặc ném `WebNovelHttpException`, dùng chung `executeWithCancel`.
  - `WebNovelTxtExport.kt`: `WebNovelTxtExporter` tải tuần tự (nghỉ `offlineDelaySeconds` giữa các phần), giải mã `ImportTextDecoder`, với sudugu bỏ header `《…》/作者/来源/网址` lặp mỗi phần rồi ghép `\n\n`, lưu UTF-8 vào thư mục Tải về (`MediaStore.Downloads` API 29+, `getExternalFilesDir(DOWNLOADS)` API 26–28), chia chương bằng `ImportChapterSplitter` (pattern `N.Tên`/`第…章` cho sudugu), dọn bằng `ImportCleaner` theo `MyImport.prefs.cleanOptions`, dựng EPUB `files/myimport/<sha256>.epub` (`urn:myimport:<sha256>`) và `importExternalBook` lên kệ.
  - State `TxtExportState`/`TxtExportStatus` giữ ở `WebNovel.txtExports` (job theo `bookKey`, xoá khi xóa sách); `WebNovelDetailScreen` hiện nút **Tải file TXT** khi nguồn có tag `TXT_DOWNLOAD`, thẻ tiến độ/hủy, thẻ lỗi + Thử lại, hộp thoại xong có **Mở trong trình đọc** (`ReaderActivity.intent(url = bookUrl, id = bookUrl)`).
- **Sửa trang đứng ở chỗ cũ sau khi tắt màn hình nghe bản dịch**: nguyên nhân là khi `TranslatedPages.follow` áp swap trên trang dịch (nhất là lúc thức dậy với nhiều swap tồn), DOM reflow/scroll làm `nav.currentLocator` phát vị trí mới không có marker → bị phân loại `READER_MOVEMENT` → `followDetached = true`; effect follow kiểm tra `followDetached` sau các truy vấn JS nên bỏ lượt di chuyển, trang ở nguyên chỗ cũ.
  - `TranslatedPages.follow` thêm `onRewritten` gọi ngay khi `rewritten` khác rỗng.
  - `ReaderScreen` ghi `translationRewrittenAt` lúc `onRewritten`; trong vòng collect vị trí, `seenReaderMoves` đếm `moves.generation() - appMoves` đã thấy, coi một emission không marker là của người đọc chỉ khi số này tăng (lật trang/kéo/link); bộ lọc `shouldDetachFollow` (`ReadAloudAway.kt`) bỏ qua emission `READER_MOVEMENT/LOCAL_JUMP` không marker trong 1,5s sau rewrite nếu không có lượt người đọc mới (vẫn tách khi người đọc lật trang/kéo chạm thật, kể cả khi rewrite xen giữa lúc phát move và lúc emission về).
  - `ON_START` vẫn đặt `followDetached = false`, đồng thời gọi `requestReturn()` khi phiên đang phát và có utterance để effect "quay về giọng đọc" (bỏ qua cờ detached) kéo trang về đúng câu hiện tại, kể cả khi giọng đã sang chương khác trong lúc tắt màn hình.
- Test: `WebNovelSourcesTest` (next page + parse TXT + `getFileBytes`), `WebNovelTxtExportTest`, `ReadAloudAwayTest`. Chưa kiểm tra trên máy thật.

## Vá lỗi rà soát 24/12/2026 (sau đợt phân trang/lưới/TXT)

- **Lọc nội dung TXT**: `WebNovelHttp.getFileBytes` từ chối ngay `Content-Type` HTML/XML/archive (`text/html`, `application/xhtml+xml`, `application/zip`…); `WebNovelTxtExporter.isTxtPayload(bytes)` tiếp tục chặn theo nội dung (`<!doctype html`, `<html`, `<?xml`, `<script`, `PK`, `Rar!`, gzip, 7z) trước khi giải mã — tránh lưu trang chống hotlink/ZIP rác thành `.txt` và dựng EPUB hỏng khi server trả HTTP 200.
- **Hủy/xóa giữa chừng**: `WebNovel.startTxtExport` chỉ cập nhật `txtExports` khi `txtExportJobs[bookKey] === self` (dưới `txtExportLock`, tuần tự với `cancelTxtExport`/`clearTxtExport`); `export` kiểm `ensureActive()` trước/sau mỗi phần, trước khi ghi TXT và trước/sau dựng EPUB.
- **Chống lặp trang**: `BrowseSourceState.visitedPagePaths` (reset ở `loadBrowse`) chặn `nextPagePath` đã thăm, dừng nếu trang trả toàn trùng (`appended.isEmpty()`); cả 3 nguồn bỏ qua `href` rỗng, `javascript:` và `#`; thanh trên màn chính ẩn nút Lưới/Danh sách ở tab Nguồn.
- **Tải TXT đúng truyện**: `Sudugu520Source.parseTxtDownload(..., bookId)` lọc link `/txt/?...id=<bookId>` theo id sách; `Txt520Source` nhận cả nút `TXT下載` (phồn thể) trong fallback.
- **Mở sách TXT đã nhập**: `TxtExportState` tách `bookUrl` (`imported.openableUri() ?: fileEpub`) và `bookId` (`imported.url`) để `ReaderActivity.intent` mở đúng khi `importExternalBook` khớp sách đã có trên kệ; nút **Tải file TXT** khóa tới khi `savedBook != null`.
- **Tối ưu nhỏ**: `parseBrowsePage` của `sudugu520`/`piaotia`/`txt520` dùng lại `Document` đã parse thay vì parse HTML hai lần.
- Test bổ sung: `isTxtPayload` (HTML/XML/ZIP/RAR/gzip/UTF-8/GB18030/BOM), lọc id ở `sudugu520`, next link `javascript:`. Chạy `:fork-core:testDebugUnitTest` + `testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.reader.ReadAloudAwayTest"` — BUILD SUCCESSFUL.
