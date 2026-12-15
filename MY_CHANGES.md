# Thay đổi của fork này

File này là **bảng mục lục**: danh sách tính năng, trạng thái, và bảng chỗ nối
vào code gốc. Chi tiết kỹ thuật của từng tính năng nằm trong file riêng ở
`docs/fork/` — cần thì mở đọc, không cần thì không.

## Quy tắc làm việc

1. Tính năng mới viết trong module/hộp riêng, dạng bật/tắt.
2. Sửa code gốc càng ít càng tốt: chỉ thêm chỗ nối nhỏ nhất để bật tính năng.
   Tắt tính năng thì app chạy như bản gốc.
3. Không refactor và không format lại code cũ.
4. Mỗi lần chỉ làm một việc. Giải thích đơn giản, ngắn gọn.
5. Mục tiêu: repo gốc có cập nhật thì vẫn cập nhật theo được.
   Khi cập nhật từ repo gốc, kiểm tra lại các chỗ nối đã ghi trong file này.
6. Trước khi sửa một khu vực, đọc phần liên quan trong `AGENTS.md` và `DEVELOPER.md`.
7. Kiểm tra sau khi sửa (dùng Gradle wrapper):
   - Sửa và test nhanh hàng ngày trên máy thật: chỉ cần chạy unit test phần
     liên quan + build đúng **1 bản `assemblePlayDev`** rồi cài đè
     (`adb install -r`) lên gói `com.chmouel.liseur.dev` (không cần build đồng
     thời cả 3 bản `playDebug` / `playDev` / `fossDebug`).
   - Chỉ chạy thêm `lintPlayDebug` và bản `foss` (`testFossDebugUnitTest`,
     `assembleFossDebug`) khi chốt tính năng lớn, đụng vào phần dùng chung
     giữa 2 flavor, hoặc trước khi phát hành release.
   - Khi chạy cả `play` và `foss`, chạy tuần tự để KSP/Room không ghi đè
     song song file schema trong `app/schemas/`.
8. Mỗi tính năng có một file chi tiết riêng `docs/fork/<tên>.md` (cách chạy,
   quyết định kỹ thuật, đã kiểm tra gì, giới hạn, cách gỡ). Ở đây chỉ ghi:
   tên, trạng thái, và chỗ nối.
9. Quy trình thêm tính năng mới — làm đủ ba bước:
   (1) code viết trong hộp riêng theo quy tắc 1–2, nối vào code gốc chỉ qua
   các điểm tối thiểu có comment `Fork hook`;
   (2) tạo `docs/fork/<tên>.md` ghi chi tiết kỹ thuật theo "Mẫu ghi một tính
   năng" bên dưới;
   (3) khai một dòng vào "Danh sách tính năng" và ghi đủ chỗ nối vào bảng bên
   dưới — file này luôn phải ngắn.
10. Chữ ký của fork: mọi bản release của fork này PHẢI ký bằng khóa riêng ở
    `Documents\liseur-fork-signing` (alias `liseur-fork`; SHA-256
    `1B:FA:19:49:B1:65:AA:E6:85:7C:28:13:C0:CF:C7:53:00:21:36:A1:0E:65:C6:A5:63:F9:CE:64:FC:4F:4B:AA`).
    `keystore.properties` ở gốc repo trỏ sẵn vào khóa này: không tạo khóa
    mới thay thế, không xóa `keystore.properties`, không đăng bản release
    unsigned. Đổi khóa là mọi máy đang cài fork không cập nhật đè được
    nữa. Trước khi đăng release bắt buộc đối chiếu vân tay bằng
    `apksigner verify --print-certs` (xem mục Phát hành fork).
