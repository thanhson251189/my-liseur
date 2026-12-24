# Màu chữ song ngữ (bản gốc / bản dịch)

## Màu chữ song ngữ (`bilingual-colors`) — đã nối, pass unit test JVM; chưa kiểm tra máy thật

- **Mục đích**: khi bật Song ngữ (MoxhiMT/QT Translator), cho chọn màu chữ riêng cho
  dòng nguyên văn và dòng bản dịch; mặc định **null = theo giao diện sáng/tối**
  của trình đọc. Màu áp dụng trên cả trang dịch song ngữ và Focus Reading (kể cả
  Focus đi theo Đọc to ở chế độ song ngữ). Hai dịch vụ dùng chung một bộ màu.

- **Cách chạy**:
  - Cài đặt MoxhiMT hoặc QT Translator → bật **Song ngữ** → hiện 2 hàng
    **Màu chữ bản gốc** / **Màu chữ bản dịch** (`BilingualColorRows`):
    - Chạm hàng mở hộp thoại chọn màu: 3 thanh R/G/B, ô nhập **Mã màu Hex**,
      nút **Mặc định (theo giao diện)** để xoá màu đã chọn, nút Xong/Hủy.
    - Hàng hiển thị "Theo giao diện sáng/tối của app" khi đang mặc định, hoặc
      mã hex khi đã chọn màu; có ô vuông xem trước.
  - Lưu trong SharedPreferences `bilingual_colors` (`original_color`,
    `translation_color`, ARGB opaque; thiếu khóa = null/mặc định) qua
    `BilingualColorPreferences` (StateFlow dùng chung mọi instance).
  - **Trang dịch**: `ReaderScreen` truyền `BilingualColorPreferences.colors` vào
    `TranslatedPages.follow`; vòng lặp gọi JS `PageSwaps.setColors(original, translation)`
    trước khi sync. `PageSwaps` thay `italiciseDialogue` bằng `styleSwaps` tổng
    quát: mỗi đoạn chữ có 0/nhiều style range (`italic`, `color` cho nửa trước
    newline và nửa sau newline của swap `bilingual`), tạo `<span style="...">`
    cho từng đoạn; `setColors` unwrap/rewrap lại các span tại chỗ (không dịch
    lại), giữ highlight đang đọc (`activeSpoken`). Màu null thì không thêm span
    màu, chữ tự theo theme của Reader.
  - **Focus Reading**: `FocusDisplayText(text, originalLength)` đi kèm
    `FocusSentenceTranslator.display`; `PageFocusTranslator` và
    `focusReadAloudText` trả `originalLength = độ dài dòng nguyên văn` khi song
    ngữ. `FocusSentence`/`FocusReadingState` mang `originalLength` tới
    `FocusReadingOverlay`; overlay đọc màu từ `BilingualColorPreferences`
    (null → `theme.foreground`), dựng `AnnotatedString` bằng
    `focusDisplayText` tô dòng gốc/dòng dịch; phần đo cỡ chữ tự thu vẫn dùng
    chuỗi gốc như trước.

- **File mới**:
  - `app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColors.kt`:
    `BilingualColors`, `BilingualColorPreferences`, `bilingualColorHex`,
    `parseBilingualHex`.
  - `app/src/main/kotlin/com/chmouel/liseur/bilingualcolors/BilingualColorSettings.kt`:
    `BilingualColorRows`, `ColorRow`, `BilingualColorDialog` (RGB slider + Hex).
  - Test: `app/src/test/.../bilingualcolors/BilingualColorsTest.kt`.
- **Chỗ nối trong code gốc** (comment `Fork hook`):
  - `mymoxhimt/MoxhiSettingsRows.kt` và `myqt/QtSettingsRows.kt`: `if (bilingual)
    BilingualColorRows()` ngay sau hàng Song ngữ.
  - `reader/PageSwaps.kt`: `setColors`, `colorLiteral`, biến `textColors`; JS
    `wrapped`/`wrapOwner`/`styledSpans`, `unwrapStyled`, `styleSwaps` thay
    `unwrapDialogue`/`italiciseDialogue`; `sync` dùng `unwrapStyled`/`styleSwaps`;
    `restore` dùng `unwrapStyled`; API `setColors(original, translation)`.
  - `reader/TranslatedPages.kt`: tham số `colors: StateFlow<BilingualColors>`,
    `sentColors` theo WebView, merge `colors.map { }`, gọi `setColors`.
  - `reader/ReaderScreen.kt`: tạo `bilingualColorFlow` từ
    `BilingualColorPreferences(context)`, truyền vào `TranslatedPages.follow`;
    `focusReadAloudText` trả `FocusDisplayText`, truyền `originalLength` qua
    action; truyền `activeFocusState.originalLength` vào `FocusReadingOverlay`.
  - `reader/focus/FocusTranslatedReading.kt`: `FocusDisplayText`, đổi kiểu trả
    `display`, `PageFocusTranslator` bilinggual trả `originalLength`,
    `TranslatedFocusSource` giữ `originalLength`.
  - `reader/focus/FocusReadAloud.kt`: trả `FocusDisplayText` + `originalLength`.
  - `reader/focus/FocusReadingCursor.kt`: `FocusSentence.originalLength`.
  - `reader/focus/FocusReadingController.kt`: `FocusReadingState.originalLength`,
    `startFollowingReadAloud`/`updateFollowingReadAloud` nhận `originalLength`.
  - `reader/focus/FocusReadingOverlay` (`chrome/FocusReadingOverlay.kt`): đọc
    `BilingualColorPreferences`, tham số `originalLength`, dựng
    `AnnotatedString` bằng `focusDisplayText` (màu null → `theme.foreground`).
  - `reader/ReaderViewModel.kt`, `reader/ReaderActivity.kt`: truyền thêm
    `originalLength` cho follow action.
  - 10 `res/values*/strings.xml`: 6 chuỗi `bilingual_color_*`.

