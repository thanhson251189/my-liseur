# mypretranslate — Dịch trước N chương & Toàn bộ sách chạy nền

## Tên tính năng — trạng thái (đã nối, đã pass unit test JVM)

- **Mục đích**: Khi đọc truyện dài hoặc nghe đọc to bằng MoxhiMT trên máy, `PageTranslation` mặc định chỉ dịch trước `12` câu (~1–2 màn hình) nên lật qua chương mới rất dễ khựng chờ dịch. Module `mypretranslate` bổ sung tùy chọn:
  1. **Dịch trước N chương cuốn chiếu (mặc định tắt từ 18/12/2026, `N = 5`, chỉnh `1..20`)**: dịch nốt phần còn lại của chương đang đọc và tự động dịch tiếp `N` chương kế tiếp; tự trượt cửa sổ khi lật sang chương mới và nhường ưu tiên tuyệt đối cho trang đang xem.
  2. **Dịch toàn bộ sách chạy nền**: chạy qua Foreground Service `PreTranslateService` (`dataSync`), xuất phát từ chương đang đọc trở đi rồi vòng lại các chương đầu để chương sắp đọc xong trước, giữ sống khi chuyển app hoặc tắt màn hình, hỗ trợ Tạm dừng / Tiếp tục / Dừng.
  3. **Bảo vệ dịch vụ tốn phí (mặc định bật)**: chỉ tự chạy nền với công cụ dịch trên máy (`destination == null`, tức MoxhiMT / ML Kit), tránh tự gọi API trả phí trừ khi người dùng chủ động tắt công tắc bảo vệ.
  4. **Lưu cache cho truyện web chưa lên kệ (`mywebnovel`) & sách ngoài thư viện**: giữ bản dịch câu và mode trang cho file EPUB tồn tại trong `files/mywebnovel/` (tự dọn khi xóa truyện web đó), đồng thời bọc `AppContainer.pageTranslations` bằng `SessionFallbackPageTranslationCache` theo `stamp` để cả EPUB mở ngoài không thuộc thư viện cũng không mất bản dịch khi bấm Ngừng rồi bật lại với cùng mô hình.

- **Cách chạy**:
  ```
  ReaderScreen (đang bật dịch trang, chờ preTranslateIdentity sẵn sàng)
    ├─ pageTranslation.state == Translating ──▶ PreTranslateController.setVisiblePageBusy(true)
    │                                           (luồng nền nhường trước khi gọi translator)
    └─ LaunchedEffect(chương hiện tại, mode, N, onDeviceOnly, identityKey)
         ├─ mode = AHEAD_CHAPTERS ──▶ PreTranslateController dùng WeakReference publication đang mở
         │     duyệt [k .. min(k + N, last)]:
         │     (bỏ qua chương WebNovelContainer chưa cache và báo số chương bỏ qua)
         │     ──▶ preTranslateChapter ──▶ lưu bản dịch thô vào SavedTranslations
         └─ mode = WHOLE_BOOK ──▶ PreTranslateService (FGS dataSync, WakeLock 6h)
               mở TranslationPublicationOpener (có overlay WebNovelFeature + MoxhiScript + TextFix)
               duyệt [k .. last] + [0 .. k-1] ──▶ lưu vào SavedTranslations
  ```
  `PageTranslation` và Đọc to (TTS) đọc trực tiếp hit từ `SavedTranslations`, nên lật trang sang chương đã dịch trước là hiện bản dịch ngay lập tức; `TextFix`, song ngữ và in nghiêng vẫn áp dụng động bình thường vì cache lưu bản dịch thô.