11. Bẫy cần tránh khi viết hoặc sửa tính năng mới:
    - Giữ input và tiến độ qua xoay màn hình (`rememberSaveable` hoặc giữ
      trên controller/service), tách nút hành động nguy hiểm khỏi vị trí
      nút `Hủy` và hỏi xác nhận trước khi xóa dữ liệu lớn.
    - Phân biệt hủy chủ động với lỗi mạng/lỗi thật, không nuốt lỗi im
      lặng khi mất mạng hay thiếu dữ liệu, và bọc `startActivity` tránh
      văng app trên máy thiếu trình duyệt/ứng dụng ngoài.
    - Compose + Android Lint: không gọi `context.getString(...)` bên trong
      `@Composable` (lỗi `LocalContextGetResourceValueCall`), phải dùng
      `stringResource(...)` hoặc `LocalResources.current.getString(...)`; và
      không gọi `Locale.getDefault()` trực tiếp trong `@Composable` (lỗi
      `NonObservableLocale`), phải dùng `LocalLocale.current.platformLocale`.
    - Readium `Container<Resource>` tùy chỉnh: không gọi mạng trong `length()`
      hay trước khi `publicationOpener.open(...)` hoàn tất (vì `open()`,
      `TextFix`, `PositionsService`, `MoxhiScriptConversion` đọc/đo thử tài nguyên).
    - DB riêng & Room schema: tách DB riêng cho module lớn (`mytextfix.db`,
      `mywebnovel.db`), bật `exportSchema = true` và giữ file schema JSON
      trong `app/schemas/` để có đường migration.
    - Kiểm tra máy thật: luôn dùng gói `com.chmouel.liseur.dev` (không đụng
      `com.chmouel.liseur`), và trên Android 15 thiếu `sqlite3` trong `run-as`
      thì kéo DB bằng `adb exec-out "run-as com.chmouel.liseur.dev cat databases/<ten>.db"`
      (+ `-wal`) để đọc trên máy tính.
    - Nguồn truyện mạng (`mywebnovel`): khi thêm nguồn mới, bắt buộc kiểm tra
      trên truyện dài (>1.000 chương) xem **mục lục có phân trang** (như
      `sudugu520` dùng `p-2.html#dir`) và **chương có chia nhiều trang con**
      hay không; luôn resolve link phân trang tương đối theo URL thư mục
      sách (không phải gốc domain) và khử trùng theo `chapterPath`.
    - Chi tiết bất biến của từng module ghi ở mục "Bất biến cần giữ"
      trong `docs/fork/<tên>.md`.

## Mẫu ghi một tính năng

Khuôn cho file chi tiết `docs/fork/<tên>.md`:

### Tên tính năng — trạng thái (đã nối / một phần / chưa nối)

- Mục đích: tính năng này làm gì, vì sao cần.
- Cách chạy: luồng ngắn gọn (mấy gạch đầu dòng hoặc sơ đồ mũi tên) để nhìn
  là hiểu các mảnh ghép nối nhau thế nào.
- File mới: những file nào, mỗi file làm việc gì.
- Chỗ nối trong code gốc: file và vị trí đã sửa, hoặc "chưa có".
  Trùng với các dòng của bảng "Bảng chỗ nối" bên dưới — khi cập nhật từ
  repo gốc thì dò bảng đó, file này chỉ giải thích thêm.
- Đã kiểm tra: lệnh đã chạy và kết quả. Phần chưa kiểm tra thì ghi rõ là chưa.
- Cách gỡ bỏ: cần xóa những gì để app về như bản gốc.
- Lưu ý: giấy phép, hạn chế, việc còn dở (nếu có).

## Danh sách tính năng

