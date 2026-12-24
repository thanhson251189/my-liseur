# Focus Reading trên trang đã dịch (kể cả song ngữ)

## Focus Reading + dịch trang (`focus-translation`) — đã nối, pass unit test JVM; chưa kiểm tra máy thật

- **Mục đích**: trước đây Focus Reading bị tắt khi bật dịch trang vì
  `FocusReadingCursor` đọc XHTML gốc của EPUB, còn bản dịch chỉ được thay
  trên trang bằng `PageSwaps`. Giờ Focus Reading chạy được trên trang đã
  dịch: câu hiện trong lớp Focus Reading là bản dịch tiếng Việt (hoặc
  nguyên văn + bản dịch khi bật song ngữ), vẫn giữ locator câu gốc để
  đồng bộ trang, lưu tiến độ và thoát về đúng chỗ.

- **Cách chạy**:

  ```
  Trang đang dịch (pageTranslation != null, pageTranslated = true)
    └─ Menu trình đọc → Focus Reading (không còn bị disable)
         └─ ReaderScreen.focusReadingFromHere
              ├─ chụp locator câu gốc (SpokenPassage.startingPoint)
              └─ PageFocusTranslator(pageTranslation.translations)
                   └─ ViewModel.startFocusReading(locator, translator)
                        └─ FocusReadingController.start(pub, startLocator, translator)
                             └─ FocusReadingCursor đọc câu gốc (minLength=1, một câu thật)
                                  └─ TranslatedFocusSource: mỗi câu gọi PageFocusTranslator.display
                                       ├─ SentenceTranslations.resolve → dùng chung dịch vụ/model/cache/TextFix
                                       ├─ thường: chỉ bản dịch
                                       └─ song ngữ (translator.bilingual): "nguyên văn\nbản dịch"
         └─ LaunchedEffect(focusReadingActive, pageTranslation):
              pageTranslation.setForkPaused(true) khi Focus mở, false khi thoát
              (trang đã dịch đứng yên, không dịch thêm bản thô trong lúc Focus tự dịch câu)
  ```

- **File mới** (`app/src/main/kotlin/com/chmouel/liseur/reader/focus/`):
  - `FocusTranslatedReading.kt`:
    - `FocusSentenceTranslator` (public): `bilingual: Boolean`, `suspend fun display(original, locator): FocusDisplayText` (`text` + `originalLength` khi song ngữ).
    - `PageFocusTranslator`: dùng `SentenceTranslations.resolve(SpeechKey.sentenceAt(trimmed, locator), null)`;
      lỗi dịch (trừ hủy coroutine) trả lại câu gốc; ghép `nguyên văn\nbản dịch` khi song ngữ.
    - `FocusSentenceSource` + `PlainFocusSource` + `TranslatedFocusSource`: bọc
      `FocusReadingCursor` (không sửa class gốc); `TranslatedFocusSource.open`
      dịch sẵn câu đầu, `next()/previous()` dịch từng câu trước khi trả về.
  - Test: `app/src/test/.../reader/focus/FocusTranslatedReadingTest.kt` (4 test:
    câu dịch giữ locator gốc, đi tới/lùi, song ngữ có 2 dòng, lỗi dịch quay về
    nguyên văn, `PageFocusTranslator` dùng `SentenceTranslations` + cờ song ngữ).

- **Chỗ nối trong code gốc** (đều có comment `Fork hook`):
  - `reader/focus/FocusReadingController.kt`: kiểu field `cursor` đổi từ
    `FocusReadingCursor` sang `FocusSentenceSource` (nội bộ fork), thêm tham số
    tùy chọn `translator: FocusSentenceTranslator? = null` cho `start`;
    `startWithCursor` bọc bằng `PlainFocusSource`; `step`/timer giữ nguyên.
  - `reader/ReaderScreen.kt`: bỏ điều kiện `!pageTranslated` ở
    `focusReadingFromHere`; gọi `onFocusReadingAction.startFromPlace(...)`
    (helper ở file fork `reader/focus/FocusReadAloud.kt` — tự chọn giọng đọc
    đang chạy, trang đã dịch qua `startTranslated(startLocator,
    PageFocusTranslator(...))`, hoặc chữ gốc); `ReaderFocusReadingActions`
    thêm field nullable `startTranslated`; thêm
    `LaunchedEffect(focusReadingActive, pageTranslation)` gọi
    `pageTranslation?.setForkPaused(focusReadingActive)`.
  - `reader/ReaderActivity.kt`: truyền `startTranslated` vào
    `ReaderFocusReadingActions` → `viewModel.startFocusReading(selection, translator)`.
  - `reader/ReaderViewModel.kt`: thêm overload
    `startFocusReading(selection, translator)` gọi
    `focusReadingController.start(pub, selection, translator)`.
  - `translate/PageTranslation.kt`: thêm `forkPaused` + `setForkPaused(paused)`
    và một nhánh chờ `wake.receive()` trong vòng `walk` để tạm dừng dịch trang
    khi Focus Reading đang dùng chính `SentenceTranslations` đó.