- **File mới** (`app/src/main/kotlin/com/chmouel/liseur/mypretranslate/`):

  | File | Việc |
  |---|---|
  | `PreTranslatePlan.kt` | Thuần JVM: enum chế độ, tính danh sách chương (`orderedChapterIndices`), `Paused(resumePosition, anchorChapterIndex)`, kiểm tra on-device, lọc file EPUB `mywebnovel`, khóa định danh không phụ thuộc chế độ hiển thị, phân loại lỗi |
  | `PreTranslatePreferences.kt` | `SharedPreferences` riêng `mypretranslate` dùng chung `StateFlow` (chế độ mặc định `OFF`, `N = 5`, `onDeviceOnly = true`) |
  | `PreTranslateEngine.kt` | Coroutine engine `preTranslateChapter` dịch từng câu trong 1 chương, nhường theo `visiblePageBusy`, hủy sạch khi đổi identity mà không cộng dồn sai bộ đếm |
  | `PreTranslateController.kt` | Singleton `PreTranslate.get`: điều phối bằng `stateLock` & `activeJob === ownerJob`, `suppressedBookUrl` tôn trọng Pause/Stop, Pause / Resume giữ bộ đếm & cắt prefix đã xong, `stopForBook` |
  | `PreTranslateService.kt` | Foreground Service `dataSync` giữ tiến trình dịch toàn bộ sách khi tắt màn hình hoặc đổi app (WakeLock 6h, guard `inForeground` khi Pause/Stop), kèm notification Tạm dừng / Dừng |
  | `PreTranslateUi.kt` | Card cài đặt `PreTranslateSettingsGroup` (dùng `SegmentedChoiceRow`/`Segment`, nút Đóng khi hoàn thành, thông báo số chương bỏ qua) và thanh trạng thái `PreTranslateReaderStrip` (hiện lý do lỗi khi dừng) |
  | `SessionFallbackPageTranslationCache.kt` | Lớp bọc cache trong RAM theo `stamp` đơn điệu (`stamp > current`) cho `AppContainer.pageTranslations` để sách chưa nhập thư viện vẫn giữ bản dịch khi Ngừng → bật dịch lại, và tự xóa khi cache gốc đổi `stamp` |
  | `PreTranslateReaderHooks.kt` | `PreTranslateReaderHooks(...)`: khối wiring của reader (theo dõi chương hiện tại, trạng thái trang bận, `syncReaderWindow` / `stopAheadForBook`, dọn khi rời trang) tách khỏi `ReaderScreen` để hàm đó nằm dưới giới hạn 64 KB method của JVM |

  Test: `app/src/test/kotlin/com/chmouel/liseur/mypretranslate/PreTranslateTest.kt`, `app/src/test/kotlin/com/chmouel/liseur/mypretranslate/PageTranslationBackfillTest.kt`.

- **Chỗ nối trong code gốc** (đều có comment `Fork hook (MY_CHANGES.md)`):

  | File | Chỗ nối |
  |---|---|
  | `AndroidManifest.xml` | Khai báo `<service>` `PreTranslateService` (`foregroundServiceType="dataSync"`) |
  | `AppContainer.kt` | `present = mywebnovel.translationPresentUrls(context, database.bookDao())` (1 dòng, 2 chỗ) — logic giữ cache cho file EPUB trong `files/mywebnovel/` ở file fork `mywebnovel/TranslationPresence.kt`; chia sẻ `sessionFallbackCaches` theo `bookUrl`, và gọi `TranslationSettingsTracker.notifyCacheCleared()` trong `clearBookTranslations` |
  | `translate/WholeBookPublication.kt` | Gọi `WebNovelFeature.wrap` trong `onCreatePublication` để dịch nền đọc được các chương web đã tải offline |
  | `translate/TranslationSettingsScreen.kt` | Chèn `PreTranslateSettingsGroup()` trước `WholeBookTranslationsGroup()` |
  | `reader/ReaderScreen.kt` | Gọi `PreTranslateReaderHooks(...)` (khối wiring nằm trong `mypretranslate/PreTranslateReaderHooks.kt`), vẽ `PreTranslateReaderStrip` phía trên `PageBar`, và bật `backfillSkipped = true` cho `PageTranslation` |
  | `translate/PageTranslation.kt` | Thêm cờ `backfillSkipped` lưu lại các câu bị nhảy cóc trong cùng chương (tối đa `120` câu) để dịch bù ngay khi cuộn ngược lên vùng nhìn thấy hoặc khi cửa sổ trước mắt đã xong |
  | `reader/PageSwaps.kt` | Neo phần tử khối đầu tiên đang hiện trên màn hình ở chế độ cuộn dọc (`window.scrollY > 0`) để khi các đoạn bị lấp phía trên dài ra, khung nhìn không bị nhảy chữ |
  | 10 file `res/values*/strings.xml` | Các chuỗi `pretranslate_*` |