| Tính năng | Trạng thái | Tóm tắt | Chi tiết |
|---|---|---|---|
| MoxhiMT — dịch Trung→Việt trên máy | Đang dùng, đã xác nhận trên máy thật | Cách dịch chạy mô hình ONNX ngay trên điện thoại (không cần mạng/khóa API), **chọn được 4 mô hình** trong Cài đặt: MoxhiMT-60 int8 ~87 MB (mặc định), MoxhiMT-30 FP32 ~234 MB, HachimiMT-30 int8 ~57 MB, HachimiMT-60-QT fp16 ~150 MB — tải/cài độc lập; đổi mô hình có hộp thoại xác nhận và **xóa cache câu dịch cũ** để mô hình mới dịch lại. Nút **"So sánh mô hình"** trong khung dịch: bôi đen câu → cùng đoạn gửi mọi mô hình đã tải, xem mô hình nào dịch hay hơn. Nút **"Speed test"** ở Cài đặt: đo ms/câu và MB của từng bộ ngay trên máy, số đo đã ghi vào 4 dòng mô tả (đo trên Galaxy S21, 12/2026). **Sửa dấu câu sau dịch** (`MoxhiPolish`): ngoặc thẳng → `“…”`, thêm dấu kết thúc theo câu gốc, bỏ ngoặc mở rỗng — đo trên máy cho thấy ~1/5 câu mắc, sau sửa còn 0. **Bảng thuật ngữ** (`MoxhiGlossary`): người đọc thêm "từ trong sách → cách viết muốn dùng", app tự học dạng mô hình hay viết, swap cả dạng học lẫn dạng gốc, chỉ bắn khi câu gốc chứa từ đó — giữ tên riêng/thuật ngữ nhất quán cả truyện. Công tắc **"Translate with the text before"** gửi thêm câu trước vào mô hình — mặc định **tắt** vì đo trên máy thật cho thấy họ Marian này không dùng được ngữ cảnh (chậm ~2×, ~1/3 câu phải dịch lại). Mọi lỗi mô hình (ONNX, tokenizer, file hỏng) đổi sang lỗi chung — không làm văng app. **Mỗi file mô hình tải về bị bắt buộc khớp SHA-256 của bản đã chốt theo commit Hugging Face** (`myupdate` cũng đối chiếu SHA kiểu đó): repo có đổi thì app chỉ báo "có mô hình mới", không âm thầm nạp bytes chưa kiểm. Kèm: đọc song ngữ Trung–Việt khi dịch trang, lời thoại trong ngoặc in nghiêng (khung dịch luôn nghiêng; trên trang có công tắc riêng, mặc định tắt), sách phồn thể tự hiện chữ giản thể. | [`docs/fork/moxhimt.md`](docs/fork/moxhimt.md) |
| Sửa từ & Dọn rác (`mytextfix`) | Đã nối, đã xác nhận trên máy thật | Bôi đen từ/câu (trong sách hoặc bản dịch) → "Sửa từ" → gõ lại theo ý; quy tắc toàn cục hoặc riêng sách, áp lại mọi lần xuất hiện sau (dịch áp ngay, chữ gốc áp từ lần mở sách kế). Dọn rác: bỏ dòng tiêu đề chương lặp trong trang, sửa tag hỏng (mất hộp lỗi XML), xóa đoạn quảng cáo lặp, ẩn chương trùng tên chép lại khỏi mục lục và bỏ qua khi lật trang. File EPUB gốc không bị sửa. DB riêng `mytextfix.db`, công tắc riêng. | [`docs/fork/textfix.md`](docs/fork/textfix.md) |
| Hy-MT3 — dịch trên máy, đa ngôn ngữ | **Đã gỡ (12/2026)** | Model 1.8B chạy trên máy dịch quá chậm (~6 chữ/giây trên chip MediaTek), không cứu được bằng cấu hình. Bài học còn giữ trong file chi tiết. | [`docs/fork/hyllm.md`](docs/fork/hyllm.md) |
| mytts — tốc độ đọc 0,5×–3× bước 0,1 | Đang dùng, đã xác nhận trên máy thật | Nút tốc độ trong trình đọc to thành tiếng thay danh sách cứng 6 mức (0,75–2×) bằng **thanh trượt 26 mức bước 0,1** kèm nút nhanh 1×/1,5×/2×; nút chu kỳ qua tai nghe đi theo cùng các bậc. Module riêng `mytts/`, code gốc `ReadAloudSpeed.kt` giữ nguyên. | [`docs/fork/mytts.md`](docs/fork/mytts.md) |
| Tự cập nhật (`myupdate`) — cập nhật từ GitHub Release của fork | Đã nối, chưa kiểm tra trên máy thật | Mở app tự kiểm tra GitHub Release của fork tối đa 1 lần/ngày (có công tắc tắt); thấy bản mới hơn thì hiện hộp thoại, tải APK đúng flavor ngay trong app, đối chiếu SHA-256 rồi mở cài đặt hệ thống. Hàng "Cập nhật ứng dụng" trong Cài đặt → Giới thiệu để kiểm tra tay, kèm đường mở trang GitHub Release. Chỉ chạy ở bản release của fork (bỏ qua debug/dev). | [`docs/fork/myupdate.md`](docs/fork/myupdate.md) |
| Nguồn truyện mạng (`mywebnovel`) — đọc online & tải EPUB | Đã nối, đã xác nhận trên máy thật | Module riêng kéo truyện từ web (`sudugu520`, `piaotia`, `txt520`) có công tắc bật/tắt từng nguồn, sửa domain dự phòng (tự đè khi bản cập nhật app đổi URL mặc định), tag & bộ lọc + ẩn nguồn 18+, **tìm kiếm gộp song song** (chỉ hiện nguồn có kết quả, thu gọn nhóm) + tùy chọn dịch từ khóa theo ngôn ngữ nguồn, dán link trực tiếp, **nút dịch hiển thị** tên truyện/mô tả/tên chương cuốn chiếu + lưu cache (tự chọn ngôn ngữ đích và 2 công cụ riêng cho tiếng Trung vs tiếng Anh/khác). Đọc online qua Readium (hưởng trọn MoxhiMT/mytextfix/mytts) kèm tải trước N chương cuốn chiếu (mặc định 3 chương, giãn cách 8s); tải offline ra EPUB theo khoảng chương với chế độ giãn cách thông minh. DB riêng `mywebnovel.db` (v2, `MIGRATION_1_2`). | [`docs/fork/mywebnovel.md`](docs/fork/mywebnovel.md) |
| Dịch trước theo chương & Toàn bộ (`mypretranslate`) | Đã nối, đã pass unit test JVM | Thêm chế độ **Dịch trước N chương cuốn chiếu** (mặc định `5`, chỉnh `1–20` trượt theo chương đang đọc, nhường trang hiện tại) và **Dịch toàn bộ sách chạy nền** (FGS `dataSync` chạy từ chương hiện tại trở đi, Pause/Resume/Stop), mặc định chỉ tự chạy cho dịch trên máy để bảo vệ API trả phí, đồng thời giữ cache `SavedTranslations` cho truyện web chưa lên kệ. | [`docs/fork/mypretranslate.md`](docs/fork/mypretranslate.md) |