- **Đã kiểm tra** (18/12/2026):
  - `testPlayDebugUnitTest --tests "com.chmouel.liseur.reader.focus.*" --tests
    "com.chmouel.liseur.reader.FocusReadingUiTest" --tests
    "com.chmouel.liseur.translate.PageTranslation*"` → BUILD SUCCESSFUL.
  - `testFossDebugUnitTest` cùng bộ lọc → BUILD SUCCESSFUL.
  - `lintPlayDebug` → BUILD SUCCESSFUL.
  - `assemblePlayRelease` + `assembleFossRelease` → BUILD SUCCESSFUL (kích
    thước/hash ở `docs/fork/releases.md`).
  - **Chưa kiểm tra trên máy thật**: mở sách đã dịch trang → Focus Reading →
    lật từng câu/xuống trang, bật/tắt song ngữ, thoát Focus Reading về trang
    đã dịch, đổi dịch vụ đang dịch khi Focus đang chạy.

## Focus Reading đi theo Đọc to (18/12/2026)

- **Mục đích**: khi đang bật **Đọc to** (Read aloud, kể cả đọc bản dịch trên
  trang đã dịch), bật Focus Reading không được làm mất giọng đọc; câu hiện
  trong Focus Reading phải nhảy theo đúng câu đang được đọc.
- **Cách chạy**:
  - Bấm Focus Reading khi đang có phiên Read aloud của sách này
    (`listening != null`): `ReaderScreen.focusReadingFromHere` không gọi
    `readAloudFeature.stop()`, tính chữ hiển thị bằng `focusReadAloudText`
    (`ReadAloudUi.utteranceText`; song ngữ thì ghép `nguyên văn\nbản dịch`),
    gọi action `startFollowing` → `ViewModel.startFollowingFocusReading` →
    `FocusReadingController.startFollowingReadAloud`.
  - `FocusReadAloudFollowEffect` (ở `reader/focus/FocusReadAloud.kt`, gọi 1
    lần từ `ReaderScreen`) chạy `LaunchedEffect(focusReadingActive, following,
    listening, pageTranslated, pageTranslation)` cập nhật state Focus mỗi khi
    Read aloud đổi câu/playing/preparing; nếu phiên Read aloud kết thúc thì tự
    thoát Focus (`exitFocusReading()`).
  - Trong lúc follow, Focus không dùng cursor/timer/WPM của nó; HUD chỉ còn
    nút trước/tiếp + play/pause, các nút này gọi thẳng `readAloudFeature`:
    `skipBackward()/skipForward()/pause()/resume()`; chạm trái/phải trên overlay
    cũng gọi skip của Read aloud. Thoát Focus không dừng giọng đọc.
  - Hiệu ứng đồng bộ trang của Focus được bỏ qua khi follow (phiên Read aloud
    tự đưa trang theo giọng); `followingReadAloud` nằm trong `FocusReadingState`.
- **File mới**: `reader/focus/FocusReadAloud.kt` (`focusReadAloudText`,
  `FocusReadAloudFollowEffect`, `ReaderFocusReadingActions.startFromPlace`).
- **Chỗ nối**: `FocusReadingController` (`startFollowingReadAloud`,
  `updateFollowingReadAloud`, cờ `followReadAloud` chặn play/pause/step/
  setAutoAdvance); `FocusReadingHud` (nhánh `state.followingReadAloud` đầu
  `FocusBottomPill` trả sớm sang pill `FocusReadAloudPill` ở file fork
  `reader/focus/FocusReadAloudHud.kt`: chỉ còn 3 nút điều khiển giọng); `ReaderScreen` (gọi `startFromPlace`,
  `FocusReadAloudFollowEffect` — logic nằm ở `FocusReadAloud.kt`, callback overlay/HUD,
  bỏ qua effect đồng bộ trang khi follow, thêm field `startFollowing`/
  `updateFollowing` vào `ReaderFocusReadingActions`); `ReaderActivity`
  (wire 3 action: `startTranslated`, `startFollowing`, `updateFollowing`);
  `ReaderViewModel` (3 method mới: overload `startFocusReading(selection,
  translator)`, `startFollowingFocusReading`, `updateFollowingFocusReading`;
  overload không gọi `readAloud.stop()`).