- **Đã kiểm tra** (`v0.38.0-fork.2`, 14/12/2026):
  - `./gradlew testPlayDebugUnitTest --tests "com.chmouel.liseur.mypretranslate.*"` và `testFossDebugUnitTest` đều pass 100%, `lintPlayDebug` 0 lỗi, `assemblePlayRelease` + `assembleFossRelease` thành công.
  - **Cơ chế lấp câu bị nhảy cóc trong chương (`v0.38.0-fork.4`, 15/12/2026)**: `testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `PageTranslationTest`, `PageSwapsTest` và `com.chmouel.liseur.mypretranslate.*` (`PageTranslationBackfillTest`) pass 100%; `lintPlayDebug`, `lintFossDebug`, `assemblePlayRelease` (`232.8 MB`), `assembleFossRelease` (`171.6 MB`) + `apksigner` pass trong đợt phát hành `v0.38.0-fork.4`.
  - **Đợt `v0.38.0-fork.5` (15/12/2026)**: dọn `lateinit var launched` thừa trong `PreTranslateController.startJobLocked`; pass `testPlayDebugUnitTest` + `testFossDebugUnitTest`, `lintPlayDebug` + `lintFossDebug`, `assemblePlayRelease` (`232.8 MB`) + `assembleFossRelease` (`171.6 MB`) + `apksigner`.
  - **Đợt `v0.39.0-fork.6` (17/12/2026)**: đồng bộ nền upstream `v0.39.0`. `ReaderScreen` vượt giới hạn 64 KB method sau merge, nên khối wiring được tách sang `PreTranslateReaderHooks.kt` (cùng effect, cùng key); `compilePlayDevKotlin`, `assemblePlayDev`, `lintPlayDebug` và `assembleFossDebug` đều pass.
  - Chưa test trực tiếp trên máy thật (cần cài bản mới để kiểm chứng luồng FGS, lật chương cuốn chiếu và tiêu thụ bộ nhớ trên truyện dài).

- **Bug đã phát hiện và cách sửa (12/2026)**:

  | Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
  |---|---|---|
  | Ngừng → bật dịch lại sách ngoài thư viện làm mất hoặc hiện nhầm cache cũ | `SessionFallbackPageTranslationCache` tạo instance mới mỗi lần đọc và cho phép `stamp <= current` ghi đè | Dùng chung `sessionFallbackCaches` theo `bookUrl` trong `AppContainer`, chỉ nhận `stamp > current`, và gọi `notifyCacheCleared()` trong `clearBookTranslations` (`AppContainer.kt`, `SessionFallbackPageTranslationCache.kt`) |
  | Bấm Tạm dừng/Dừng rồi lật trang tự chạy lại; Resume bị reset số đếm về 0; bấm Pause/Stop ở notification crash Android 12+ | Không nhớ `suppressedBookUrl`; `resume()` dùng lại toàn bộ range ban đầu; Service gọi `promote()` trên `ACTION_PAUSE`/`ACTION_STOP` dù chưa ở foreground | Thêm `suppressedBookUrl`, lưu `resumePosition`/`anchorChapterIndex` và cắt prefix đã xong khi `resume()`, bảo vệ bằng `stateLock` & `activeJob === ownerJob`, kiểm tra `inForeground` + WakeLock 6h trong `PreTranslateService`, dừng cả `WHOLE_BOOK` khi đổi mode/`onDeviceOnly`, bỏ qua chương web chưa tải qua `WebNovelEpubBuilder.parseChapterIndex` kèm `pretranslate_skipped_chapters` (`PreTranslateController.kt`, `PreTranslateService.kt`, `PreTranslateEngine.kt`, `PreTranslateUi.kt`, `ReaderScreen.kt`) |
  | Kéo nhanh xuống dưới khi đang dịch trang làm các đoạn ở giữa bị bỏ qua không dịch | `PageTranslation` ở trạng thái `Beyond` đánh dấu các câu lướt qua là đã đi qua rồi bỏ hẳn | Bật `backfillSkipped = true` giữ hàng đợi câu bị nhảy cóc cùng chương (tối đa `120` câu, kèm ngữ cảnh câu trước), ưu tiên dịch ngay nếu cuộn ngược thấy trên màn hình và tự lấp nốt từ gần nhất khi rảnh; thêm neo `scrollY` trong `PageSwaps.sync` tránh nhảy trang (`PageTranslation.kt`, `ReaderScreen.kt`, `PageSwaps.kt`) |

- **Bất biến cần giữ (tránh lặp lỗi)**:
  - Mọi cập nhật trạng thái job trên `PreTranslateController` phải kiểm tra `activeJob === ownerJob` dưới `stateLock` và rethrow `CancellationException` (kèm `ensureActive()` trong khối `catch`).
  - Giữ `WeakReference` tới publication của reader; không đếm chương web chưa cache vào số chương đã dịch hoặc xem là lỗi mạng.
  - `PreTranslateService` chỉ gọi `promote()` khi thực sự bắt đầu chạy foreground (`inForeground`), không gọi ở nhánh `ACTION_PAUSE`/`ACTION_STOP`.
  - `ReaderScreen.kt` chỉ chốt `appliedTranslationSettings = latest` sau khi `preTranslateIdentity != null`.

- **Cập nhật UX (18/12/2026)**: mặc định `PreTranslateMode.OFF` để không tự chạy nền khi người dùng mới cài; khi bật `onDeviceOnly` mà công cụ dịch hiện tại là dịch vụ ngoài máy, controller dừng sang `Paused` kèm lỗi `PreTranslateErrorKind.OnDeviceOnly` thay vì lặng lẽ về `Idle`; thêm chuỗi `pretranslate_error_on_device_only` vào 10 `strings.xml`.

- **Cách gỡ bỏ**: Xóa thư mục `mypretranslate/` (main + test), `docs/fork/mypretranslate.md`, các chuỗi `pretranslate_*`, khối `<service android:name=".mypretranslate.PreTranslateService">` và các khối `Fork hook` liệt kê ở trên.

## Sửa lỗi rà soát 18/12/2026

- Nút Dừng/Close trong Cài đặt: Dừng khi đang chạy/tạm dừng dùng `stop()` mặc định để không tự chạy lại khi lật chương; nút Close ở trạng thái hoàn thành vẫn xóa trạng thái như cũ (`PreTranslateUi.kt`).
- Xoay màn hình không còn dừng job dịch trước rồi đếm lại từ đầu (`isChangingConfigurations`) (`PreTranslateReaderHooks.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.mypretranslate.*"` pass.