## Bảng chỗ nối vào code gốc

Mọi chỗ đều có comment `Fork hook` hoặc comment của fork. Cập nhật từ
repo gốc thì kiểm tra đúng các chỗ này:

| File gốc | Chỗ nối | Gỡ bỏ |
|---|---|---|
| `gradle.properties` | giảm heap Gradle/Kotlin daemon cho máy 16 GB | khôi phục dòng `org.gradle.jvmargs` và bỏ `idletimeout` |
| `gradle/libs.versions.toml` | thêm bản `onnxruntime = "1.32.0"` + khai báo thư viện | xóa các dòng onnxruntime |
| `app/build.gradle.kts` | (textfix) 1 khối `lint { disable += "MissingTranslation" }` cho `values-vi` lẻ | xóa khối lint Fork hook |
| `app/build.gradle.kts` | 1 dòng `implementation(libs.onnxruntime.android)` | xóa dòng implementation + comment |
| `app/proguard-rules.pro` | 1 khối `-keep class ai.onnxruntime.**` (R8 cắt JNI của ONNX, release crash khi chạy mô hình) | xóa khối comment Fork hook |
| `app/src/foss/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch (kèm `savedTranslations` để đổi mô hình xóa cache) | xóa import + dòng |
| `app/src/play/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch (kèm `savedTranslations` để đổi mô hình xóa cache) | xóa import + dòng |
| `app/src/main/.../translate/TranslationSheet.kt` | 3 chỗ: ẩn câu gốc theo công tắc song ngữ; in nghiêng hội thoại MoxhiMT (truyền họ phông nghiêng vào `BodyContent`); nút "So sánh mô hình" MoxhiMT (`MoxhiCompareAction`) | xóa các khối Fork hook + import |
| `app/src/main/.../translate/PageTranslation.kt` | thêm cờ `bilingual` + `italic` vào `PageSwap`; cờ `italicDialogue` vào `SentenceTranslator`; ghép câu gốc + bản dịch khi tạo swap | xóa các khối Fork hook |
| `app/src/main/.../translate/ServiceTranslate.kt` | trả cờ song ngữ + cờ nghiêng thoại theo công tắc MoxhiMT trong translator của trang | xóa các override + import |
| `app/src/main/.../translate/TranslationSettingsScreen.kt` | báo cho `TranslationSettingsTracker` lúc mở/đóng màn hình cài đặt dịch (trì hoãn dịch lại trang tới khi đóng) và lúc bấm xóa bản dịch đã lưu | xóa `DisposableEffect` + lời gọi `notifyCacheCleared()` |
| `app/src/main/.../reader/PageSwaps.kt` | gửi cờ `bilingual`/`italic` xuống JS; `pre-wrap` cho đoạn song ngữ; tạm mở bọc/bọc lại span nghiêng khi nhận swap mới (giữ nguyên node gốc) và mở bọc khi restore | xóa các khối Fork hook trong JS + dòng JSON |
| `app/src/main/.../reader/ReaderScreen.kt` | quan sát công tắc song ngữ, nghiêng thoại, **bộ mô hình chọn**, **cửa sổ ngữ cảnh**, **bảng thuật ngữ**, **cài đặt dịch của app gốc** (`translationProvider`/model/ngôn ngữ đích/ngữ cảnh) và sự kiện xóa cache; trì hoãn tới khi đóng cài đặt dịch, ưu tiên cặp ngôn ngữ của lượt đang chạy (kể cả truyện web chưa lên kệ) rồi chạy lại `changeTranslation` | xóa các khối Fork hook `moxhiSwitches`/`PageTranslationSettingsSnapshot` |
| `app/src/main/.../companion/ChapterMap.kt` | (lỗi gốc, không phải tính năng) `of()` tra vị trí file bằng map thay vì quét lại cả reading order cho từng mục mục lục — hết ANR khi mở truyện vài nghìn chương | khôi phục vòng quét `readingOrder.indices.filter` |
| `app/src/main/.../reader/ReaderViewModel.kt` | tham số `scriptConversion` (mặc định null), gắn trong `factory`, 1 dòng `wrapIfTraditional` trong `onCreatePublication` | xóa tham số, lần gắn, dòng gọi, import |
| `app/src/main/.../reader/ReaderViewModel.kt` | (textfix) tham số `textFix` (mặc định null), 1 dòng gắn trong `factory`, 2 dòng trong `onCreatePublication` (`wrap` + `cleanManifest`) | xóa các khối Fork hook textfix |
| `app/src/main/.../translate/WholeBookPublication.kt` | (mymoxhimt) 1 `private val scriptConversion`, 1 dòng `wrapIfTraditional` trong `onCreatePublication`; (textfix) 1 `private val textFix`, 1 dòng `wrap` (dùng `bookUrl`) + 1 dòng `cleanManifest` trong `onCreatePublication` | xóa các dòng Fork hook |
| `app/src/main/.../translate/SentenceTranslations.kt` | (textfix) tham số `correct` (mặc định nguyên văn), áp khi đọc ra ở `resolve` / `resolveForPage` / `acceptedFor` / `acceptedContaining` (giữ bản thô trong cả cache lẫn `accepted`) | xóa tham số + helper `applyCorrection` |
| `app/src/main/.../translate/TranslationSheet.kt` | (textfix) áp quy tắc từ toàn cục/riêng sách lên kết quả dịch đoạn được chọn khi hiển thị | xóa khối `displayedOutcome` |
| `app/src/main/.../reader/annotations/SelectionPopup.kt` | (textfix) trường `onFixText`, 1 nút cuối `ActionButtons`, 1 import icon | xóa khối Fork hook + import |
| `app/src/main/.../reader/ReaderScreen.kt` | (textfix) state `fixSelection`, lambda `correct` khi dựng `SentenceTranslations`, LaunchedEffect revision, `onFixText` trong `selectionActionsFor`, render `TextFixRuleDialog` | xóa các khối Fork hook textfix |
| `app/src/main/.../ui/navigation/Routes.kt` | (textfix) route `TextFix` (4 dòng) | xóa 4 dòng |
| `app/src/main/.../MainActivity.kt` | (textfix) `onOpenTextFix` + nhánh render route | xóa 2 khối |
| `app/src/main/.../ui/settings/SettingsScreen.kt` | (textfix) tham số `onOpenTextFix`, 1 `ConnectionRow`, 1 import icon | xóa các khối + import |
| 10 file `res/values*/strings.xml` | (textfix) chuỗi `textfix_*` (22 chuỗi; kèm thư mục mới `values-vi`) | xóa các dòng `textfix_` + xóa `values-vi` |
| 9 file `res/values*/strings.xml` | thêm chuỗi `moxhi_*` (48 chuỗi ở bản gốc, 44 bản dịch; 5 tên không dịch: `moxhi_label` + 4 tên mô hình; cộng `moxhi_update_check_failed` ở `values-vi`) | xóa các dòng `moxhi_` |
| `app/src/main/.../tts/SpeechReadAloud.kt` | `speed` + `setSpeed` đổi hướng về `MyReadAloudSpeed.of` (mytts) | xóa import + khôi phục 2 dòng dùng `ReadAloudSpeed` |
| `app/src/main/.../tts/ReadAloudPlayer.kt` | gọi `MySpeedButton` thay `SpeedButton` của gốc | xóa import + đổi lại tên gọi |
| `app/src/main/.../tts/ReadAloudService.kt` | nút chu kỳ tốc độ + nhãn MediaSession đi qua `MyReadAloudSpeed` | xóa import + khôi phục 2 dòng gọi hàm gốc |
| `app/src/main/.../tts/PcmOutput.kt` | ngân sách stall chia theo `MyReadAloudSpeed.minimum()` | xóa import + khôi phục 1 dòng |
| `app/build.gradle.kts` | (myupdate) `FORK_BUILD` trong `defaultConfig` (bump cùng `versionCode` mỗi lần phát hành fork) | xóa dòng `buildConfigField` + comment |
| `app/src/main/AndroidManifest.xml` | (mymoxhimt) 1 `<service>` `MoxhiDownloadService` (`foregroundServiceType="dataSync"`) để giữ lượt tải mô hình khi chuyển app | xóa khối `<service>` + comment |
| `app/src/main/AndroidManifest.xml` | (myupdate) quyền `REQUEST_INSTALL_PACKAGES` + provider FileProvider `${applicationId}.myupdate` | xóa quyền + khối provider |
| `app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt` | (myupdate) 2 import + `LaunchedEffect` gọi `onAppStart()` + `MyUpdateHost()` ngay sau `LiseurApp` | xóa 2 import + khối Fork hook |
| `app/src/main/kotlin/com/chmouel/liseur/ui/settings/SettingsScreen.kt` | (myupdate) 1 import + hàng `MyUpdateSettingsRow()` trong nhóm About (tự vẽ `RowDivider()` khi bật) | xóa import + các dòng Fork hook |
| 10 file `res/values*/strings.xml` | (myupdate) chuỗi `myupdate_*` (26 chuỗi) | xóa các dòng `myupdate_` |
| `docs/PRIVACY.md` | (myupdate) mục "App updates from GitHub (fork builds)" trong Network access | xóa mục đó |
| `app/src/main/kotlin/.../ui/navigation/Routes.kt` | (mywebnovel) thêm `Route.WebNovel` (5 dòng) | xóa `WebNovel` khỏi `Route`, `tag`, `objectRoutes` |
| `app/src/main/kotlin/.../MainActivity.kt` | (mywebnovel) truyền `onOpenWebNovel` vào `LibraryRoute`/`SettingsScreen`, thêm nhánh `Route.WebNovel` | xóa các dòng `Fork hook` `onOpenWebNovel` và nhánh `Route.WebNovel` |
| `app/src/main/kotlin/.../ui/library/LibraryScreen.kt` | (mywebnovel) tham số `onOpenWebNovel` + 1 nút mở nhanh trên `TopAppBar` khi module bật | xóa import `Public`, tham số và khối nút `Fork hook` |
| `app/src/main/kotlin/.../ui/settings/SettingsScreen.kt` | (mywebnovel) tham số `onOpenWebNovel` + 1 hàng `WebNovelSettingsRow` | xóa tham số + 2 dòng `Fork hook` |
| `app/src/main/kotlin/.../reader/ReaderViewModel.kt` | (mywebnovel) tham số `webNovel`, wrap `container` trong `onCreatePublication`, gọi `enableNetwork()` sau `open()` | xóa tham số, lần gắn trong `factory` và các khối `Fork hook` |
| 10 file `res/values*/strings.xml` | (mywebnovel) chuỗi `webnovel_*` | xóa các dòng `webnovel_` |
| `app/src/main/AndroidManifest.xml` | (mypretranslate) khai báo `<service>` `PreTranslateService` (`foregroundServiceType="dataSync"`) | xóa khối `<service>` + comment |
| `app/src/main/kotlin/.../AppContainer.kt` | (mypretranslate) mở rộng `present` trong `savedTranslationsOpening` cho các file EPUB hiện có trong `files/mywebnovel/` (trên `Dispatchers.IO`), và bọc `pageTranslations` bằng `SessionFallbackPageTranslationCache` | khôi phục `present` 1 dòng và `book` gọi thẳng `savedTranslations.forBook(bookUrl)` |
| `app/src/main/kotlin/.../translate/WholeBookPublication.kt` | (mypretranslate) overlay `WebNovelFeature.wrap` trong `onCreatePublication` | xóa field + lời gọi `wrap` |
| `app/src/main/kotlin/.../translate/TranslationSettingsScreen.kt` | (mypretranslate) chèn `PreTranslateSettingsGroup()` trước `WholeBookTranslationsGroup()` | xóa lời gọi `PreTranslateSettingsGroup()` |
| `app/src/main/kotlin/.../reader/ReaderScreen.kt` | (mypretranslate) theo dõi chương hiện tại & trạng thái trang bận để chạy `PreTranslateController`, vẽ `PreTranslateReaderStrip` | xóa khối `Fork hook` `preTranslate*` |
| 10 file `res/values*/strings.xml` | (mypretranslate) chuỗi `pretranslate_*` | xóa các dòng `pretranslate_` |