- **Đã kiểm tra**: `testPlayDebugUnitTest --tests "com.chmouel.liseur.bilingualcolors.*"
  --tests "com.chmouel.liseur.reader.focus.*" --tests
  "com.chmouel.liseur.reader.FocusReadingUiTest" --tests
  "com.chmouel.liseur.reader.PageSwapsTest"` pass; bộ lọc tương tự trên
  `testFossDebugUnitTest` → BUILD SUCCESSFUL; `lintPlayDebug` → BUILD
  SUCCESSFUL; `assemblePlayRelease` + `assembleFossRelease` → BUILD SUCCESSFUL
  (kích thước/hash ở `MY_CHANGES.md`). **Chưa kiểm tra trên máy thật**.
  Bổ sung 20/12/2026: 3 test nữa trong `BilingualColorsTest.kt` (bỏ kênh alpha
  khi in hex, trim/lỗi độ dài khi parse, `isDefault` chỉ đúng khi cả hai ô trống)
  — `testPlayDebugUnitTest --tests "com.chmouel.liseur.bilingualcolors.*"` pass.

- **Cách gỡ**: xoá thư mục `bilingualcolors/` (main + test) và 6 chuỗi
  `bilingual_color_*`; bỏ import/lời gọi `BilingualColorRows` ở 2 file cài
  đặt dịch; khôi phục `PageSwaps.kt` (bỏ `textColors`, `styledSpans`,
  `unwrapStyled`, `styleSwaps`, `setColors`, `colorLiteral`), bỏ tham số
  `colors` ở `TranslatedPages.follow` và `bilingualColorFlow` ở `ReaderScreen`;
  bỏ `FocusDisplayText`/`originalLength` khỏi focus files và tham số
  `originalLength` ở action/ViewModel/Activity; khôi phục `FocusReadingOverlay`
  dùng `text = text` màu `theme.foreground`.

- **Bất biến cần giữ**:
  - Màu chỉ có tác dụng khi bật **Song ngữ**; tắt Song ngữ trang chỉ còn bản
    dịch một màu như cũ (không tô theo màu đã chọn).
  - `null` = theo theme; không ghi đè CSS màu chữ khi mặc định để trang đổi
    màu đúng theo nền sáng/tối của trình đọc.
  - Đổi màu đang lúc trang đã dịch phải cập nhật tại chỗ (`setColors` +
    `styleSwaps`), không được gọi lại dịch vụ dịch; vị trí câu/đánh dấu/đọc
    to vẫn khớp (dùng chung `wrapped`/`resolvePos`).
  - Màu gốc và màu dịch trong Focus phải khớp với màu đang chọn ở Cài đặt
    (dùng chung `BilingualColorPreferences`), mặc định theo `theme.foreground`.

- **Lưu ý / giới hạn**:
  - Màu chọn theo RGB + ô Hex, luôn đục (opaque); không có kênh alpha.
  - Trong trang dịch, chỉ phần chữ của swap song ngữ được tô; từng ký tự
    newline/indent vẫn không màu.
  - Đổi màu chỉ áp cho chữ song ngữ Focus/trang dịch; các chỗ khác (Read aloud
    highlight, TranslationSheet) giữ màu mặc định của app.

## Vá lỗi rà soát 24/12/2026

- Thanh trượt R/G/B trong hộp chọn màu có `contentDescription` (ký hiệu kênh) và `stateDescription` (`"<giá trị> / 255"`) cho TalkBack (`BilingualColorSettings.kt`).

## Vá lỗi rà soát 21/12/2026

- **Mất màu sau vài chương**: `TranslatedPages.follow` khóa `sentColors` theo `(href, màu)` và
  xóa mục khi phát hiện trang tải lại (`held < from`), gửi lại màu ngay sau `sync`; trước đây
  Readium dùng lại WebView cho chương mới (document mới có `textColors = null`) nhưng app tưởng
  đã gửi màu nên bỏ qua.
- **`PageSwaps.setColors`** nhận thêm `url` và kiểm tra `here(url)` như `sync`/`mark`, trả `null`
  khi document đang hiển thị chưa phải trang được hỏi; test Rhino trong `PageSwapsForkTest`.
- **Focus song ngữ (nhóm trung bình)**: `FocusReadingOverlay` `Crossfade(sentence to originalLength)`
  để câu cũ đang mờ dần giữ đúng độ dài dòng gốc (không nháy màu), `rememberTextMeasurer()` hoist ra
  ngoài Crossfade, `fitFocusFontSizeSp` tìm nhị phân (~8 lần đo thay vì tới 49).
- **Kiểm tra lại (21/12/2026)**: `evaluateJavascript` trả JS `null` thành chuỗi `"null"`, nên chỉ
  ghi nhận `setColors` khi kết quả `== "true"`; `reloaded = held < from` được lưu **trước** lần
  `sync` thứ hai (lần hai trả `held == from` nên so lại sẽ sai) và `sentColors[web]` bị xóa khi
  `reloaded` hoặc `from == 0 && held == 0` (trang vừa reload/còn đang tải) để màu được gửi lại.
