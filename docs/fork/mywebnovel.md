# mywebnovel — Nguồn truyện mạng, tìm kiếm gộp & đọc online/offline

## Nguồn truyện mạng (`mywebnovel`) — đã nối, đã xác nhận trên máy thật

- **Mục đích**: Kéo truyện chữ từ các nguồn web vào đọc trực tuyến ngay trên trình đọc Readium sẵn có (hưởng trọn MoxhiMT dịch trang/song ngữ/thuật ngữ, `mytextfix` sửa từ/dọn rác, `mytts` đọc to, highlight, bookmark) hoặc tải offline thành file `.epub` đưa lên kệ sách Liseur.

- **Cách chạy**:

  ```
  Library TopAppBar (hoặc Cài đặt → Nguồn truyện mạng)
    └─ WebNovelHost (Route.WebNovel)
         ├─ WebNovelHomeScreen: Tìm kiếm gộp song song (+ dịch từ khóa sang ngôn ngữ nguồn)
         │    ├─ Lọc theo ContentType / SourceLanguage / SourceTag + nút Ẩn nguồn 18+
         │    ├─ Chỉ hiện nguồn có kết quả (≥ 1) với header thu gọn/mở rộng
         │    ├─ Tab Nguồn: bật/tắt từng nguồn, sửa domain dự phòng (tự đè khi app cập nhật URL mới),
         │    │    kiểm tra kết nối, reset toàn bộ nguồn, dán link trực tiếp, duyệt từng nguồn
         │    └─ Tab Đã lưu: danh sách truyện đã mở/tải trong mywebnovel.db
         └─ WebNovelDetailScreen: bìa, tác giả, tóm tắt, mục lục (lọc nhanh + đảo thứ tự)
              ├─ Đọc trực tuyến → tạo EPUB khung ở files/mywebnovel/<slug>.epub → ReaderActivity
              │    └─ ReaderViewModel wraps container bằng WebNovelContainer:
              │         - networkAllowed = false lúc open() (TextFix / PositionsService không gọi mạng)
              │         - networkAllowed = true sau open(): nạp on-demand + tải trước N chương cuốn chiếu
              │           (mặc định 3 chương, nghỉ 8s/chương; lỗi mạng không lưu cache rác)
              └─ Tải offline → WebNovelDownloader (App-scoped, SmartThrottlePolicy mặc định 1s + random backoff)
                   → cập nhật EPUB nguyên tử (giữ nguyên href chương cũ & dc:identifier) → đưa lên kệ Library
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
  | `WebNovelSourceRegistry.kt` | Danh sách nguồn cài sẵn và khớp URL dán trực tiếp |
  | `WebNovelPreferences.kt` | `SharedPreferences("mywebnovel")` + logic `resolveEffectiveBaseUrl` (tự đè domain tùy chỉnh khi app cập nhật `defaultBaseUrl`) |
  | `WebNovelData.kt` | Entities `WebBookEntity`/`WebChapterEntity`/`WebTranslationEntity`, DAO và Room DB riêng `mywebnovel.db` (v2, `MIGRATION_1_2`) |
  | `WebNovelEpubBuilder.kt` | Đóng gói EPUB 3 nguyên tử với `href` và `dc:identifier` cố định theo `(sourceId, bookPath, chapterIndex)` |
  | `WebNovelContainer.kt` | `Container<Resource>` cho Readium: chặn mạng lúc `open()`, `length()` trả ước lượng không chặn, tải on-demand + sliding window prefetch |
  | `WebNovelFeature.kt` | Điểm nối gọi từ `ReaderViewModel`, chỉ bọc sách nằm trong `files/mywebnovel/` |
  | `WebNovelDownloader.kt` | Bộ tải offline phạm vi app (50 chương kế / từ X→Y / toàn bộ), giữ tiến độ qua xoay màn hình & rời màn hình |
  | `WebNovel.kt` | Singleton `WebNovel.get(context)` quản lý DB (kèm `MIGRATION_1_2`), tải/gộp mục lục không làm dịch `href` cũ, dọn cache |
  | `WebNovelQueryTranslator.kt` | Dịch từ khóa tìm kiếm sang ngôn ngữ nguồn bằng dịch vụ đa chiều sẵn có trong app (bỏ qua `moxhimt`, tránh dịch thừa khi cùng chữ viết) |
  | `WebNovelDisplayTranslator.kt` | Dịch hiển thị tên truyện, mô tả và tên chương cuốn chiếu (`Semaphore(2)`), chuyển Phồn→Giản cho MoxhiMT, tách chọn công cụ tiếng Trung vs tiếng Anh/khác, cache bộ nhớ + `web_translations` |
  | `WebNovelDialogs.kt` | Hộp thoại Sửa nguồn (test kết nối/khôi phục), Dán link, Reset nguồn, Xác nhận xóa cache, Chọn khoảng tải |
  | `WebNovelSettingsSheet.kt` | `WebNovelSettingsRow` (trong Cài đặt) và hộp thoại Cài đặt nhanh (⚙) |
  | `WebNovelDetailScreen.kt` | Trang Chi tiết truyện + mục lục lọc nhanh/đảo thứ tự + thanh tiến độ tải + mở trình đọc |
  | `WebNovelScreen.kt` | `WebNovelHost`, Tìm kiếm gộp song song (chỉ hiện nguồn ≥1 kết quả, thu gọn/mở rộng), Duyệt nguồn, Tab Nguồn/Đã lưu |

- **Bất biến cần giữ**:
  - `WebNovelContainer` tuyệt đối **không** gọi mạng trong `length()` hoặc trước khi `enableNetwork()` được gọi sau `publicationOpener.open(...)`.
  - Khi làm mới mục lục (`mergeChapters`), không bao giờ thay đổi `chapterIndex` / `href` của các chương đã có và luôn giữ nguyên `urn:mywebnovel:$sourceId:$bookPath`.
  - Chương lỗi mạng / HTML rỗng **không bao giờ** ghi vào `web_chapters.content_text`.
  - Tách biệt hoàn toàn `onlineDelaySeconds` (mặc định 8s) và `offlineDelaySeconds` (mặc định 1s).

## Kiến trúc & Quy tắc kỹ thuật chi tiết

1. **Thứ tự bọc Container trong `ReaderViewModel.onCreatePublication`**:
   `WebNovelContainer` phải bọc `container` **trước** `MoxhiScriptConversion.wrapIfTraditional(...)` và `TextFixFeature.wrap(...)`. Nhờ đó mọi chương tải động khi đọc online vẫn tự động đi qua lớp chuyển Phồn → Giản của MoxhiMT và lớp sửa từ / dọn rác của `mytextfix`.
2. **Chống treo máy khi mở sách (`networkAllowed` & `length()`)**:
   - Trong lúc `publicationOpener.open(...)` chạy, Readium và `PositionsService` / `TextFix` có thể đọc thử tài nguyên hoặc quét kích thước các mục reading order. `networkAllowed` giữ `false` để mọi chương chưa tải trả placeholder cục bộ tức thì; ngay sau khi `open(...)` trả về mới gọi `enableNetwork()`.
   - `length()` trên `ChapterResource` **không** được `suspend` chờ mạng: đã có cache thì trả đúng kích thước bytes thật, chưa có thì trả kích thước ước lượng (`OEBPS/ch_XXXXX.xhtml` ~4 KB).
3. **Định danh EPUB & Ghi nguyên tử (`WebNovelEpubBuilder`)**:
   - `<dc:identifier>` cố định theo `urn:mywebnovel:$sourceId:$bookPath` và mỗi chương giữ nguyên `OEBPS/ch_%05d.xhtml` (1-based từ `chapterIndex`).
   - `mergeChapters` chỉ giữ index cũ và nối thêm chương mới vào cuối (hoặc chỉ đồng bộ tiêu đề chương nếu giữ nguyên vị trí) — tuyệt đối không đánh số lại index đã có để không làm lệch bookmark, highlight và cache dịch của Readium.
   - `buildEpub(...)` ghi ra file `.tmp` trong `files/mywebnovel/` rồi `renameTo(...)` sang file đích để tránh hỏng file EPUB nếu người dùng tắt app giữa chừng.
4. **Chống tải trùng & Xử lý chương lỗi (`WebNovelContainer` & `WebNovel`)**:
   - Các yêu cầu tải cùng `(bookKey, chapterIndex)` dùng chung một `Deferred` trong `inFlight: ConcurrentHashMap<Int, Deferred<String?>>` (gắn cờ chống race cả khi vừa đọc online vừa chạy prefetch hay tải offline).
   - Khi tải mạng lỗi hoặc HTML trả nội dung rỗng: chỉ trả về trang XHTML báo lỗi tạm thời cho lần đọc đó, **tuyệt đối không** lưu vào `web_chapters.content_text` để lần mở lại vẫn thử tải lại từ web.
5. **Tách nhịp đọc online và tải offline (`WebNovelDownloader` & `SmartThrottlePolicy`)**:
   - **Đọc online**: chỉ dùng `onlineDelaySeconds` (mặc định `8s`, chỉnh `0–15s`) cho vòng lặp prefetch cuốn chiếu `N` chương kế (`onlinePrefetchCount`, mặc định `3` chương) tính từ chương đang đọc hiện tại. Hủy `prefetchJob` cũ mỗi khi chuyển chương.
   - **Tải offline**: `WebNovelDownloader` chạy trên Application scope của singleton `WebNovel` để giữ nguyên tiến độ khi xoay màn hình hoặc rời khỏi màn chi tiết; dùng `offlineDelaySeconds` (mặc định `1s`) kết hợp `SmartThrottlePolicy` (mặc định bật): thêm jitter ±25% quanh delay nền, gặp HTTP `403`/`429`/`503` hoặc timeout thì tăng delay theo hàm mũ + ngẫu nhiên và tôn trọng header `Retry-After`, đồng thời tự tạm dừng an toàn nếu lỗi liên tiếp 3 chương để tránh bị web khóa IP.
6. **Cơ chế domain dự phòng (`WebNovelPreferences.resolveEffectiveBaseUrl`)**:
   - Khi người dùng sửa domain tay cho một nguồn, app lưu kèm `savedDefaultBaseUrl`. Nếu phiên bản app mới thay đổi `source.defaultBaseUrl` khác với `savedDefaultBaseUrl`, override cũ tự động bị xóa để tránh kẹt domain chết cũ.
7. **HTTP, Cookie & Charset (`WebNovelHttp`)**:
   - `InMemoryCookieJar` giữ cookie theo host trong bộ nhớ để các site EmpireCMS/Jieqi redirect sau `POST` tìm kiếm hoạt động bình thường.
   - `detectCharset(...)` ưu tiên `Content-Type` header → quét 1 KiB đầu tìm `<meta charset=...>` → fallback theo nguồn (ví dụ `piaotia` dùng GBK và `encodeGbk(...)` khi tìm kiếm).
   - Giữ `HttpHtmlResponse` ở visibility `public` khớp với signature `getHtml`/`postForm`.
8. **Dịch hiển thị giao diện nguồn truyện (`WebNovelDisplayTranslator` & `web_translations`)**:
   - Hai bộ chọn công cụ tách biệt (`zhDisplayProvider` cho nguồn tiếng Trung và `otherDisplayProvider` cho tiếng Anh & nguồn khác) + `displayTargetLang` (`""` = theo `AppSettings.translationTarget`).
   - Chính sách ưu tiên (`selectDisplayServiceIds`): nguồn Trung → Việt ở chế độ Tự động ưu tiên `moxhimt` trên máy; nguồn Anh/khác hoặc Trung → không phải Việt tự loại `moxhimt` (vì 1 chiều Trung→Việt) và ưu tiên công cụ đa chiều theo thứ tự `appDefaultProvider` → `"mlkit"` → `ServerSettings.DEVICE_TRANSLATION_PROVIDER` (`"device"`) → `"gemini"` → `ServerSettings.SERVER_PROVIDER` (`"openai"`). Lưu ý ID server trong Liseur là `"openai"`, không phải `"server"`.
   - Tiền xử lý Phồn → Giản (`mymoxhimt/trad_simp.txt` qua `MoxhiTextConverter.convertText`) trước khi gửi vào `MoxhiTranslationService` để tiêu đề/mô tả Phồn thể (như `txt520.com`) dịch chuẩn.
   - Dịch cuốn chiếu theo khung nhìn (`rememberTranslatedText` + `LaunchedEffect`), giới hạn đồng thời `Semaphore(2)`, chống trùng bằng `inFlight`, cache 2 tầng: bộ nhớ phiên (tránh nháy chữ khi cuộn `LazyColumn`) + bảng Room `web_translations` (khóa SHA-256 của `(engineIdentity, sourceLang, targetLang, text)` nên đổi mô hình MoxhiMT tự tách cache cũ).
   - Nâng cấp DB `mywebnovel.db` v1 → v2 bắt buộc dùng `MIGRATION_1_2` (tuyệt đối không `fallbackToDestructiveMigration`), bảo toàn toàn bộ sách/chương đã lưu; `clearAllCaches()` xóa đồng thời `web_translations` và cache bộ nhớ.

## Hướng dẫn thêm nguồn truyện mới (tránh bug)

1. Tạo object mới implement `WebNovelSource` trong `app/src/main/kotlin/com/chmouel/liseur/mywebnovel/`.
2. Khai báo đủ `contentType`, `language`, `tags` và `isNsfw` (để bộ lọc tag và công tắc `Ẩn nguồn 18+` tự hoạt động đúng).
3. Chuẩn hóa mọi URL sách/chương qua `toRelativePath(...)` và `resolveUrl(...)`, đồng thời cài `matchBookPath(url, effectiveBaseUrl)` sao cho khớp **cả** `effectiveBaseUrl` (domain người dùng sửa) **lẫn** `defaultBaseUrl`.
4. Kiểm tra cấu trúc mục lục và trang chương trên truyện dài (>1.000 chương):
   - Nếu web **phân trang mục lục** (`p-2.html#dir` như `sudugu520`), lặp lấy đủ mọi trang mục lục, resolve link tương đối theo URL thư mục sách (không phải gốc domain) và khử trùng theo `chapterPath`.
   - Nếu web chia 1 chương thành nhiều trang con (`-2.html`, `-3.html` như `sudugu520`), nối vòng lặp lấy đủ các trang trước khi trả text sạch.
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
- **Xóa cache dịch khi đổi mô hình (`WebNovelDisplayTranslator` & `MoxhiTranslationService`)**:
  - `displaySessionKey(...)` trong `rememberTranslatedText` và `DisplayTranslateBar` phải đưa đủ `moxhiModel`, `moxhiContext`, `moxhiTermsRevision`, `appProvider`, `appTarget` và `cacheEpoch` vào key để Compose tự hủy cache phiên và dịch lại ngay khi đổi mô hình/thuật ngữ/công cụ.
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