- **Đã kiểm tra**: unit test mới trong `FocusTranslatedReadingTest.kt` (follow
  câu đọc, giữ playing, không tự step/pause, thoát trả locator; `focusReadAloudText`
  thường/song ngữ) + toàn bộ test focus (Play + FOSS) pass; `lintPlayDebug` +
  `assemblePlayRelease` + `assembleFossRelease` thành công (hash ở
  `MY_CHANGES.md`). **Chưa kiểm tra trên máy thật**.
- **Cách gỡ**: bỏ `FocusReadAloud.kt`, xóa field `followingReadAloud` và các
  method follow trong `FocusReadingController`, bỏ nhánh HUD, bỏ nhánh follow
  + effect + field action ở `ReaderScreen`/`ReaderActivity`/`ReaderViewModel`.
- **Lưu ý**: khi Focus đang follow, state `autoAdvance` luôn false; nếu muốn
  đổi tốc độ/giọng đọc phải thoát Focus (hoặc dùng nút pause/skip trên HUD).

## Sửa hiển thị chữ dài bị cắt trong Focus Reading (18/12/2026)

- **Lỗi**: câu dài (nhất là song ngữ Trung + Việt) vượt chiều cao màn hình nên
  bị cắt ở đáy, trong khi trên/dưới còn nhiều khoảng trống.
- **Nguyên nhân**: `FocusReadingOverlay` cố định padding dọc `96.dp` mỗi bên,
  cỡ chữ chỉ giảm nhẹ theo số ký tự (`>220` còn 0.90, `>360` còn 0.82) nên
  không đo được chiều cao thật của chữ; phần dư phải cuộn trong `verticalScroll`
  nhưng không rõ.
- **Sửa** (`reader/chrome/FocusReadingOverlay.kt`):
  - Đo chữ bằng `TextMeasurer` trên đúng khung `BoxWithConstraints` (rộng tối đa
    `min(màn hình, 640.dp)`, cao còn lại); hàm thuần
    `fitFocusFontSizeSp(baseSp, 12f)` tìm cỡ lớn nhất từ cỡ cơ sở giảm dần từng
    `0.5sp` xuống tối thiểu `MIN_FIT_SP = 12f` sao cho đo vừa chiều cao. Nếu vẫn
    quá dài thì mới giữ `12sp` và cho cuộn như cũ.
  - Giảm khoảng trống: padding dọc còn `40.dp` khi HUD ẩn (`96.dp` khi HUD hiện
    để không đè nút đóng/iêu đề), ngang còn `24.dp`; vẫn giữ `safeDrawingPadding`.
- **Test mới**: `FocusReadingUiTest.fitFocusFontSizeSp picks the largest fitting
  size or the minimum` (vừa cỡ lớn nhất, giảm 0.5sp, chạm sàn 12sp).
- **Đã kiểm tra**: test focus Play + FOSS pass (thêm
  `fitFocusFontSizeSp picks...`), `lintPlayDebug` thành công,
  `assemblePlayRelease` + `assembleFossRelease` thành công (hash ở
  `MY_CHANGES.md`). **Chưa kiểm tra trên máy thật**.

- **Cách gỡ bỏ**: xóa `reader/focus/FocusTranslatedReading.kt` + test tương ứng;
  khôi phục `FocusReadingController.cursor` kiểu `FocusReadingCursor` và bỏ
  tham số `translator`; bỏ `startTranslated` ở `ReaderScreen`/`ReaderActivity`,
  bỏ overload `ReaderViewModel`; khôi phục điều kiện `!pageTranslated` và bỏ
  `LaunchedEffect` pause; xóa `forkPaused`/`setForkPaused` ở `PageTranslation.kt`.

- **Bất biến cần giữ**:
  - `FocusReadingState.locator` luôn là locator **câu gốc trong EPUB** (không
    phải bản dịch), để đồng bộ trang đã dịch (`TranslatedPages.isShowing`/
    `shownLocator`), lưu tiến độ và thoát Focus đúng chỗ.
  - Dịch lỗi/không tìm thấy bản dịch không được làm mất câu: hiện nguyên văn.
  - Không tự bật/tắt dịch trang; Focus Reading chỉ dùng lại `SentenceTranslations`
    của lượt dịch trang đang chạy.
  - Song ngữ: hiển thị `nguyên văn\nbản dịch` đúng cờ `translator.bilingual`
    của dịch vụ đang chạy (MoxhiMT/QT Translator).
  - Khi Focus Reading đang mở trên trang dịch, lượt dịch trang tạm dừng hỏi để
    tránh dịch trùng; thoát Focus là chạy tiếp.

