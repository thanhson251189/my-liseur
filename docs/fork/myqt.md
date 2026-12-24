# myqt — Dịch Trung→Việt tức thì theo từ điển Quick Translator trên máy

## QT Translator (`myqt`) — đã nối, đã xác nhận trên máy thật

> **20/12/2026**: engine thuần (`QtEngine`, `QtNumberRules`, `QtLuatNhan`, `QtBinaryDict`) và 2 file test đã chuyển sang module `:fork-core` (`docs/fork/fork-core.md`); test chạy bằng `./gradlew :fork-core:testDebugUnitTest --tests "com.chmouel.liseur.myqt.*"`. Các lệnh `testPlayDebugUnitTest --tests ...myqt...` trong mục "Đã kiểm tra" là ghi chép lịch sử trước khi tách.

- **Mục đích**: Cung cấp bộ dịch Trung→Việt siêu nhanh (<1 ms/câu), thuần Kotlin/FOSS trên cả bản `play` và `foss`, không tốn mạng/API và không chiếm khóa ONNX. Phù hợp nhất để dịch tiêu đề/mô tả/mục lục dài ở `mywebnovel` (làm ưu tiên #1) hoặc đọc truyện convert trực tiếp ngay trong trình đọc.

- **Cách chạy**:

  ```
  QT Translator/QT Translator_Merged/ (8 file .txt chuẩn NFC)
    └─ pack_qt_bin.py → assets/myqt/qt_dict.qtgz (~11,85 MB) + qt_dict.meta
         └─ QtDictStore (giải nén nguyên tử .part → files/myqt/qt_dict_<fp>.bin, mmap READ_ONLY)
              ├─ QtEngine (thuần Kotlin, lock-free):
              │    1. Chuyển Phồn → Giản (MoxhiTextConverter qua trad_simp.txt)
              │    2. Rules_Number (396 luật số/ngày/chương vBook)
              │    3. LuatNhan (297 luật {0} trung tố/hậu tố + ưu tiên file đè người dùng)
              │    4. Longest-Match: Names (User > Cốt lõi > Mở rộng vBook) & Pronouns vs VietPhrase (User > ModernOverride > Base)
              │    5. Phiên âm Hán–Việt (16.776 chữ), lược 的/了/着 tùy chọn, chuẩn hóa dấu câu & viết hoa đầu câu/thoại
              └─ QtTranslationService (id="myqt", configured=true sẵn sàng ngay)
                   ├─ Cài đặt Dịch (chọn VietPhrase/Hán–Việt, Cổ điển/Hiện đại, Name mở rộng, Song ngữ, In nghiêng, nhập .txt đè)
                   ├─ Trình đọc (dịch đoạn/trang, tự động ăn khớp mypretranslate & mytextfix)
                   └─ Nguồn truyện mạng (WebNovelDisplayTranslator ưu tiên #1, bỏ qua concurrencyGate để không nghẽn)
  ```

- **File mới**:

  | File | Việc |
  |---|---|
  | `QT Translator/merge_qt_data.py` | Gộp và làm sạch dữ liệu từ 2 nguồn Google Drive + vBook ra `QT Translator_Merged/` |
  | `QT Translator/pack_qt_bin.py` | Đóng gói 8 file đã gộp thành chỉ mục nhị phân `QTDB` v1 nén gzip (`qt_dict.qtgz` + `qt_dict.meta`) |
  | `app/src/main/assets/myqt/qt_dict.qtgz` | Kho từ điển nhị phân nén (~828k VietPhrase, 175k+2.6k Names, 16.7k Phiên âm, 693 luật) |
  | `app/src/main/assets/myqt/qt_dict.meta` | Fingerprint SHA-256 và số mục của từng phần trong `qt_dict.qtgz` |
  | `fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtBinaryDict.kt` | `QtIndexedTable` (mmap + binary search không khóa), `QtMemoryTable`, `QtBinaryDict`, `QtDictStore` (giải nén nguyên tử & quản lý file đè `files/myqt/overrides/`) |
  | `fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtNumberRules.kt` | Compiler & matcher cho 396 luật `<n:a-b>`, `<y:a-b>`, `<L>` kèm bộ đổi số Hán |
  | `fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtLuatNhan.kt` | Matcher luật `{0}` hậu tố, trung tố trong mệnh đề và tiền tố-chủ thể |
  | `fork-core/src/main/kotlin/com/chmouel/liseur/myqt/QtEngine.kt` | Engine dịch thuần Kotlin/JVM (`VietPhrase`/`Hán–Việt`, `Cổ điển`/`Hiện đại`, dấu câu, viết hoa) |
  | `app/src/main/kotlin/com/chmouel/liseur/myqt/QtPreferences.kt` | `SharedPreferences("myqt")` tách riêng với `StateFlow` dùng chung & `settingsRevision` |
  | `app/src/main/kotlin/com/chmouel/liseur/myqt/QtTranslationService.kt` | Cài đặt `TranslationService` (`ID = "myqt"`) |
  | `app/src/main/kotlin/com/chmouel/liseur/myqt/QtSettingsRows.kt` | UI cài đặt trong trang Dịch (chọn chế độ, văn phong, công tắc, nhập file đè SAF) |
  | `fork-core/src/test/kotlin/com/chmouel/liseur/myqt/QtEngineTest.kt` | Unit test JVM cho `QtEngine`, `QtNumberRules`, `QtLuatNhan`, file đè |
  | `fork-core/src/test/kotlin/com/chmouel/liseur/myqt/QtBinaryDictTest.kt` | Test mở trực tiếp `assets/myqt/qt_dict.qtgz`, dịch mẫu thật & benchmark 500 câu |

- **Bất biến cần giữ**:
  - `QtIndexedTable` chỉ dùng getter theo chỉ số tuyệt đối trên `ByteBuffer` (`get(pos)`, `getInt(pos)`, `getShort(pos)`) để giữ 100% an toàn đa luồng không cần mutex khi `mywebnovel` dịch song song nhiều dòng.
  - `openOrRepairQtdb` phải kiểm tra header `QTDB` (`hasValidHeader`: magic, version, fingerprint, bounds section directory) trước khi tái sử dụng `qt_dict_<fingerprint>.bin`, tự xóa/giải nén lại qua `.part` nếu hỏng, và `importOverride` luôn giới hạn `MAX_QT_OVERRIDE_BYTES` (`16 MiB`) kèm thay thế nguyên tử bằng `Files.move(..., REPLACE_EXISTING)`.
  - `QtTranslationService.ID` chỉ hỗ trợ một chiều `zh -> vi`, luôn lọc bỏ khỏi `WebNovelQueryTranslator` và danh sách nguồn khác (`ZH_TO_VI_ONLY_DISPLAY_PROVIDERS`).
  - Mọi setter của `QtPreferences` và mọi thao tác nhập/xóa override phải tăng `settingsRevision` để cả `ReaderScreen` lẫn `WebNovelDisplayTranslator` tự dịch lại ngay.

## Kiến trúc & Quy tắc kỹ thuật chi tiết

1. **Định dạng nhị phân `QTDB` v1 & đóng gói `.qtgz` (`pack_qt_bin.py` & `QtBinaryDict.kt`)**:
   - File nhị phân gồm header `magic = "QTDB"`, `version = 1` và `8` bảng: `vietphrase`, `modern_override`, `names_core`, `names_ext`, `phien_am`, `luat_nhan`, `rules_number`, `pronouns`.
   - Mỗi bảng lưu `entryCount + 1` offsets (`uint32`) kèm mảng dữ liệu bản ghi `[uint8 keyByteLen][keyUtf8][valUtf8]`, sắp xếp sẵn để tìm nhị phân trực tiếp.
   - Đóng gói gzip với phần mở rộng `.qtgz` (`assets/myqt/qt_dict.qtgz`, `11,85 MB`, giải nén `35 MB`) thay vì `.gz` để AAPT2 không tự bóc đuôi nén lúc đóng gói APK.
2. **Giải nén nguyên tử, tự kiểm tra & `mmap` không khóa (`QtDictStore`, `openOrRepairQtdb` & `QtIndexedTable`)**:
   - `openOrRepairQtdb` xác minh header `QTDB` (`hasValidHeader`: magic, `VERSION = 1`, `fingerprint`, và phạm vi bảng thư mục section) trước khi tái sử dụng `files/myqt/qt_dict_<fingerprint>.bin`; nếu header sai hoặc lúc parse gặp lỗi, tự xóa file cũ và giải nén lại một lần qua `.part` rồi `renameTo` nguyên tử, đồng thời dọn các bản `.bin` fingerprint cũ.
   - `importOverride` đọc luồng tối đa `16 MiB` (`readBoundedUtf8`) và thay thế file đích nguyên tử qua `Files.move(..., REPLACE_EXISTING)` để không làm mất bản override cũ nếu ghi lỗi.
   - `QtIndexedTable` chỉ dùng các getter theo chỉ số tuyệt đối trên `MappedByteBuffer` (`get(pos)`, `getInt(pos)`, `getShort(pos)`), không thay đổi `position()` nên giữ 100% an toàn đa luồng không cần mutex khi `mywebnovel` dịch song song nhiều tiêu đề/tên chương.
3. **Pipeline dịch 5 tầng (`QtEngine`, `QtNumberRules`, `QtLuatNhan`)**:
   - (1) Chuyển Phồn → Giản qua `MoxhiTextConverter` (`trad_simp.txt`).
   - (2) `396` luật số/ngày/chương `Rules_Number` (`<n:a-b>`, `<y:a-b>`, `<L>` kèm bộ đổi số Hán).
   - (3) `297` luật nhân xưng `{0}` `LuatNhan` (hậu tố, trung tố trong mệnh đề và tiền tố-chủ thể, ưu tiên file đè người dùng).
   - (4) Longest-Match phân tầng: `User Names > Names cốt lõi > Names mở rộng vBook` & `Pronouns` đấu với `User VietPhrase > ModernOverride > Base VietPhrase`.
   - (5) `16.737` chữ phiên âm Hán–Việt đơn âm tiết, lược trợ từ 1 chữ `的/了/着` tùy chọn, chuẩn hóa dấu câu và viết hoa đầu câu/lời thoại.
4. **Khóa cache phiên bản & tự động dịch lại (`QtTranslationService` & `QtPreferences`)**:
   - `QtTranslationService.model(s)` gắn tiền tố `v2-` kèm fingerprint bộ từ điển, chế độ, văn phong, cờ Name mở rộng, lược trợ từ và `overrideRevision` để tự vô hiệu hóa cache câu dịch cũ khi thuật toán hoặc cấu hình dịch thay đổi (cờ hiển thị `bilingual`/`italicDialogue` không nằm trong khoá).
   - Mọi setter của `QtPreferences` và thao tác nạp/xóa override SAF đều tăng `settingsRevision` để `ReaderScreen` (`PageTranslationRefresh`) và `WebNovelDisplayTranslator` (`DisplayTranslateSnapshot`) tự dịch lại ngay.
5. **Tách biệt công cụ tìm kiếm & không nghẽn ONNX (`mywebnovel`)**:
   - `WebNovelDisplayTranslator` đặt `QtTranslationService.ID` ở vị trí #1 của `ZH_VI_AUTO_DISPLAY_ORDER` và bỏ qua `concurrencyGate` của mô hình ONNX.
   - `WebNovelQueryTranslator` loại trừ `QtTranslationService.ID` khỏi danh sách công cụ dịch từ khóa tìm kiếm.

## Bug đã phát hiện và cách sửa (15/12/2026)

| Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
|---|---|---|
| AAPT2 tự bóc đuôi `.gz` của `qt_dict.bin.gz` thành `qt_dict.bin` trong APK | Hành vi mặc định của AAPT2 với asset có đuôi `.gz` | Đổi tên asset sang `.qtgz` (`pack_qt_bin.py`, `QtBinaryDict.kt`) |
| Mở Chương 1 trên máy thật xuất hiện cụm `"như thế"` (`的`) và `"tới liễu"` (`了`) | `VietPhrase.txt` có các mục 1 chữ `的=như thế/đích`, `了=liễu`, `着=lấy/mắng` khớp trước bước kiểm tra `dropParticles` | Kiểm tra `dropParticles` ngay khi `matchBestToken` khớp 1 chữ thuộc `的/了/着` trừ khi có override từ `userNames`/`userVietPhrase` (`QtEngine.kt`, `QtEngineTest.kt`) và tăng tiền tố cache `v2-` (`QtTranslationService.kt`) |
| Từ điển gộp dịch nhầm `"新世界"` (`New World/Thế Giới Mới (phim)`); file override quá lớn hoặc binary cache hỏng không tự phục hồi | `names_core` giữ bản phim cho `"新世界"`; `importOverride` gọi `readText()` không cap và xóa file cũ trước khi rename; cache binary chỉ check `length > 24` | Sửa `"新世界"` → `"thế giới mới"` trong `merge_qt_data.py` & đóng gói lại `qt_dict.qtgz` (`7c2c5c6e1474`); giới hạn 16 MiB qua `readBoundedUtf8` + `Files.move(REPLACE_EXISTING)`; thêm `hasValidHeader` + `openOrRepairQtdb` và xóa `clearAllOverrides` (`QtBinaryDict.kt`, `QtBinaryDictTest.kt`) |

## Kiểm tra sau khi kéo code gốc (upstream merge)

1. Rà lại các điểm `Fork hook` ở bảng dưới (`TranslateFeatureFactory.kt` cả 2 flavor, `ServiceTranslate.kt`, `TranslationSheet.kt`, `PageTranslationRefresh.kt`, `ReaderScreen.kt`, `WebNovelDisplayTranslator.kt`, `WebNovelQueryTranslator.kt`, `WebNovelScreen.kt`).
2. Chạy cả 2 flavor tuần tự:
   - `.\gradlew.bat testPlayDebugUnitTest --tests "com.chmouel.liseur.myqt.*" --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.mymoxhimt.PageTranslationRefreshTest"`
   - `.\gradlew.bat testFossDebugUnitTest --tests "com.chmouel.liseur.myqt.*" --tests "com.chmouel.liseur.mywebnovel.*"`
   - `.\gradlew.bat lintPlayDebug lintFossDebug`

- **Chỗ nối trong code gốc** (đều có comment `Fork hook (MY_CHANGES.md)`):

  | File | Chỗ nối |
  |---|---|
  | `app/src/play/.../TranslateFeatureFactory.kt` | Thêm `QtTranslationService` vào `services` |
  | `app/src/foss/.../TranslateFeatureFactory.kt` | Thêm `QtTranslationService` vào `services` |
  | `app/src/main/.../translate/ServiceTranslate.kt` | Mở rộng `bilingual` và `italicDialogue` hỗ trợ `QtTranslationService` |
  | `app/src/main/.../translate/TranslationSheet.kt` | Mở rộng `moxhiItalic` hỗ trợ `QtTranslationService` |
  | `app/src/main/.../mymoxhimt/PageTranslationRefresh.kt` | Thêm `qtRevision` vào `PageTranslationSettingsSnapshot` |
  | `app/src/main/.../reader/ReaderScreen.kt` | Quan sát `QtPreferences.settingsRevision` để tự dịch lại trang khi đổi cài đặt QT |
  | `app/src/main/.../mywebnovel/WebNovelDisplayTranslator.kt` | Đặt `myqt` làm ưu tiên #1 cho Trung→Việt tự động, bỏ qua `concurrencyGate`, gắn `qtRevision` vào `DisplayTranslateSnapshot` |
  | `app/src/main/.../mywebnovel/WebNovelQueryTranslator.kt` | Loại `QtTranslationService.ID` khỏi dịch từ khóa tìm kiếm |
  | `app/src/main/.../mywebnovel/WebNovelScreen.kt` | Quan sát `QtPreferences.settingsRevision` trong `DisplayTranslateBar` |
  | 10 file `res/values*/strings.xml` | Thêm chuỗi `myqt_*` và cập nhật `webnovel_display_zh_provider_auto` |

- **Đã kiểm tra** (15/12/2026):
  - `ruff format` + `ruff check` + `python "QT Translator/pack_qt_bin.py"` → đóng gói `qt_dict.qtgz` (`11,85 MB`, fingerprint `7a43f98d58bc`).
  - `.\gradlew.bat testPlayDebugUnitTest --tests "com.chmouel.liseur.myqt.*" --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.mymoxhimt.PageTranslationRefreshTest"` → **BUILD SUCCESSFUL** (sau lần sửa cuối; `QtBinaryDictTest`: 2/2 passed, benchmark `500 câu` trong `44,34 ms` ≈ `0,089 ms/câu`).
  - `.\gradlew.bat testFossDebugUnitTest --tests "com.chmouel.liseur.myqt.*" --tests "com.chmouel.liseur.mywebnovel.*"` → **BUILD SUCCESSFUL** (sau lần sửa cuối).
  - `.\gradlew.bat lintPlayDebug` & `.\gradlew.bat lintFossDebug` → **BUILD SUCCESSFUL** (đợt release `v0.38.0-fork.4`, sau lần sửa cuối).
  - `.\gradlew.bat assemblePlayDev`, `assemblePlayRelease` (`232.8 MB`) & `assembleFossRelease` (`171.6 MB`) → **BUILD SUCCESSFUL**; `apksigner verify --print-certs` cả hai APK release khớp chữ ký fork `1bfa1949…4f4baa`.
  - **Đã kiểm tra đợt `v0.38.0-fork.5` (15/12/2026)**: cập nhật `"新世界"` → `"thế giới mới"` (`qt_dict.qtgz` fingerprint `7c2c5c6e1474`); `testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `com.chmouel.liseur.myqt.*` (gồm test mới cho `readBoundedUtf8`, `hasValidHeader` và `openOrRepairQtdb`) pass 100%, `lintPlayDebug` + `lintFossDebug` 0 lỗi, `assemblePlayRelease` (`232.8 MB`) + `assembleFossRelease` (`171.6 MB`) + `apksigner` khớp chữ ký fork.
  - Smoke test trực tiếp trên máy thật `SM_G991B` (`com.chmouel.liseur.dev`): giải nén `files/myqt/qt_dict_7a43f98d58bc.bin` (`35 MB`), dịch hiển thị `mywebnovel` (`Mãng hoang kỷ`, `Không có tiền tu cái gì tiên?`, `Trong Kha Nam lựa chọn làm trai đểu`, `Tống đàn kí sự`), mở chi tiết truyện & `Chương 1 Địa Phủ` trong Reader (đã bắt và sửa 2 lỗi thực tế: AAPT2 cắt đuôi `.gz` → đổi sang `.qtgz`, và trợ từ 1 chữ `的/了/着` → thêm khóa cache `v2-`), `logcat` 0 crash (`AndroidRuntime:E *:F`).
- **Cập nhật UX (18/12/2026)**: nút xóa override hỏi xác nhận trước khi xóa (`myqt_override_clear_title`/`myqt_override_clear_body`); chú thích định dạng chung + mô tả riêng cho 3 file `names.txt` / `vietphrase.txt` / `luatnhan.txt`; lỗi nhập tách cụ thể (file rỗng `myqt_override_import_empty`, quá 16 MB `myqt_override_import_oversize`, không mở/đọc được `myqt_override_import_failed`) qua `QtOverrideTooLargeException`/`QtOverrideEmptyException` (`QtBinaryDict.kt`, `QtSettingsRows.kt`, `QtBinaryDictTest.kt`, 10 `strings.xml`).
- **Chưa kiểm tra**: nhập file `.txt` đè qua SAF trên máy thật và cài đè APK release lên máy thật (mới xác nhận qua `app-play-dev.apk`).
- **Cách gỡ bỏ**: Xóa thư mục `app/src/main/kotlin/com/chmouel/liseur/myqt/`, `app/src/main/assets/myqt/`, `app/src/test/kotlin/com/chmouel/liseur/myqt/`, các chuỗi `myqt_*` và gỡ các khối `Fork hook` ở bảng trên.
- **Lưu ý**: Bộ từ điển cộng đồng đóng gói sẵn là FOSS (chỉ số liệu văn bản), làm tăng APK nén khoảng `11,85 MB`. Khi cập nhật nguồn gốc trong `QT Translator/`, chạy lại `merge_qt_data.py` rồi `pack_qt_bin.py`.

## Ghi chú UI (21/12/2026)

- Hàng tiêu đề "Chế độ dịch" và "Văn phong" trong `QtSettingsRows.kt` có thêm
  `InfoButton` mở hộp thoại giải thích (`myqt_mode_help`, `myqt_style_help`, đủ
  10 ngôn ngữ + `values-vi`), tránh hai nhãn VietPhrase/Hán–Việt và Cổ điển/Hiện
  đại không rõ chức năng. Các tùy chọn khác đã có subtitle sẵn. Không đụng code gốc.

## Sửa lỗi rà soát 18/12/2026

- `openOrRepairQtdb` tự xóa và giải nén lại cache `.bin` hỏng với mọi lỗi đọc/parse thông thường (kể cả `OutOfMemoryError` do dữ liệu hỏng) thay vì chỉ vài lớp ngoại lệ (`QtBinaryDict.kt`).
- Mục tiêu nhập từ điển (`pendingKindName`) giữ qua xoay màn hình khi đang mở trình chọn file (`QtSettingsRows.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.myqt.*"` pass.
- 21/12/2026: `QtTranslationService.translate` ném `TranslationError.Empty()` khi câu chỉ gồm trợ từ (`的`/`了`/`着`) bị lược thành chuỗi rỗng, thay vì trả `""` (giống MoxhiMT).