- **Đã kiểm tra** (14/12/2026):
  - `.\gradlew.bat testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.ui.navigation.RoutesTest"` → pass (`WebNovelEpubBuilderTest`: 1, `WebNovelLogicTest`: 8, `WebNovelSourcesParserTest`: 3, `RoutesTest`: 21; 0 failed, 0 skipped).
  - `.\gradlew.bat testFossDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.ui.navigation.RoutesTest"` → pass (33 tests, 0 failed, 0 skipped).
  - `.\gradlew.bat lintPlayDebug` → 0 errors.
  - `.\gradlew.bat assemblePlayDebug assembleFossDebug assemblePlayDev` → build thành công các APK `play` (`debug`, `dev`) và `foss`.
  - **Đã kiểm tra trên máy thật** (`SM_G991B` / `R5CR605909X`, gói `com.chmouel.liseur.dev`):
    - Cài đè `app-play-dev.apk` lên bản đang có dữ liệu v1: xác nhận `MIGRATION_1_2` giữ nguyên `5` đầu sách cũ trong `Đã lưu`.
    - Mở màn hình `Nguồn truyện mạng` từ TopAppBar, dialog cài đặt nhanh với mục `Dịch giao diện nguồn truyện` và 3 bộ chọn (`Ngôn ngữ dịch sang`, `Công cụ dịch nguồn tiếng Trung`, `Công cụ dịch tiếng Anh & nguồn khác`, dropdown liệt kê đủ `This phone`, `MoxhiMT`, `Google on this phone`, `Gemini`, `Server`), `Sửa địa chỉ nguồn` (`Kiểm tra kết nối` → `Kết nối tốt (HTTP 200)` trên `sudugu520`).
    - Bật nút `Dịch hiển thị` trên `txt520` và màn chi tiết `在柯南里選擇當渣男`: hiển thị `Tiếng Việt · MoxhiMT`, tự chuyển Phồn→Giản trước khi dịch qua `MoxhiMT`, dịch tên truyện, mô tả và từng tên chương trong mục lục (`Chương 1:`…), kèm dòng chữ gốc nhỏ bên dưới; kéo `mywebnovel.db` xác nhận bảng `web_translations` lưu `13` bản dịch cache.
    - Tìm kiếm gộp song song với `"1997"` trả về kết quả từ cả 3 nguồn (`sudugu520`, `piaotia`, `txt520`) và thu gọn/mở rộng được từng nhóm nguồn.
    - `sudugu520` (UTF-8): duyệt, mở chi tiết `谁说我不是正经冒险者` (774 chương), đọc trực tuyến trên Readium (`ReaderActivity`), xác nhận tự tải trước cuốn chiếu 3 chương kế (`0..3` = 4 chương, giãn cách `8s`) và tạo `.epub` tại `files/mywebnovel/`, thử tải offline 50 chương và tạm dừng (`Đã tạm dừng 7 / 50`), đảo thứ tự mục lục.
    - `piaotia` (GBK): duyệt và mở `莽荒纪` (1457 chương), đọc `第一章 地府` trên Readium rõ chữ tiếng Trung không lỗi font.
    - `txt520` (UTF-8): duyệt bảng xếp hạng và mở đọc `在柯南里選擇當渣男` trên Readium rõ chữ (lưu ý một số truyện cũ trên chính server `txt520.com` như `/kehuan/43947.html` bản thân HTML gốc đã lẫn byte `\xef\xbf\xbd`).
    - `adb logcat -d -s AndroidRuntime:E` không ghi nhận crash nào từ `com.chmouel.liseur.dev`.
  - **Chưa kiểm tra trên máy thật**: xoay màn hình khi đang đọc/tải, luồng dịch hiển thị trực tiếp với nguồn tiếng Anh thực tế (vì 3 nguồn Bước 1 đều là tiếng Trung), và bật checkbox `Dịch từ khóa theo ngôn ngữ nguồn` với từ khóa tiếng Việt thực tế.

- **Cách gỡ bỏ**: Xóa thư mục `app/src/main/kotlin/com/chmouel/liseur/mywebnovel/`, `app/src/test/kotlin/com/chmouel/liseur/mywebnovel/`, `app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/`, các chuỗi `webnovel_*` trong `strings.xml`, và gỡ các khối `Fork hook` ở 5 file gốc trên.

- **Lưu ý**: `ixdzs8.com` hiện trả `403 Forbidden` (Tengine WAF) khi gọi HTTP trực tiếp nên chưa đưa vào Bước 1; có thể bổ sung adapter riêng vào `WebNovelSourceRegistry` ở bước sau khi có đường truy cập/HTML mẫu.