Ngoài ra: toàn bộ code tính năng nằm trong các file/danh mục riêng thêm mới —
xem mục "file mới hoàn toàn" trong từng file chi tiết (xóa danh mục là gỡ hết).

## Phát hành fork

- **v0.38.0-fork.3** (15/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.3`, `versionCode 125`,
  `FORK_BUILD 3`, release kèm `app-play-release.apk` (221.0 MB) + `app-foss-release.apk` (159.8 MB).
  Nội dung: tách riêng công cụ dịch từ khóa tìm kiếm trong `mywebnovel` (không dùng chung mô hình dịch
  đọc sách), mặc định **Google Dịch (trực tuyến)** tự nhận diện ngôn ngữ gõ (`sl=auto`) và dịch sang
  đúng ngôn ngữ nguồn truyện, tự dự phòng sang công cụ trên máy nếu lỗi, đồng thời sửa nhận diện đầy đủ
  nguyên âm tiếng Việt có dấu cho các công cụ offline.
- **v0.38.0-fork.2** (14/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.2`, `versionCode 124`,
  `FORK_BUILD 2`, release kèm `app-play-release.apk` (221.0 MB) + `app-foss-release.apk` (159.8 MB).
  Nội dung: rà soát và gia cố toàn diện 6 module fork (`myupdate`, `mytts`, `mytextfix`, `mymoxhimt`,
  `mypretranslate`, `mywebnovel`) cùng `values-vi`: xác thực SHA-256/HTTPS và giữ APK qua bước xin quyền
  cài ở `myupdate`; chặn giá trị bất thường và tinh chỉnh bước tốc độ/TalkBack ở `mytts`; sửa mapping
  khoảng trắng/zero-width/entity, bảo toàn `WebNovelContainer` và lọc TOC cùng cấp ở `mytextfix`; sửa beam
  search, hủy ONNX theo coroutine, FGS `ACTION_CANCEL` crash trên Android 12+ và quản lý mô hình/so sánh
  ở `mymoxhimt`; đồng bộ `sessionFallbackCaches`, khóa trạng thái, bỏ qua chương web chưa tải và phục hồi
  tiến độ chuẩn ở `mypretranslate`; khóa `Mutex` build EPUB, kiểm tra magic bytes ảnh bìa, giữ trạng thái
  tìm/duyệt và tối ưu `DisplayTranslateSnapshot` ở `mywebnovel`.
- **v0.38.0-fork.1** (14/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.1`, `versionCode 123`,
  `FORK_BUILD 1`, release kèm `app-play-release.apk` (220.9 MB) + `app-foss-release.apk` (159.7 MB).
  Nội dung: đồng bộ nền Liseur `v0.38.0`, thêm nguồn truyện mạng `mywebnovel` (đọc online, tải EPUB,
  tìm kiếm song song, dịch hiển thị, hỗ trợ mục lục phân trang `sudugu520`), thêm `mypretranslate`
  (dịch trước N chương cuốn chiếu mặc định `5` + dịch toàn bộ nền qua Foreground Service + giữ cache
  khi Ngừng → bật lại cùng mô hình), giữ tải mô hình MoxhiMT qua Foreground Service hỗ trợ nối tiếp
  `Range`, cập nhật trang đang dịch theo thay đổi cài đặt/mô hình, và áp quy tắc `mytextfix` đồng
  bộ mọi bề mặt đọc/dịch.
- **v0.37.0-fork.4** (13/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.37.0-fork.4`, versionCode 122,
  release kèm `app-play-release.apk` (220 MB) + `app-foss-release.apk` (159 MB). Nội dung:
  chữ ký mô hình (revision + SHA-256), sửa dấu câu, bảng thuật ngữ, nút Speed test và số
  đo thật trong mô tả mô hình. Chưa cài bản release lên máy thật để smoke test (chỉ mới
  bản `.dev`) — coi mục "Đã kiểm tra" của `docs/fork/moxhimt.md`.
- **v0.37.0-fork.1** (12/2026): tag + release GitHub kèm 2 APK release ký
  bằng khóa riêng của fork (`github.com/thanhson251189/my-liseur` → Releases).
  Khóa nằm ở `Documents\liseur-fork-signing` — **mất thư mục đó là hết đường
  cập nhật**, nhớ giữ backup. Không gửi F-Droid / Google Play.
- Trước khi upload mỗi bản release: chạy
  `apksigner verify --print-certs` trên cả hai APK và đối chiếu SHA-256
  `1B:FA:19:49:...:4F:4B:AA` (đầy đủ ở quy tắc 10). Lệch vân tay là build
  sai khóa — build lại, đừng đăng.
- Mỗi lần phát hành: tăng `versionCode` và `FORK_BUILD` thêm 1 trong
  `app/build.gradle.kts`, gắn tag `v<versionName>-fork.<FORK_BUILD>`, giữ
  nguyên tên APK mặc định `app-foss-release.apk` / `app-play-release.apk`
  (tính năng tự cập nhật tìm đúng hai tên này trong release).

## Cách cập nhật từ repo gốc sau này

1. Merge code gốc như bình thường; dò lại từng dòng trong bảng chỗ nối ở trên.
2. Mở file chi tiết của tính năng liên quan (cột "Chi tiết") và làm theo mục
   "kiểm tra sau khi kéo code gốc" của nó.