## Vá lỗi rà soát 21/12/2026

- **Khóa màn hình lúc trang đang dịch**: `collectAsStateWithLifecycle` ngừng thu khi Activity vào `ON_STOP`, nên nếu trang đang `Translating` thì `visiblePageBusy` kẹt `true` và job dịch cả sách chờ `first { !it }` mãi (đến hết WakeLock 6h). `PreTranslateReaderHooks` thêm `LifecycleEventObserver`: `ON_STOP` → `setVisiblePageBusy(false)`, `ON_START` → đọc thẳng `pageTranslation.state.value`.
- **Lỗi OnDeviceOnly bị ghi đè**: `runWithPublication` gán `Paused(OnDeviceOnly)` rồi return, caller ghi đè ngay thành `Completed`. Giờ `runWithPublication` trả `Boolean` "đã chạy hết"; nhánh `OnDeviceOnly` trả `false` để giữ trạng thái `Paused` + nút Tiếp tục.
- **Xóa sách**: `AppContainer.onBooksForgotten` (committed) gỡ `sessionFallbackCaches[url]` và gọi `PreTranslate.stopForBook(url)`; nếu không, cache session giữ `epoch` cũ sau `sweep()` và mọi `put()` của sách nhập lại cùng URL bị SQLite bỏ âm thầm.
- **Foreground service**: `promote()` bọc try/catch (không crash nếu `startForeground` bị chặn); `onTimeout` dừng hẳn bằng `stopSelf()` (Android 15+ crash nếu chưa dừng); observer cũ không còn `stopForeground` nhầm start mới (`latestStartId`).
- **Nhóm trung bình (21/12/2026)**: `preTranslateIdentityKey` thêm `qtRevision`; `ChapterTranslateStats.aborted` báo chương bị đổi model giữa chừng → controller không cộng `completedChapters`, giữ `resumePosition` để job mới làm lại; `pause(reason)` nhận lý do và `onTimeout` dùng `Error(Other)` thay `UserPaused`.
- **Kiểm tra lại (21/12/2026)**: sau abort, `startJobLocked` tự lặp lại `runWithPublication` (translator mới theo cấu hình hiện tại, chạy tiếp từ `resumePosition`) để WHOLE_BOOK không kẹt `Running`/ôm FGS khi không có reader sync; quá 3 lần thì `Paused(Error(Other))`. Observer FGS là one-shot (ném `CancellationException` sau khi dừng) trong cả `PreTranslateService` và `MoxhiDownloadService`.