- **Lưu ý / giới hạn**:
  - **Không có công tắc riêng** (ngoại lệ có chủ đích với quy tắc toggle trong `AGENTS.md`): tính năng chỉ mở rộng Focus Reading sẵn có khi trang đã dịch hoặc đang Đọc to; tắt bằng cách bỏ các hook trong bảng chỗ nối `MY_CHANGES.md`.
  - `startFromPlace` gọi `startTranslated` khi có trang dịch và action được nối, còn lại gọi `start` thường; controller đã tự lùi về `PlainFocusSource` khi không giữ được translator nên không có nhánh fallback chết (24/12/2026).
  - Focus Reading dịch theo **một câu nhỏ** (tokenizer `minLength=1`), còn bản
    thân trang dịch theo cụm câu tối thiểu 40 ký tự của Readium; vì vậy một
    câu trong Focus có thể được dịch riêng (đúng 1 câu) thay vì lấy đúng đoạn
    bản dịch đang thấy trên trang. Bản dịch dùng chung dịch vụ/model/cache
    `SentenceTranslations` và cache câu của app; với dịch vụ trả phí có thể
    tốn thêm request so với chỉ lật trang.
  - Lớp Focus dùng một `Text` nên dòng song ngữ chỉ ngăn bằng `\n`, chưa in
    nghiêng phần lời thoại như trên trang; cỡ chữ tự nhỏ theo tổng độ dài.
  - Khi bước tới câu chưa có bản dịch, `step()`/auto-advance chờ dịch xong mới
    hiện câu mới (MoxhiMT/QT trên máy rất nhanh; dịch vụ mạng sẽ có độ trễ).

## Vá lỗi rà soát 21/12/2026

- **Focus mở khi giọng đọc chưa có chữ** (Audiobook không transcript, TTS đang `preparing`):
  `listening` khác `null` nhưng `focusReadAloudText` rỗng; trước đây `startFromPlace` vẫn vào
  follow với câu `""` nên `FocusReadingOverlay` bị ẩn, không còn vùng chạm mở HUD. Giờ chỉ follow
  khi chữ khác rỗng; rỗng thì rơi xuống trang dịch/chữ gốc như bình thường (`FocusReadAloud.kt`,
  test `FocusReadAloudTest.kt`).
- **Nhãn dịch trang đè Focus**: `TranslatedPageMark`/`PageCredit` ở góc trên trái bị ẩn khi
  `focusReadingActive` để không che nút đóng của HUD/thanh trên và không bật `chromeVisible`
  (strip dịch trước/PageBar) đè lên Focus (`ReaderScreen.kt`).
- **Nhóm trung bình (21/12/2026)**: `ReaderScreen` tách khối overlay/HUD sang file fork
  `FocusReadingHost.kt` (giảm bytecode dưới trần 64 KB); `FocusReadingOverlay` dùng
  `Crossfade(sentence to originalLength)` + hoist `rememberTextMeasurer`, `fitFocusFontSizeSp` tìm
  nhị phân; `setForkPaused(true)` hạ `Translating` → `Ahead` (không chặn flush e-ink);
  `FocusSentenceTranslator.acquire()/release()` giữ `SentenceTranslations` mở suốt phiên Focus
  (`PageFocusTranslator`, `FocusReadingController`); phím cứng/âm lượng khi Focus đi theo Đọc to
  gọi `readAloudFeature.skipForward()/skipBackward()` (`stepFocusOrVoice` trong `ReaderActivity.kt`).
- **Kiểm tra lại (21/12/2026)**: `FocusReadingController.start` bọc `TranslatedFocusSource.open` trong
  try/catch để nhả `translator.release()` nếu hủy giữa lúc dịch câu đầu; `PreTranslateReaderStrip` +
  `PageBar` + `PageCredit` bọc trong `if (!focusReadingActive)`; khi `followingVoice` chưa có chữ
  (`voiceHasText == false`), `focusReadingFromHere` gọi `readAloudFeature.stop()` và truyền
  `voice = null` để không phát nền sau Focus thường.
