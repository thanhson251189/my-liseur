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
     (`adb install -r`) lên gói `com.chmouel.liseur.fork.dev` (không cần build đồng
     thời cả 3 bản `playDebug` / `playDev` / `fossDebug`).
   - Chỉ chạy thêm `lintPlayDebug` và bản `foss` (`testFossDebugUnitTest`,
     `assembleFossDebug`) khi chốt tính năng lớn, đụng vào phần dùng chung
     giữa 2 flavor, hoặc trước khi phát hành release.
   - Khi chạy cả `play` và `foss`, chạy tuần tự để KSP/Room không ghi đè
     song song file schema trong `app/schemas/`.
   - Gate tự động: cài hook một lần mỗi máy clone mới bằng
     `pre-commit install --hook-type pre-push` (chạy `testPlayDebugUnitTest`,
     `lintPlayDebug` và build 2 APK release trước khi push; chỉ bỏ qua khi cố
     ý bằng `git push --no-verify`). Push nhánh `my-app` lên GitHub cũng chạy
     CI đầy đủ như `main`.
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
    `apksigner verify --print-certs` (xem `docs/fork/releases.md`).
    - Định danh cố định của fork từ sau `v0.39.0-fork.7`: mọi bản build từ nay
      giữ `applicationId = "com.chmouel.liseur.fork"` (bản `dev` là
      `com.chmouel.liseur.fork.dev`), giữ nguyên `namespace = "com.chmouel.liseur"`,
      và tên hiển thị là `My Liseur` (`dev`: `My Liseur (dev)`) để tách hẳn khỏi
      Liseur trên Google Play / F-Droid.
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
    - Kiểm tra máy thật: luôn dùng gói `com.chmouel.liseur.fork.dev` (không đụng
      `com.chmouel.liseur.fork`), và trên Android 15 thiếu `sqlite3` trong `run-as`
      thì kéo DB bằng `adb exec-out "run-as com.chmouel.liseur.fork.dev cat databases/<ten>.db"`
      (+ `-wal`) để đọc trên máy tính.
    - Nguồn truyện mạng (`mywebnovel`): khi thêm nguồn mới, bắt buộc kiểm tra
      trên truyện dài (>1.000 chương) xem **mục lục có phân trang** (như
      `sudugu520` dùng `p-2.html#dir`) và **chương có chia nhiều trang con**
      hay không; luôn resolve link phân trang tương đối theo URL thư mục
      sách (không phải gốc domain) và khử trùng theo `chapterPath`.
    - Google Drive (bản Play): OAuth Android không nhúng client ID, Google
      Play Services khớp theo `(applicationId, SHA-1)` và cần bật **Google
      Drive API** đúng project.
      - Bản dev: gói `com.chmouel.liseur.fork.dev`, ký bằng debug key
        `androiddebugkey` (`~/.android/debug.keystore`, mật khẩu `android`),
        SHA-1 `A6:82:CC:84:C7:9D:3E:97:55:6C:67:5C:DE:50:11:9A:B2:DB:DD:64`.
        Đã khai báo OAuth client và xác nhận chạy được trên máy thật
        (18/12/2026).
      - Bản release: gói `com.chmouel.liseur.fork`, ký bằng khóa fork
        `liseur-fork` (`fork-release.p12`), SHA-1
        `7C:F5:48:26:C8:66:D3:AF:16:75:E8:00:77:23:B6:75:CF:36:0A:CD`.
        Phải tạo thêm Android OAuth client cho đúng gói này + SHA-1 này,
        nếu không sẽ báo "Could not authorize/reach Google Drive".
    - `ReaderScreen.kt` giữ dưới trần 64 KB method của JVM (hiện ~59,3 KB,
      ~90,5%): mỗi tính năng mới chỉ thêm **1 lời gọi hàm** và gom logic/
      `remember`/state vào file hook riêng như
      `mypretranslate/PreTranslateReaderHooks.kt`, `mymoxhimt/MoxhiReaderHooks.kt`;
      các hook hiện có (textfix, bilingual-colors, focus…) là ngoại lệ đã ổn
      định — trước khi thêm inline mới, tách bớt một khối cũ rồi đo lại
      bytecode, tránh `MethodTooLargeException`.
    - Chuỗi mới thêm đủ 10 file gốc + `values-vi` (11 file); lint
      `MissingTranslation` đã bật lại để nhắc.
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
| MoxhiMT — dịch Trung→Việt trên máy | Đang dùng, đã xác nhận trên máy thật | Cách dịch chạy mô hình ONNX ngay trên điện thoại (không cần mạng/khóa API), **chọn được 4 mô hình** trong Cài đặt: MoxhiMT-60 int8 ~87 MB (mặc định), MoxhiMT-30 FP32 ~234 MB, HachimiMT-30 int8 ~57 MB, HachimiMT-60-QT fp16 ~150 MB — tải/cài/xóa độc lập (xóa mô hình không dùng mà không mất cache); đổi mô hình có hộp thoại xác nhận và **xóa cache câu dịch cũ** để mô hình mới dịch lại. Nút **"So sánh mô hình"** trong khung dịch: bôi đen câu → cùng đoạn gửi mọi mô hình đã tải kèm nút **Dùng** chuyển thẳng mô hình. Nút **"Speed test"** ở Cài đặt: đo ms/câu và MB của từng bộ ngay trên máy. Sửa chọn beam (`finished.ifEmpty { live }`), hỗ trợ hủy giải mã ONNX tức thì theo coroutine, giữ FGS tải nền an toàn trên Android 12+, **Sửa dấu câu** (`MoxhiPolish`), **Bảng thuật ngữ** (`MoxhiGlossary`), đọc song ngữ Trung–Việt, lời thoại in nghiêng giữ highlight đọc to, giản thể hóa sách phồn thể và dịch đủ `values-vi`. UX 18/12/2026: xóa mô hình/ thuật ngữ có xác nhận kèm dung lượng, nút tải ghi MB, nhãn "Ẩn, vẫn tải tiếp", gợi ý So sánh khi chưa đủ 2 mô hình, chú thích Đo tốc độ. | [`docs/fork/moxhimt.md`](docs/fork/moxhimt.md) |
| Sửa từ & Dọn rác (`mytextfix`) | Đã nối, đã xác nhận trên máy thật | Bôi đen từ/câu (trong sách hoặc bản dịch) → "Sửa từ" (mặc định phạm vi *"Sách này"* khi đang đọc, tách nút xóa sạch/hủy, nút xóa nhanh ô thay) → quy tắc toàn cục hoặc riêng sách, tách chuẩn hóa tìm/thay có ánh xạ khoảng trắng/ký tự ẩn & HTML entity. Quản lý quy tắc bằng `LazyColumn` có ô tìm kiếm, Snackbar hoàn tác khi xóa và tự dọn rule khi xóa sách. Dọn rác: bỏ dòng tiêu đề chương lặp trong trang, sửa tag `<p/>`/`<p>` hỏng, xóa đoạn quảng cáo lặp, ẩn chương trùng tên cùng cấp TOC khỏi mục lục và bỏ qua khi lật trang (bảo vệ truyện mạng chưa tải). File EPUB gốc không bị sửa. DB riêng `mytextfix.db`, công tắc riêng. Thêm 12/2026: **regex**, **xem trước** trong hộp thoại, **nhập/xuất** bộ luật JSON (DB v2, cột `is_regex`). UX 18/12/2026: gợi ý lý do khóa Lưu, nhãn nút Xóa từ rõ nghĩa. UX 21/12/2026: ô Thay bằng điền sẵn chữ bôi đen như bản đầu (bấm × để xóa nhanh), hàng Mọi sách/Sách này giãn full chiều ngang + chia đều, nút thông tin cho Biểu thức chính quy và công tắc Sửa từ trong bản dịch. | [`docs/fork/textfix.md`](docs/fork/textfix.md) |
| Hy-MT3 — dịch trên máy, đa ngôn ngữ | **Đã gỡ (12/2026)** | Model 1.8B chạy trên máy dịch quá chậm (~6 chữ/giây trên chip MediaTek), không cứu được bằng cấu hình. Bài học còn giữ trong file chi tiết. | [`docs/fork/hyllm.md`](docs/fork/hyllm.md) |
| mytts — tốc độ đọc 0,5×–3× bước 0,1 | Đang dùng, đã xác nhận trên máy thật; khôi phục 20/12/2026 sau khi thử bản gốc | Nút tốc độ đọc to/audiobook thay bằng **thanh trượt 0,5×–3× bước 0,1** (26 mức, nút `-`/`+` `0,1×`, 4 nút nhanh `0,8×`/`1×`/`1,5×`/`2×`, TalkBack `stateDescription`, lưu khi nhả tay/đóng menu) và nút chu kỳ tai nghe 7 mức `0,8×–2,5×`. Gộp upstream 20/12/2026 từng bỏ tạm để dùng thanh trượt 0,75×–3× bước 0,05 của bản gốc (`AudiobookSpeedSheet`), nhưng dùng thật thấy không hợp nên đã khôi phục module `mytts/`, test, chuỗi `read_aloud_speed_button` (10 locale) và gắn lại 4 hook lên trình nghe hợp nhất (`SpeedButton` gọi `MySpeedButton(feature, audiobook = audio != null)` cho cả đọc to lẫn audiobook). Không có công tắc riêng (ngoại lệ có chủ đích ghi ở `docs/fork/mytts.md`). | [`docs/fork/mytts.md`](docs/fork/mytts.md) |
| Tiếng Việt đủ chuỗi + chọn ngôn ngữ (`vietnamese`) | Đã nối, đã rà bản dịch máy; chưa kiểm tra trên máy thật | `values-vi` dịch đủ 2673 khoá (toàn bộ chuỗi app gốc + chuỗi fork, plurals chỉ dạng `other`), thêm **Tiếng Việt** vào danh sách chọn ngôn ngữ (`AppLanguage.VIETNAMESE`), bật lại lint `MissingTranslation` (gỡ khối tắt trong `app/build.gradle.kts`); bản dịch nền dịch máy đã chuẩn hoá thuật ngữ, giữ nguyên tên riêng và placeholder; rà 20/12/2026 sửa 98 chuỗi (tô sáng, xếp hạng/nhận xét, ôn tập, Calibre, liseur-sync, tệp, Chạm…). | [`docs/fork/vietnamese.md`](docs/fork/vietnamese.md) |
| Tự cập nhật (`myupdate`) — cập nhật từ GitHub Release của fork | Đã nối, chưa kiểm tra trên máy thật | Chọn 3 chế độ tự kiểm tra (**Khi mở app** [mặc định] / **Mỗi ngày** / **Tắt**), kèm kiểm tra khi quay lại app từ nền sau 60s; hiện hộp thoại kèm **ghi chú phát hành cuộn được**, tải APK đúng flavor qua file `.part` tạm + đổi tên nguyên tử, đối chiếu HTTPS & SHA-256 64-hex (kể cả khi `digest: null`), **giữ lại APK đã tải** qua bước xin quyền `REQUEST_INSTALL_PACKAGES` rồi mở cài đặt hệ thống. Chỉ chạy ở bản release của fork. UX 18/12/2026: tự kiểm tra ngầm không tự mở hộp thoại, trạng thái hiện ở hàng Cài đặt, giải thích bước "Cho phép cài". | [`docs/fork/myupdate.md`](docs/fork/myupdate.md) |
| Nguồn truyện mạng (`mywebnovel`) — đọc online & tải EPUB | Đã nối, đã xác nhận trên máy thật (riêng tab Nhật ký/Đã lưu mới pass test + build, chưa kiểm tra máy thật) | Module riêng kéo truyện từ web (`sudugu520`, `piaotia`, `txt520`, `xszj`) có công tắc bật/tắt từng nguồn, sửa domain dự phòng, bộ lọc thông minh & ẩn nguồn 18+, **tìm kiếm gộp song song** (giữ nguyên kết quả & vị trí duyệt khi xem chi tiết rồi quay lại), **công cụ dịch từ khóa tìm kiếm riêng** (mặc định **Google Dịch trực tuyến** tự nhận diện ngôn ngữ gõ và dịch sang ngôn ngữ của nguồn truyện, tự dự phòng sang công cụ trong app, cho đổi trong Cài đặt), dán link bỏ `?`/`#`, **dịch hiển thị tách độc lập hoàn toàn khỏi `translationProvider` của trình đọc** (Trung→Việt tự động ưu tiên **QT Translator** → **MoxhiMT** → ML Kit, tối ưu bằng `DisplayTranslateSnapshot` qua `CompositionLocal` + lọc chương cả tên gốc lẫn tên dịch), dịch mô tả từng đoạn độc lập (bỏ qua dòng dấu câu `……`, timeout riêng từng đoạn, giữ ngắt đoạn `\n\n`, không cache bản dịch dở) + xem trước 6 dòng kèm nút **Xem thêm/Thu gọn**, tiêu đề màn hình 1 dòng. **3 tab Nguồn / Nhật ký / Đã lưu**: Nhật ký tự ghi mọi truyện đã mở/tải, Đã lưu chỉ chứa truyện người dùng bấm bookmark (nút ở chi tiết & từng dòng; bỏ lưu không xóa cache/chương). Đọc online qua Readium (kể cả khi ẩn nút thư viện) kèm LRU 20 chương, tải offline EPUB khóa `Mutex` theo sách + kiểm tra ảnh bìa thật (JPEG/PNG/GIF/WebP). DB riêng `mywebnovel.db` (v3, `MIGRATION_1_2` + `MIGRATION_2_3` thêm cột `favorite`). UX 18/12/2026: lối vào nằm trong menu ⋮ Thư viện, lưu sớm dòng truyện để bookmark/kệ sách dùng ngay, gợi ý mục lục rỗng, tìm kiếm gợi ý bật dịch từ khóa, danh sách nguồn mô tả + gợi ý nguồn tắt, dialog tải có tóm tắt/tùy chọn nâng cao, thay lỗi kỹ thuật thô, tiêu đề dự phòng. Bổ sung 24/12/2026: **tự động tải tiếp khi cuộn gần cuối** danh sách duyệt nguồn (phân trang `WebNovelBrowsePage.nextPagePath` cho `sudugu520`/`piaotia`/`txt520`, `xszj` một trang), **dạng xem lưới** bìa lớn cho tất cả danh sách truyện (tìm kiếm, duyệt nguồn, Nhật ký, Đã lưu; nút đổi dạng trên thanh trên, lưu `grid_view`), **tải file TXT** từ nguồn có tag `TXT_DOWNLOAD` (`sudugu520` ghép các phần `/txt/?id=…&p=…`, `txt520` `DownSys`) → lưu bản UTF-8 vào thư mục Tải về + tự chuyển thành EPUB trên kệ và có nút mở trong trình đọc; sửa trang dịch đứng ở chỗ cũ sau khi tắt màn hình nghe truyện (tự quay về câu đang đọc khi `ON_START`/`ON_RESUME` qua `shouldReturnToVoiceOnWake` kể cả khi dừng bằng tai nghe lúc tắt màn hình, chờ `!returnStillWanted()` trong `capturePausedPage`, đưa trang dịch về câu nghe cuối khi phiên đã dừng nền, bỏ qua reflow dịch trang khi xét rời giọng đọc). | [`docs/fork/mywebnovel.md`](docs/fork/mywebnovel.md) |
| Dịch trước theo chương & Toàn bộ (`mypretranslate`) | Đã nối, đã pass unit test JVM | Thêm chế độ **Dịch trước N chương cuốn chiếu** (mặc định `5`, chỉnh `1–20`) và **Dịch toàn bộ sách chạy nền** (FGS `dataSync` kèm WakeLock 6h, Pause/Resume giữ nguyên số đếm & vị trí, Stop không tự chạy lại khi lật trang), mặc định chỉ tự chạy cho dịch trên máy để bảo vệ API trả phí, tự bỏ qua chương web chưa tải kèm thông báo số chương bỏ qua, đồng thời giữ cache `SavedTranslations` qua `sessionFallbackCaches` dùng chung. UX 18/12/2026: mặc định Tắt; nếu `onDeviceOnly` chặn dịch vụ ngoài máy thì dừng ở trạng thái Tạm dừng kèm lỗi rõ ràng. | [`docs/fork/mypretranslate.md`](docs/fork/mypretranslate.md) |
| QT Translator (`myqt`) — dịch nhanh theo từ điển trên máy | Đã nối, đã xác nhận trên máy thật | Dịch tức thì Trung→Việt (<1 ms/câu) thuần Kotlin/FOSS trên cả `play` và `foss`, dùng từ điển nhị phân `QTDB` mmap từ gộp Google Drive + vBook (~828k VietPhrase, 175k+2.6k Names, 16.7k Phiên âm, 693 luật số/`{0}`), hỗ trợ chế độ **VietPhrase / Hán–Việt**, văn phong **Cổ điển / Hiện đại**, kho Name mở rộng, lược `的/了/着`, song ngữ, in nghiêng lời thoại, nhập file `.txt` đè và đặt làm ưu tiên #1 cho dịch hiển thị `mywebnovel`. UX 18/12/2026: xác nhận trước khi xóa override, chú thích định dạng + mô tả 3 file, báo lỗi nhập cụ thể (rỗng/quá lớn/đọc lỗi). 21/12/2026: nút thông tin cho Chế độ dịch + Văn phong. | [`docs/fork/myqt.md`](docs/fork/myqt.md) |
| Nhập sách văn bản (`myimport`) | Đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật | Nhập TXT/Markdown/HTML (tối đa 64 MB) → tự nhận mã hóa (BOM, UTF-8, GB18030, Big5, UTF-16), đọc metadata `书名/作者`, chia chương (`第X章`, `序章`, `Chapter N`, `# heading` hoặc regex riêng), chương quá dài cắt theo đoạn ≤20k ký tự, dựng EPUB 3 nội bộ tại `files/myimport/<sha256>.epub` rồi đưa lên kệ qua `importExternalBook`. UX 18/12/2026: hủy giữa chừng, Thử lại đúng request/Chọn file khác, hiện chi tiết lỗi, gom mã hóa/mẫu chia chương vào Tùy chọn nâng cao. **Tự dọn rác khi nhập** (18/12/2026, mặc định bật, 4 tùy chọn con bật/tắt riêng): chương trùng tên + nội dung giống hệt (giữ bản đầu, cùng tên khác nội dung giữ cả hai), dòng tiêu đề lặp đầu chương, quảng cáo theo mẫu đa ngôn ngữ (Trung/Việt/Anh/Nhật/Hàn + URL/tên miền + dòng lỗi font `??`), quảng cáo lặp ≥ nửa số chương (dòng ≥12 ký tự, ≥3 chương); hiện tóm tắt số đã bỏ, đổi tùy chọn tự dọn lại bản xem trước; file mẫu 5.27 MB giảm 489→485 chương, bỏ 369 dòng quảng cáo. 21/12/2026: nút thông tin cho Tự dọn rác khi nhập. | [`docs/fork/myimport.md`](docs/fork/myimport.md) |
| Màu chữ song ngữ (`bilingual-colors`) | Đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật | Trong Cài đặt MoxhiMT/QT Translator, bật Song ngữ có thêm 2 hàng **Màu chữ bản gốc** / **Màu chữ bản dịch** (dùng chung một bộ màu cho cả 2 mô hình): mặc định theo giao diện sáng/tối của app (`null` = `theme.foreground`), hoặc tự chọn bằng 3 thanh R/G/B + mã Hex, có nút Mặc định và xem trước; ấn Song ngữ tắt thì ẩn màu. Màu thể hiện trên trang dịch song ngữ (tô 2 span trong `PageSwaps`, đổi màu cập nhật tại chỗ không dịch lại) và trong Focus Reading song ngữ (kể cả Focus đi theo Đọc to). | [`docs/fork/bilingual-colors.md`](docs/fork/bilingual-colors.md) |
| Focus Reading trên trang đã dịch + đi theo Đọc to (`focus-translation`) | Đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật | Mở Focus Reading ngay trên trang đang dịch (trước bị tắt vì đọc XHTML gốc thay vì bản dịch): câu hiện trong Focus là bản dịch tiếng Việt, giữ locator câu gốc để đồng bộ trang/lưu vị trí/thoát đúng chỗ; **song ngữ** hiện `nguyên văn\nbản dịch`; dùng chung `SentenceTranslations` (dịch vụ/model/cache/TextFix) của lượt dịch trang và tạm dừng lượt dịch trang khi Focus mở để tránh dịch trùng; lỗi dịch quay về nguyên văn. Khi đang **Đọc to** (kể cả đọc bản dịch), bật Focus Reading không làm mất giọng đọc: Focus nhảy theo câu đang đọc (song ngữ ghép nguyên văn + bản dịch), HUD chỉ còn play/pause + câu trước/sau điều khiển thẳng giọng đọc; hết phiên đọc thì tự thoát Focus. Chữ trong Focus tự thu cỡ bằng `TextMeasurer` để câu dài/song ngữ không bị cắt (tối thiểu 12sp, bớt padding dọc còn 40dp khi HUD ẩn). Không có công tắc riêng (ngoại lệ có chủ đích ghi ở `docs/fork/focus-translation.md`). | [`docs/fork/focus-translation.md`](docs/fork/focus-translation.md) |
| Dịch tên chương trong Chuyển đến/Mục lục (`mychaptertitles`) | Đã nối, đã pass unit test JVM; chưa kiểm tra máy thật | Trong trình đọc, nút/chip **Dịch tên chương** ở màn **Chuyển đến** (tab Chương) và **Mục lục**: hiện bản dịch (dòng chính) + tên gốc nhỏ bên dưới, dịch lười theo dòng đang xem qua đường Dịch hiển thị (`QT → MoxhiMT → ML Kit`, cache `web_translations`) + áp `TextFix`; so với ngôn ngữ đích thực tế, dùng mã ngôn ngữ sách (từ `GoToQuestions.bookLanguage`) để đoán chữ Latin nhập nhằng; tìm kiếm khớp tên gốc + map cục bộ (không mất khi cache >2000 chương); chỉ dịch nền toàn mục lục khi engine hiệu lực là QT; nút Mục lục theo theme trang; công tắc `SharedPreferences("mychaptertitles")` mặc định tắt; không ghi đè file sách. | [`docs/fork/mychaptertitles.md`](docs/fork/mychaptertitles.md) |
| OPUS-MT (`myenmt`) — dịch Trung/Việt → Anh trên máy | Đang dùng, đã xác nhận trên máy thật | Dịch ngoại tuyến Trung→Anh (`Xenova/opus-mt-zh-en`, ~177 MB, encoder int8 + decoder fp16) và Việt→Anh (`onnx-community/opus-mt-vi-en`, ~159 MB) chuẩn CC-BY-4.0 trên cả `play` và `foss`, dùng lại ONNX Runtime 1.32.0 sẵn có (0 dependency mới). Có tải/kiểm tra cập nhật/xóa từng cặp qua FGS (tự dọn file decoder cũ sau khi swap xong), Speed test, song ngữ + màu song ngữ, in nghiêng hội thoại, cửa sổ ngữ cảnh (có ⓘ), **tách câu dài tiếng Trung** (`ChineseClauseSplitter`, mặc định tắt, có ⓘ), `lengthPenalty = 1.0f`, bảng thuật ngữ (có ⓘ), chuyển phồn→giản cho sách Trung và sửa dấu câu `MoxhiPolish`. UX 28/12/2026: làm tròn MB half-up (`159 MB`), tách chuỗi mô tả song ngữ/đo tốc độ riêng (`myenmt_bilingual_detail`/`myenmt_benchmark_detail`), `FlowRow` cho nút Kiểm tra cập nhật/Xóa mô hình, đưa ⓘ vào `SwitchRow.info` để thẳng hàng công tắc, và tách nút hành động lỗi xuống hàng riêng trong `PageTranslationBar`. | [`docs/fork/myenmt.md`](docs/fork/myenmt.md) |
| Tùy chọn fork cho Google trên máy (`mymlkit`) | Đã sửa sau review 28/12/2026 (công tắc mặc định tắt, thuật ngữ chọn rõ nguồn/đích); đã pass unit test + lint 0 lỗi + build hai flavor + đã kiểm UI và học thuật ngữ trên máy thật | Thêm song ngữ (gom đoạn) + màu chữ song ngữ, in nghiêng lời thoại (4 công tắc gồm thêm **Chuẩn hóa dấu câu** `MoxhiPolish` và **Bỏ qua câu sai hệ chữ** `SourceScriptGuard`, tất cả **mặc định tắt** kèm nút `ⓘ`, tắt hết thì hành vi như bản gốc), bảng thuật ngữ (có ⓘ + `learnTerm` nhận mã nguồn/đích ML Kit do ngường dùng chọn từ gói đã tải, không đoán ký tự/đích toàn cục), fingerprint cache `model()` gộp thuật ngữ + 2 cờ (`polish`/`scriptGuard` cũng vào `modelRevision` để làm mới trang và dịch trước). Chỉ `app/src/play/`, `app/src/foss/` sạch ML Kit. | [`docs/fork/mymlkit.md`](docs/fork/mymlkit.md) |

## Bảng chỗ nối vào code gốc

Mọi chỗ đều có comment `Fork hook` hoặc comment của fork. Cập nhật từ
repo gốc thì kiểm tra đúng các chỗ này:

| File gốc | Chỗ nối | Gỡ bỏ |
|---|---|---|
| `gradle.properties` | giảm heap Gradle/Kotlin daemon cho máy 16 GB | khôi phục dòng `org.gradle.jvmargs` và bỏ `idletimeout` |
| `.github/workflows/build.yml` | (CI fork) thêm nhánh `my-app` vào `on.push.branches` (push `my-app` chạy full CI như `main`); `--max-workers=1` + heap `5120m` ở job `unit-tests` và `assemble`; thêm `:fork-core:testDebugUnitTest` vào job `unit-tests`; thêm `fork-core/**` vào `paths-filter` `code`/`android` | bỏ `my-app` khỏi `branches`, khôi phục các dòng `run` gốc, bỏ `fork-core/**` khỏi 2 filter |
| `.github/workflows/release.yml` | (fork tag) job `release` thêm `if: ${{ !contains(github.ref_name, '-fork.') }}` để tag `v*-fork.N` của fork không kích hoạt pipeline release của upstream | xóa dòng `if` + comment |
| `.pre-commit-config.yaml` | (gate fork) bật lại hook `assemble-release` (upstream đã comment từ `b26905ff`) và build cả `assembleFossRelease` + `assemblePlayRelease --max-workers=1`; cả 3 hook gọi `sh ./gradlew` để pre-commit chạy được trên Windows; hook `unit-tests` chỉ lọc module fork (`mytts`, `tts`, `mymoxhimt`, `myenmt`, `mymlkit`, `mychaptertitles`, `mypretranslate`, `mytextfix`, `myupdate`, `mywebnovel`, `bilingualcolors`, `ReadAloudAway*`…) + test upstream quanh chỗ nối (suite đầy đủ đỏ sẵn trên Windows; CI Linux chạy đủ khi push `my-app`); thêm hook `unit-tests-fork-core` + `fork-core/` trong `files`, bỏ filter `myqt`/`myimport` (test đã sang module) | comment lại khối `assemble-release` như upstream, bỏ `sh`, bộ lọc `--tests` và hook `unit-tests-fork-core` |
| `settings.gradle.kts` | (fork-core) `include(":app", ":fork-core")` | trả về `include(":app")` |
| `build.gradle.kts` | (fork-core) `alias(libs.plugins.android.library) apply false` | xóa 2 dòng |
| `gradle/libs.versions.toml` | (fork-core) plugin `android-library` trỏ cùng bản `agp`; thêm thư viện `kotlinx-coroutines-core` cho `WebNovelHttp`; `re2j` (fork-only) cho biểu mẫu chia chương của `myimport` | xóa dòng plugin + thư viện + comment |
| `app/build.gradle.kts` | (fork-core) 1 dòng `implementation(project(":fork-core"))` | xóa dòng + comment |
| `fork-core/` (thư mục mới) | (fork-core) Android library chứa engine thuần: `myqt` (4 file), `myimport` (6 file), `mywebnovel` (7 file), `mytextfix` (4 engine + entity `TextFixRule` tách khỏi `TextFixData.kt`), `myupdate` (`MyForkVersion.kt`), `mymoxhimt` (8 file) + test trong module (186 test); bỏ `internal` thành public API; 21/12/2026 thêm buildType `dev`/`devOptimized` để `assemblePlayDev` khớp variant | xóa thư mục + các dòng trên (chi tiết ở `docs/fork/fork-core.md`) |
| `app/src/main/.../tts/SpeechReadAloud.kt` | (mytts) `speed` (nhánh settings) + `setSpeed` dùng `MyReadAloudSpeed.of` (giữ `pendingSpeed` của upstream) | xóa import + khôi phục 2 dòng `ReadAloudSpeed.of` |
| `app/src/main/.../tts/ReadAloudPlayer.kt` | (mytts) thân `SpeedButton` (1 định nghĩa, dùng chung `ListeningPlayer` + đọc to) gọi `MySpeedButton(feature, audiobook = audio != null)` | xóa import + khôi phục thân `SpeedButton` gốc |
| `app/src/main/.../tts/ReadAloudService.kt` | (mytts) nút chu kỳ `MyReadAloudSpeed.next`, nhãn MediaSession `commandLabel` | xóa import + khôi phục `nextReadAloudSpeed`/`formatSpeedCommandLabel` |
| `app/src/main/.../tts/PcmOutput.kt` | (mytts) ngân sách stall chia theo `MyReadAloudSpeed.minimum()` | xóa import + khôi phục `ReadAloudSpeed.MIN` |
| `app/src/main/.../tts/DeviceSpeechService.kt` | (vietnamese/layout) khối ghi chú + nút mở cài đặt TTS xếp dọc (`Column` thay `Row` có `weight`) để chữ tiếng Việt/font lớn không bị ép còn 1 ký tự/dòng | trả lại `Row` như gốc |
| `app/src/main/.../ui/settings/SettingsScreen.kt` | (vietnamese/layout) `ConnectionRow` luôn đặt `badge` vào `FlowRow` của `headlineContent` (kèm `padding(bottom = 4.dp)`) thay vì `trailingContent`, tránh badge dài (như "Đang hoạt động") ép hẹp cột tiêu đề và phụ đề | khôi phục nhánh `largeFont` và đặt `badge` trong `trailingContent` |
| `app/src/main/kotlin/.../ui/settings/AppLanguage.kt` | (vietnamese) 1 dòng enum `VIETNAMESE("vi", "Tiếng Việt")` | xóa dòng enum + comment `Fork hook` |
| `app/src/test/.../ui/settings/AppLanguageTest.kt` | (vietnamese) 1 dòng test `vi-VN` → `VIETNAMESE` | xóa dòng test + comment |
| `app/src/main/res/values-vi/strings.xml` | (vietnamese) toàn bộ bản dịch tiếng Việt của `main` (mọi chuỗi app gốc + fork) | xóa thư mục `values-vi` |
| `app/src/main/res/values-vi/offline_dictionary.xml`, `app/src/foss/res/values-vi/crash.xml`, `app/src/play/res/values-vi/strings.xml` + `reporting.xml` | (vietnamese) bản dịch tiếng Việt cho chuỗi nằm ngoài `strings.xml` (từ điển ngoại tuyến, báo lỗi foss, chuỗi Gemini/ML Kit/Hardcover/Drive của play) | xóa các thư mục `values-vi` tương ứng |
| `gradle/libs.versions.toml` | thêm bản `onnxruntime = "1.32.0"` + khai báo thư viện | xóa các dòng onnxruntime |
| `app/build.gradle.kts` | 1 dòng `implementation(libs.onnxruntime.android)` | xóa dòng implementation + comment |
| `app/proguard-rules.pro` | 1 khối `-keep class ai.onnxruntime.**` (R8 cắt JNI của ONNX, release crash khi chạy mô hình) | xóa khối comment Fork hook |
| `app/src/foss/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch (kèm `savedTranslations` để đổi mô hình xóa cache) | xóa import + dòng |
| `app/src/play/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch (kèm `savedTranslations` để đổi mô hình xóa cache) | xóa import + dòng |
| `app/src/main/.../translate/TranslationSheet.kt` | 3 chỗ: áp quy tắc sửa từ lên bản dịch đoạn chọn (`TextFix`, chỉ bản dịch hiển thị; sheet luôn song ngữ, công tắc Song ngữ chỉ áp cho trang dịch); in nghiêng hội thoại MoxhiMT (truyền family Literata chỉ có face thường vào BodyContent để tự nghiêng, 21/12/2026); nút "So sánh mô hình" MoxhiMT (`MoxhiCompareAction`) | xóa các khối Fork hook + import |
| `app/src/main/.../translate/PageTranslation.kt` | thêm cờ `bilingual` + `italic` vào `PageSwap`; cờ `italicDialogue` vào `SentenceTranslator`; ghép câu gốc + bản dịch khi tạo swap; cờ `backfillSkipped` lấp bù các câu bị nhảy cóc trong cùng chương (ưu tiên ngay khi cuộn lên hoặc rảnh sau cửa sổ trước mắt) | xóa các khối Fork hook |
| `app/src/main/.../translate/PageTranslationBar.kt` | (myenmt/layout) đưa nút hành động lỗi (`action`, ví dụ `"Chọn dịch vụ khác"`) xuống hàng riêng căn phải dưới hàng ngôn ngữ/trạng thái để thông báo lỗi không bị bóp hẹp | trả lại `action?.let` vào cuối `Row` chính, bỏ `Column` bọc ngoài |
| `app/src/main/.../translate/PageTranslationSheet.kt` | (myenmt/manual) thêm `requireChange = true` cho `PageTranslationChoice.applies`, hiện nhãn `"Chọn ngôn ngữ"` khi `source == null` và `detectsLanguage == false`, thêm `PageTranslationStartSheet` mở từ menu `⋮ → Dịch` để chọn thủ công ngôn ngữ nguồn/đích/dịch vụ (tự điền đích duy nhất như `en` cho OPUS-MT mà không đổi cài đặt toàn cục; `stage` hủy `stageJob` cũ + `ensureActive` để không ghi đè lựa chọn mới hơn) | xóa `PageTranslationStartSheet`, trả `applies` và nhãn `translation_detected` gốc |
| `app/src/main/.../reader/ReaderTranslateMenu.kt` | (myenmt/manual) nhận `declared` + `onStart`; khi có thì mở `PageTranslationStartSheet`, ngược lại giữ dialog `SettingsScreen` gốc | xóa 2 tham số và nhánh `if` |
| `app/src/main/.../reader/ReaderScreen.kt` | (myenmt/manual) truyền `declared = publication.metadata.languages` và `onStart = ::changeTranslation` vào `ReaderTranslationSettings` | xóa 2 tham số này |
| `app/src/play/.../translate/MlKitTranslationService.kt` | (mymlkit) implement `ForkDisplayOptions`, tham số `preferences` tùy chọn, `model()` trả fingerprint thuật ngữ + cờ `pol`/`sg`, `SourceScriptGuard`/`MoxhiPolish` chỉ chạy khi bật công tắc, `learnTerm(source, wanted, fromCode, toCode)`, hiện `MlKitForkSettingsRows` | xóa các khối `Fork hook (MY_CHANGES.md, mymlkit)` + file `mymlkit/` |
| `app/src/main/.../reader/ReaderScreen.kt` | (mymlkit) chuyển thân `currentTranslationSettingsSnapshot()` sang `MoxhiReaderHooks.kt` (giảm bytecode `ReaderScreen.kt`) | khôi phục lời gọi trực tiếp |
| `app/src/main/.../translate/ServiceTranslate.kt` | trả cờ song ngữ + cờ nghiêng thoại theo công tắc MoxhiMT/OPUS-MT/QT và `ForkDisplayOptions` (ML Kit bản Play) trong translator của trang | xóa các override + import |
| `app/src/main/.../translate/TranslationSettingsScreen.kt` | báo cho `TranslationSettingsTracker` lúc mở/đóng màn hình cài đặt dịch (trì hoãn dịch lại trang tới khi đóng) và lúc bấm xóa bản dịch đã lưu | xóa `DisposableEffect` + lời gọi `notifyCacheCleared()` |
| `app/src/main/.../reader/PageSwaps.kt` | gửi cờ `bilingual`/`italic` xuống JS; `pre-wrap` cho đoạn song ngữ; không thụt đầu dòng lên `H1..H6`/căn giữa; gom song ngữ theo đoạn (`bilingualLayout`: nguyên đoạn gốc ở trên, nguyên đoạn dịch ghép ở dưới kèm tô sáng/màu/in nghiêng theo từng câu dịch); tạm mở bọc/bọc lại span nghiêng, áp lại tô sáng đọc to `activeSpoken` và neo vị trí `scrollY` khi lấp câu phía trên; `italicStyleFor` dùng alias `LiseurLiterataSlant`/`LiseurAtkinsonSlant` thay vì đổi sang Inter (21/12/2026) | xóa các khối Fork hook trong JS + dòng JSON |
| `app/src/main/.../reader/ReaderPreferencesMapper.kt` | (italic) 2 khai báo family `LiseurLiterataSlant`/`LiseurAtkinsonSlant` chỉ gồm face thường để Readium chèn @font-face, giúp lời thoại nghiêng chính font đang đọc | xóa 2 khối `addFontFamilyDeclaration` + comment `Fork hook` |
| `app/src/main/.../reader/ReaderScreen.kt` | quan sát công tắc song ngữ, nghiêng thoại, **bộ mô hình chọn**, **cửa sổ ngữ cảnh**, **bảng thuật ngữ**, **cài đặt dịch của app gốc** (`translationProvider`/model/ngôn ngữ đích/ngữ cảnh) và sự kiện xóa cache; trì hoãn tới khi đóng cài đặt dịch, ưu tiên cặp ngôn ngữ của lượt đang chạy (kể cả truyện web chưa lên kệ) rồi chạy lại `changeTranslation` | xóa các khối Fork hook `moxhiSwitches`/`PageTranslationSettingsSnapshot` |
| `app/src/main/.../companion/ChapterMap.kt` | (lỗi gốc, không phải tính năng; comment `Fork fix`) `of()` tra vị trí file bằng map thay vì quét lại cả reading order cho từng mục mục lục — hết ANR khi mở truyện vài nghìn chương | khôi phục vòng quét `readingOrder.indices.filter` |
| `app/src/main/.../reader/ReaderViewModel.kt` | tham số `scriptConversion` (mặc định null), gắn trong `factory`, 1 dòng `wrapIfTraditional` trong `onCreatePublication` (nhận `webNovelContainer`) | xóa tham số, lần gắn, dòng gọi, import |
| `app/src/main/.../reader/ReaderViewModel.kt` | (textfix) tham số `textFix` (mặc định null), 1 dòng gắn trong `factory`, 2 dòng trong `onCreatePublication` (`wrap` nhận `webNovelContainer` + `cleanManifest` nhận `rawForManifest`) | xóa các khối Fork hook textfix |
| `app/src/main/.../translate/WholeBookPublication.kt` | (mymoxhimt) 1 `private val scriptConversion`, 1 dòng `wrapIfTraditional` (nhận `webNovelContainer`); (textfix) 1 `private val textFix`, 1 dòng `wrap` (dùng `bookUrl` + `webNovelContainer`) + `cleanManifest` nhận `rawForManifest` | xóa các dòng Fork hook |
| `app/src/main/.../translate/SentenceTranslations.kt` | (textfix) tham số `correct` (mặc định nguyên văn), áp khi đọc ra ở `resolve` / `resolveForPage` / `acceptedFor` / `acceptedContaining` (giữ bản thô trong cả cache lẫn `accepted`) | xóa tham số + helper `applyCorrection` |
| `app/src/main/.../translate/TranslationSheet.kt` | (textfix) áp quy tắc từ toàn cục/riêng sách lên kết quả dịch đoạn được chọn khi hiển thị | xóa khối `displayedOutcome` |
| `app/src/main/.../reader/annotations/SelectionPopup.kt` | (textfix) trường `onFixText`, 1 nút cuối `ActionButtons`, 1 import icon | xóa khối Fork hook + import |
| `app/src/main/.../reader/ReaderScreen.kt` | (textfix) state `fixSelection`, lambda `correct` khi dựng `SentenceTranslations`, LaunchedEffect revision, `onFixText` trong `selectionActionsFor`, render `TextFixRuleDialog` | xóa các khối Fork hook textfix |
| `app/src/main/.../ui/navigation/Routes.kt` | (textfix) route `TextFix` (4 dòng) | xóa 4 dòng |
| `app/src/main/.../MainActivity.kt` | (textfix) `onOpenTextFix` + nhánh render route | xóa 2 khối |
| `app/src/main/.../ui/settings/SettingsScreen.kt` | (textfix) tham số `onOpenTextFix`, 1 `ConnectionRow`, 1 import icon | xóa các khối + import |
| 10 file `res/values*/strings.xml` | (textfix) chuỗi `textfix_*` | xóa các dòng `textfix_` |
| 10 file `res/values*/strings.xml` | thêm chuỗi `moxhi_*` đủ 10 ngôn ngữ (kèm dịch hoàn chỉnh ở `values-vi`) | xóa các dòng `moxhi_` |
| `app/build.gradle.kts` | (fork id) `applicationId = "com.chmouel.liseur.fork"` (giữ `namespace` gốc; bản `dev` thành `.fork.dev`) | trả `applicationId` về `"com.chmouel.liseur"` |
| `app/src/main/res/values/strings.xml` | (fork id) đổi `app_name` và `library_title` thành `My Liseur` | đổi lại `Liseur` |
| `app/src/dev/res/values/strings.xml` | (fork id) đổi `app_name` thành `My Liseur (dev)` | đổi lại `Liseur (dev)` |
| `app/src/main/res/xml/shortcuts.xml` | (fork id) đổi 3 `android:targetPackage` sang `com.chmouel.liseur.fork` | đổi lại `com.chmouel.liseur` |
| `app/src/dev/res/xml/shortcuts.xml` | (fork id) đổi 3 `android:targetPackage` sang `com.chmouel.liseur.fork.dev` | đổi lại `com.chmouel.liseur.dev` |
| `app/build.gradle.kts` | (myupdate) `FORK_BUILD` trong `defaultConfig` (bump cùng `versionCode` mỗi lần phát hành fork) | xóa dòng `buildConfigField` + comment |
| `app/build.gradle.kts` | (merge v0.39.0) khối `composeCompiler { includeSourceInformation = false; includeTraceMarkers = false }`: `ReaderScreen` vượt giới hạn 64 KB method của JVM; chỉ mất thông tin debug của Compose, không đổi hành vi | xóa khối + comment `Fork hook` |
| `app/build.gradle.kts` | (release abi) thêm `ndk { abiFilters += "arm64-v8a" }` trong `buildTypes.release` (bỏ `x86`/`x86_64`/`armeabi-v7a` của ONNX/ML Kit, giữ nguyên tên APK cho `myupdate`) | xóa khối `ndk` + comment `Fork hook` |
| `app/src/main/.../reader/ReaderScreen.kt` | (merge v0.39.0) các khối wiring được tách sang `mypretranslate/PreTranslateReaderHooks.kt` và `mymoxhimt/MoxhiReaderHooks.kt` để `ReaderScreen` nằm dưới giới hạn 64 KB | thay lời gọi bằng code cũ rồi xóa 2 file helper |
| `app/src/main/AndroidManifest.xml` | (mymoxhimt) 1 `<service>` `MoxhiDownloadService` (`foregroundServiceType="dataSync"`) để giữ lượt tải mô hình khi chuyển app; (myenmt) 1 `<service>` `EnMtDownloadService` (`foregroundServiceType="dataSync"`) | xóa khối `<service>` + comment |
| `app/src/main/AndroidManifest.xml` | (myupdate) quyền `REQUEST_INSTALL_PACKAGES` + provider FileProvider `${applicationId}.myupdate` | xóa quyền + khối provider |
| `app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt` | (myupdate) 2 import + `LaunchedEffect` gọi `onAppStart()` + `MyUpdateHost()` ngay sau `LiseurApp` | xóa 2 import + khối Fork hook |
| `app/src/main/kotlin/com/chmouel/liseur/ui/settings/SettingsScreen.kt` | (myupdate) 1 import + hàng `MyUpdateSettingsRow()` trong nhóm About (tự vẽ `RowDivider()` khi bật) | xóa import + các dòng Fork hook |
| 10 file `res/values*/strings.xml` | (myupdate) chuỗi `myupdate_*` (33 chuỗi) | xóa các dòng `myupdate_` |
| `docs/PRIVACY.md` | (myupdate) mục "App updates from GitHub (fork builds)"; (mymoxhimt) mục "On-device model downloads (fork builds)" cho `huggingface.co`; (mywebnovel) mục "Web novels (fork builds)" cho 4 domain nguồn (`www.sudugu520.com`, `www.piaotia.com`, `txt520.com`, `xszj.org` + domain dự phòng người dùng) và mục "Web novel search query translation (fork builds)" cho `translate.googleapis.com` | xóa bốn mục đó |
| `app/src/main/kotlin/.../ui/navigation/Routes.kt` | (mywebnovel) thêm `Route.WebNovel` (5 dòng) | xóa `WebNovel` khỏi `Route`, `tag`, `objectRoutes` |
| `app/src/main/kotlin/.../MainActivity.kt` | (mywebnovel) truyền `onOpenWebNovel` vào `LibraryRoute`/`SettingsScreen`, thêm nhánh `Route.WebNovel` | xóa các dòng `Fork hook` `onOpenWebNovel` và nhánh `Route.WebNovel` |
| `app/src/main/kotlin/.../ui/library/LibraryScreen.kt` | (mywebnovel) tham số `onOpenWebNovel` + 1 mục "Truyện mạng" trong menu ⋮ của thư viện khi module bật (lối vào nhanh trên TopAppBar đã bỏ, thay bằng menu) | xóa import `Public`, tham số và khối mục `Fork hook` |
| `app/src/main/kotlin/.../ui/settings/SettingsScreen.kt` | (mywebnovel) tham số `onOpenWebNovel` + 1 hàng `WebNovelSettingsRow` | xóa tham số + 2 dòng `Fork hook` |
| `app/src/main/kotlin/.../reader/ReaderViewModel.kt` | (mywebnovel) tham số `webNovel`, wrap `container` trong `onCreatePublication`, gọi `enableNetwork()` sau `open()` | xóa tham số, lần gắn trong `factory` và các khối `Fork hook` |
| `app/src/main/kotlin/.../reader/ReaderScreen.kt` | (mywebnovel/reader fix) `shouldDetachFollow` thay điều kiện rời giọng đọc khi trang dịch reflow (`translationRewrittenAt` + `seenReaderMoves`), lưu `BackgroundListening` ở `ON_PAUSE` và gọi `requestReturn()` ở `ON_START`/`ON_RESUME` qua `shouldReturnToVoiceOnWake` (kể cả khi tạm dừng/chuyển câu bằng tai nghe lúc tắt màn hình), `capturePausedPage` chờ `!returnStillWanted()` và đưa trang dịch về câu nghe cuối khi phiên đã dừng nền, `TranslatedPages.follow` truyền `onRewritten` | xóa state + `onRewritten`, khôi phục khối `if (listeningPlayingNow && (...))` cũ, bỏ `backgroundListening`/`shouldReturnToVoiceOnWake` và nhánh điều hướng trang dịch trong `capturePausedPage` |
| `app/src/main/kotlin/.../reader/TranslatedPages.kt` | (mywebnovel/reader fix) tham số `onRewritten`, gọi khi `rewritten` khác rỗng | bỏ tham số và 1 dòng gọi |
| `app/src/main/kotlin/.../reader/ReadAloudAway.kt` | (mywebnovel/reader fix) `shouldDetachFollow` + `TRANSLATION_REWRITE_SETTLE_MS` (từ merge `v0.40.0` dùng `!event.localJump`), thêm `BackgroundListening` + `shouldReturnToVoiceOnWake` | xóa các hàm, data class và hằng |
| `app/src/main/kotlin/.../data/settings/AppSettings.kt` | (fork defaults) `VolumeKeyMode.Default = OFF` và `scrollMode = true` (mặc định đọc cuộn, phím âm lượng không lật trang) | đổi lại `ON` và `false` (2 dòng) |
| `app/src/main/kotlin/.../reader/ReaderViewModel.kt` | (fork defaults) giá trị khởi tạo `scrollMode` `StateFlow` là `true` để khớp `AppSettings.scrollMode` khi mở sách | đổi lại `false` |
| `app/src/test/kotlin/.../data/settings/VolumeKeyModeTest.kt` | (fork defaults) kiểm `VolumeKeyMode.Default == OFF` và `AppSettings()` mặc định `scrollMode = true`, `volumeKeyMode = OFF` | trả lại kiểm `ON` và bỏ test `AppSettings()` |
| `app/src/test/kotlin/.../data/settings/AppSettingsRepositoryTest.kt` | (fork defaults) cập nhật test mặc định sang `VolumeKeyMode.OFF` và `scrollMode = true` | trả lại kiểm `ON` và bỏ 2 assert `scrollMode` |
| 10 file `res/values*/strings.xml` | (mywebnovel) chuỗi `webnovel_*` | xóa các dòng `webnovel_` |
| `app/src/main/AndroidManifest.xml` | (mypretranslate) khai báo `<service>` `PreTranslateService` (`foregroundServiceType="dataSync"`) | xóa khối `<service>` + comment |
| `app/src/main/kotlin/.../AppContainer.kt` | (mytextfix) dọn rule theo sách trong `BookRemoval.onBooksForgotten`; (mypretranslate) `present = mywebnovel.translationPresentUrls(context, database.bookDao())` (1 dòng, 2 chỗ) — logic giữ cache EPUB truyện web nằm ở file fork `mywebnovel/TranslationPresence.kt`; chia sẻ `sessionFallbackCaches`, và gọi `TranslationSettingsTracker.notifyCacheCleared()` trong `clearBookTranslations`; trong `onBooksForgotten` cũng xóa `sessionFallbackCaches[url]` + `PreTranslate.stopForBook(url)` | khôi phục `present` 1 dòng, `onBooksForgotten`, `clearBookTranslations` và bỏ `SessionFallbackPageTranslationCache` |
| `app/src/main/kotlin/.../translate/WholeBookPublication.kt` | (mypretranslate) overlay `WebNovelFeature.wrap` trong `onCreatePublication` | xóa field + lời gọi `wrap` |
| `app/src/main/kotlin/.../translate/TranslationSettingsScreen.kt` | (mypretranslate) chèn `PreTranslateSettingsGroup()` trước `WholeBookTranslationsGroup()` | xóa lời gọi `PreTranslateSettingsGroup()` |
| `app/src/main/kotlin/.../reader/ReaderScreen.kt` | (mypretranslate) chờ `preTranslateIdentity` sẵn sàng, theo dõi chương hiện tại & trạng thái trang bận để chạy `PreTranslateController`, `stopForBook` khi tắt/đổi công cụ, vẽ `PreTranslateReaderStrip`; truyền `backfillSkipped = true` vào `PageTranslation` | xóa khối `Fork hook` `preTranslate*` và tham số `backfillSkipped` |
| 10 file `res/values*/strings.xml` | (mypretranslate) chuỗi `pretranslate_*` | xóa các dòng `pretranslate_` |
| `app/src/foss/.../TranslateFeatureFactory.kt` & `app/src/play/.../TranslateFeatureFactory.kt` | (myqt) thêm `QtTranslationService` vào danh sách dịch; (myenmt) thêm `EnMtTranslationService` vào danh sách dịch | xóa import + dòng |
| `app/src/main/.../translate/ServiceTranslate.kt` & `TranslationSheet.kt` | (myqt/myenmt) mở rộng `bilingual` và `italicDialogue` cho `QtTranslationService` và `EnMtTranslationService` | xóa nhánh `QtTranslationService`/`EnMtTranslationService` + import |
| `fork-core/.../mymoxhimt/MoxhiTokenizer.kt`, `app/.../mymoxhimt/MoxhiOnnxTranslator.kt`, `MoxhiModelStore.kt` | (myenmt) trích interface `OnnxSeq2SeqTokenizer`, thêm `bannedIds` (chặn `<pad>`), thêm constructor dùng chung cho repo/thư mục bất kỳ | khôi phục kiểu `MoxhiTokenizer`, bỏ `bannedIds` và constructor phụ |
| `app/src/main/.../mymoxhimt/PageTranslationRefresh.kt`, `MoxhiReaderHooks.kt`, `reader/ReaderScreen.kt`, `mypretranslate/PreTranslatePlan.kt` | (myenmt) thêm `enMtDisplayRevision` & `enMtModelRevision` để dịch lại trang khi đổi tùy chọn OPUS-MT; `preTranslateIdentityKey` chỉ nhận `enMtModelRevision` | xóa 2 field + dòng truyền tương ứng |
| 10 file `res/values*/strings.xml` | (myenmt) chuỗi `myenmt_*` (3 brand `translatable="false"` + 11 chuỗi dịch) | xóa các dòng `myenmt_` |
| `app/src/main/.../mymoxhimt/PageTranslationRefresh.kt` & `reader/ReaderScreen.kt` | (myqt) thêm `qtRevision` và quan sát `QtPreferences.settingsRevision` | xóa `qtRevision` + `qtSwitches` |
| `app/src/main/.../mywebnovel/` (`WebNovelDisplayTranslator.kt`, `WebNovelQueryTranslator.kt`, `WebNovelScreen.kt`) | (myqt) ưu tiên #1 `myqt` cho Trung→Việt hiển thị, bỏ qua `concurrencyGate`, gắn `qtRevision`, loại `myqt` khỏi dịch từ khóa | gỡ `QtTranslationService.ID` & `qtRevision` |
| 10 file `res/values*/strings.xml` | (myqt) thêm chuỗi `myqt_*` + cập nhật `webnovel_display_zh_provider_auto` | xóa các dòng `myqt_` |
| `.gitignore` | (myqt) bỏ qua 3 thư mục dữ liệu `.txt` nguồn nặng trong `QT Translator/` (`QT Translator/QT Translator_*/`); (chung) bỏ qua `.qoder/` (trạng thái cục bộ Qoder) | xóa các dòng ignore + comment đó |
| `app/src/main/kotlin/.../ui/navigation/Routes.kt` | (myimport) thêm `Route.MyImport` (3 dòng) | xóa `MyImport` khỏi `Route`, `tag`, `objectRoutes` |
| `app/src/main/kotlin/.../MainActivity.kt` | (myimport) `onOpenImport` vào `LibraryRoute`/`SettingsScreen`, nhánh `Route.MyImport` | xóa các dòng `Fork hook` `onOpenImport` và nhánh `Route.MyImport` |
| `app/src/main/kotlin/.../ui/library/LibraryScreen.kt` | (myimport) tham số `onOpenImport` + 1 mục trong menu "+" | xóa tham số + khối `Fork hook` |
| `app/src/main/kotlin/.../ui/settings/SettingsScreen.kt` | (myimport) tham số `onOpenImport` + 1 hàng `ImportSettingsRow` | xóa tham số + 2 dòng `Fork hook` |
| 10 file `res/values*/strings.xml` | (myimport) chuỗi `myimport_*`; (textfix) 12 chuỗi mới `textfix_regex*`/`textfix_preview*`/`textfix_import*`/`textfix_export*`/`textfix_transfer*` | xóa các dòng tương ứng |
| 10 file `res/values*/strings.xml` (gồm `values-vi`) | (help) 5 chuỗi giải thích `textfix_regex_help`, `textfix_translation_help`, `myqt_mode_help`, `myqt_style_help`, `myimport_clean_help`; sửa `values-vi` `settings_info_about_section` thành "Giải thích: %1$s" | xóa 5 dòng chuỗi đó, trả chuỗi `settings_info_about_section` về "Khoảng %1$s" |
| `app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json` | (textfix) schema DB v2 (cột `is_regex`) | xóa file, trả DB về version 1 |
| `app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json` | (mywebnovel) schema DB v3 (cột `favorite` cho tab Đã lưu) | xóa file, trả DB về version 2 |
| `app/src/main/.../reader/focus/FocusReadingController.kt` | (focus-translation) field `cursor` đổi sang `FocusSentenceSource` (file fork), thêm tham số `translator: FocusSentenceTranslator? = null` cho `start`, bọc `PlainFocusSource` ở `startWithCursor` | khôi phục kiểu `FocusReadingCursor`, bỏ tham số translator |
| `app/src/main/.../reader/ReaderScreen.kt` | (focus-translation) bỏ `!pageTranslated` ở `focusReadingFromHere`, gọi `startFromPlace` + `FocusReadAloudFollowEffect` (helper ở `reader/focus/FocusReadAloud.kt`), thêm field `startTranslated`/`startFollowing`/`updateFollowing` vào `ReaderFocusReadingActions`, `LaunchedEffect` gọi `setForkPaused`, thêm `!focusReadingActive` vào điều kiện vẽ `TranslatedPageMark`/`PageCredit`; tách khối overlay/HUD sang file fork `FocusReadingHost.kt` | xóa các khối Fork hook, khôi phục điều kiện `!pageTranslated` |
| `app/src/main/.../reader/ReaderActivity.kt` | (focus-translation) truyền `startTranslated` vào `ReaderFocusReadingActions` | xóa khối + import `FocusSentenceTranslator` |
| `app/src/main/.../reader/ReaderViewModel.kt` | (focus-translation) overload `startFocusReading(selection, translator)` | xóa overload + import |
| `app/src/main/.../translate/PageTranslation.kt` | (focus-translation) `forkPaused` + `setForkPaused` (pause hạ `Translating` → `Ahead`) và nhánh chờ trong `walk` | xóa field, method và nhánh Fork hook |
| `app/src/main/.../reader/focus/FocusReadingHud.kt` | (focus-translation) đầu `FocusBottomPill`: `if (state.followingReadAloud) { FocusReadAloudPill(...); return }` (thân UI gốc bên dưới giữ nguyên từng byte); đổi 2 hàm `FocusPlayPauseButton`/`FocusControlButton` từ `private` sang `internal`. Pill mới `FocusReadAloudPill` nằm ở file fork `reader/focus/FocusReadAloudHud.kt` | xóa nhánh `if (state.followingReadAloud)`, xóa `FocusReadAloudHud.kt`, trả 2 hàm về `private` |
| `app/src/main/.../reader/focus/FocusReadingController.kt` | (focus-translation) field `followReadAloud`, `followingReadAloud` ở state, `startFollowingReadAloud`/`updateFollowingReadAloud`, chặn `play/pause/step/setAutoAdvance` khi follow | xóa field/method và các cờ `followingReadAloud` |
| `app/src/main/.../reader/chrome/FocusReadingOverlay.kt` | (focus-translation, 6 khối `// Fork hook` theo vùng) đo chữ bằng `TextMeasurer` + `fitFocusFontSizeSp` để tự thu cỡ chữ vừa màn hình (`MIN_FIT_SP`, chỉ thu chứ không phóng — chạy cho **mọi** trang, kể cả trang không dịch), padding dọc 40/96dp theo HUD và ngang 24dp (gốc 28/96dp); (bilingual-colors) đọc `BilingualColorPreferences`, tham số `originalLength`, `focusDisplayText` tô màu 2 dòng | khôi phục padding 28/96dp, bỏ `fitFocusFontSizeSp`, trả `fontSizeSp = focusSentenceFontSizeSp(...)`; trả `text = text` màu `theme.foreground` |
| `app/src/main/.../mymoxhimt/MoxhiSettingsRows.kt` & `myqt/QtSettingsRows.kt` | (bilingual-colors) import + `if (bilingual) BilingualColorRows()` sau hàng Song ngữ | xóa import + 2 dòng `if (bilingual)` |
| `app/src/main/.../reader/PageSwaps.kt` | (bilingual-colors) `setColors(url, ...)`/`colorLiteral`, `textColors`, JS `unwrapStyled`/`styleSwaps` thay `unwrapDialogue`/`italiciseDialogue`, API `setColors` (kiểm tra `here(url)` như các lệnh khác) | xóa các khối Fork hook, khôi phục `unwrapDialogue`/`italiciseDialogue` |
| `app/src/main/.../reader/TranslatedPages.kt` | (bilingual-colors) tham số `colors`, `sentColors` khóa theo `(href, màu)` + gửi lại màu khi trang tải lại, merge `colors.map {}`, gọi `PageSwaps.setColors(url, ...)` | xóa tham số/khối Fork hook |
| `app/src/main/.../reader/ReaderScreen.kt` | (bilingual-colors) `bilingualColorFlow` truyền vào `TranslatedPages.follow`; truyền `originalLength` qua `focusReadAloudText`/action/overlay | xóa import, `bilingualColorFlow` và tham số `originalLength` |
| `app/src/main/.../reader/ReaderScreen.kt` | (moxhimt/mypretranslate/focus) `changeTranslation` bọc `try/finally` + `explicitPageChanges++/--` + `CoroutineStart.UNDISPATCHED` + fallback `settleLayout()`/`capture(...)` khi lấy chỗ; `stopTranslatingBook` thêm `appliedTranslationSettings = null` + `PreTranslate.stopForBook(...)`; effect đồng bộ trang Focus bỏ qua khi `followingReadAloud == true` | xóa các khối `Fork hook` tương ứng, trả `changeTranslation` về thân gốc, bỏ 3 dòng thêm |
| `app/src/main/.../reader/ReaderViewModel.kt` & `ReaderActivity.kt` | (bilingual-colors) thêm tham số `originalLength` cho follow action | bỏ tham số `originalLength` |
| `app/src/main/.../reader/focus/FocusTranslatedReading.kt`, `FocusReadAloud.kt`, `FocusReadingCursor.kt`, `FocusReadingController.kt` | (bilingual-colors) `FocusDisplayText`, `originalLength` trong `FocusSentence`/state, truyền qua `display`/`focusReadAloudText`/start-update follow | xóa `FocusDisplayText`/`originalLength` và trả kiểu String như cũ |
| 10 file `res/values*/strings.xml` | (bilingual-colors) 6 chuỗi `bilingual_color_*` | xóa các dòng `bilingual_color_` |
| `app/src/test/.../companion/ChapterMapTest.kt` | (lỗi gốc) 1 test mới `a serial-sized book maps without walking the order per entry` (12 001 chương) khóa bản sửa ANR `ChapterMap.of()` | xóa test đó |
| `app/src/main/.../reader/chrome/GoToSheet.kt` | (mychaptertitles) `rememberChapterTitleTranslation()`, chip bật/tắt, `ChapterRow(title, originalTitle)`, dịch lười + dịch nền có debounce khi tìm kiếm, lọc cả tên gốc lẫn bản dịch cache | xóa các khối `Fork hook`, trả `ChapterRow` về 1 dòng tiêu đề |
| `app/src/main/.../reader/chrome/ContentsScreen.kt` | (mychaptertitles) nút icon dịch ở TopAppBar tab Mục lục, truyền `ChapterTitleTranslation` xuống `ContentsList`/`ContentsRow`, hiện bản dịch + tên gốc | xóa các khối `Fork hook` và tham số `chapterTitles` |
| `app/src/main/.../reader/progress/GoToPage.kt` & `reader/ReaderViewModel.kt` | (mychaptertitles) thêm `GoToQuestions.bookLanguage` (mặc định null) và truyền `publication?.metadata?.language?.code` trong `goToQuestions()` | xóa field + tham số truyền |
| `app/src/main/.../mywebnovel/WebNovelDisplayTranslator.kt` | (mychaptertitles, file fork) tách `selectedService(...)` + thêm `effectiveService(context, sourceLang)` để biết engine hiệu lực | gộp lại như cũ, bỏ `effectiveService` |
| 10 file `res/values*/strings.xml` | (mychaptertitles) chuỗi `mychaptertitles_toggle` | xóa các dòng `mychaptertitles_` |
| `app/src/test/.../reader/FocusReadingUiTest.kt` | (bilingual-colors) 1 test mới `focusDisplayText colors the original and translation lines separately` | xóa test đó |
| `app/src/test/.../translate/SentenceTranslationsTest.kt` | (textfix) 1 test mới `dynamic word rules re-apply over shared accepted translations without re-asking translator` | xóa test đó |

Test riêng của fork nằm ở file thêm mới `app/src/test/.../reader/PageSwapsForkTest.kt`
(7 test Rhino cho phần span màu/nghiêng của `PageSwaps`: tách màu 2 dòng song ngữ,
nghiêng chỉ phần lời thoại, đọc lại câu sau khi bọc span, gỡ màu trả lại text node,
và 3 test phông nghiêng: Literata/Atkinson dùng alias của chính font, font khác giữ nguyên)
— xóa file là gỡ, không đụng `PageSwapsTest.kt` gốc.
Bổ sung 20/12/2026: `WebNovelModelsTest.kt` (5 test URL/host/slug — sau chuyển sang
`fork-core/src/test/...`), `mywebnovel/WebNovelPairStateTest.kt` (5 test
`resolvePairState` với fake `TranslationService`) và thêm 3 test vào
`bilingualcolors/BilingualColorsTest.kt`.

Ngoài ra: toàn bộ code tính năng nằm trong các file/danh mục riêng thêm mới —
xem mục "file mới hoàn toàn" trong từng file chi tiết (xóa danh mục là gỡ hết).

## Phát hành fork

Nhật ký từng bản phát hành và quy tắc chung (chữ ký, SHA-256, tăng
`versionCode`/`FORK_BUILD`) nằm ở
[`docs/fork/releases.md`](docs/fork/releases.md).

## Rà soát và sửa lỗi các module fork (18/12/2026)

Chi tiết từng tính năng vẫn nằm ở `docs/fork/<tên>.md` (đã bổ sung mục
"Sửa lỗi rà soát 18/12/2026" trong từng file). Bảng dưới đây ghi nguyên nhân
kỹ thuật và chỗ sửa để tra khi merge repo gốc:

| Module | Lỗi / nguyên nhân kỹ thuật | Cách sửa & file |
|---|---|---|
| `mywebnovel` | `withTimeout` ném `TimeoutCancellationException` (là `CancellationException`) bị catch `CancellationException` rethrow: Google Dịch quá 8s bỏ luôn fallback; một nguồn quá 15s làm `awaitAll()` hủy cả lượt tìm gộp; dịch tiêu đề/mô tả quá 12s hủy coroutine hiển thị | Bắt riêng `TimeoutCancellationException` trước `CancellationException`: coi là lỗi của provider, thử service kế tiếp / báo lỗi riêng nguồn / trả `null`. `WebNovelQueryTranslator.kt`, `WebNovelScreen.kt`, `WebNovelDisplayTranslator.kt` |
| `mywebnovel` | Xóa ô tìm kiếm ở màn Nguồn chỉ set `searchMode = false`; `loadBrowse` thấy `loadedSectionIndex == idx`, `items` còn kết quả tìm kiếm nên return, không tải lại danh sách nguồn | Trong `runSearch` đặt `loadedSectionIndex = -1`, `items = emptyList()` trước khi chạy; `loadBrowse` tải lại đúng section. `WebNovelScreen.kt` |
| `mywebnovel` | `WebNovelHomeState`, `BrowseSourceState`, `cachedSummary` và job tìm/duyệt nằm trong `remember` + `rememberCoroutineScope` của màn hình: xoay máy mất input/kết quả/tab/nguồn đang duyệt và hủy job | Thêm `WebNovelUiViewModel` (activity-scoped, `ViewModelProvider.Factory` tường minh) giữ state + `CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`, job tìm/duyệt dùng `CoroutineStart.LAZY` trên scope này; các cờ hộp thoại chuyển `rememberSaveable`. `WebNovelScreen.kt`, `WebNovelDetailScreen.kt`, `WebNovelSettingsSheet.kt` |
| `mywebnovel` | `inferQuerySourceTag` kiểm tra chữ Hán trước Kana nên tiếng Nhật có Kanji + Kana bị nhận nhầm `zh-Hans` | Ưu tiên kiểm tra Kana (`containsJapaneseCharacters`) trước chữ Hán. `WebNovelQueryTranslator.kt` |
| `mywebnovel` | Bộ lọc chương theo tên đã dịch chỉ đọc `sessionCache` dạng `ConcurrentHashMap` thường + `remember` không có key đổi khi bản dịch về, nên chương vừa dịch không vào kết quả lọc | Thêm `translationRevision: StateFlow<Int>` tăng mỗi lần ghi `sessionCache`/`resolvedCache`; `WebNovelDetailScreen` collect và đưa vào key `remember`. `WebNovelDisplayTranslator.kt`, `WebNovelDetailScreen.kt` |
| `mywebnovel` | `WebNovelHttp` gọi `OkHttpClient.newCall(...).execute()` trong `withContext(IO)` nhưng không hủy `Call` khi coroutine bị cancel: rời màn hình vẫn giữ socket tới hết timeout | Thêm `executeWithCancel` gắn `Job.invokeOnCompletion { call.cancel() }`, dùng cho `getHtml`, `postForm`, `getBytes`, `getText`, `ping`; `ensureActive()` trước khi bọc `IOException` để giữ đúng ngữ nghĩa hủy. `WebNovelHttp.kt` |
| `mywebnovel` | Xóa toàn bộ cache chạy trong `rememberCoroutineScope` của hộp thoại, đóng hộp thoại là hủy giữa chừng | Chạy `clearAllCaches()` trên `webNovel.scope`, gọi callback UI trên `Dispatchers.Main`. `WebNovelSettingsSheet.kt` |
| `mymoxhimt` | `cancelDownload(clearStaging=true)` phóng `serviceScope.launch { clearStaging() }` không chờ job cũ; tải lại ngay có thể bị lệnh dọn cũ xóa file mới; `deleteModel` xóa thư mục khi job tải chưa dừng hẳn | Thêm `cleanupJob`: dọn `staging` sau `active?.join()`; job tải mới `cleanupJob?.join()` trước khi ghi; `deleteModel` chờ `cleanupJob?.join()` trước `deleteAll`. `MoxhiTranslationService.kt` |
| `mymoxhimt` | `MoxhiSimplifiedContainer` ép `decodeToString()` UTF-8 rồi encode UTF-8, không dò charset khai báo trong XHTML: sách UTF-16/GBK bị thay `�`, độ dài trang đổi làm lệch vị trí/bookmark | Thêm `decodeHtmlBytes` dò BOM/`<?xml encoding>`/`<meta charset>`; decode theo charset gốc và encode lại đúng charset đó sau khi chuyển phồn→giản; áp dụng cả khi lấy mẫu nhận diện. `MoxhiSimplifiedContainer.kt` |
| `mymoxhimt` | `repoDrift` không hủy `Call` khi coroutine cancel; gán `updateState` Compose từ `Dispatchers.IO` | Gắn `invokeOnCompletion` hủy call + `ensureActive()`; lấy kết quả bằng `withContext(Dispatchers.IO)` rồi gán state trên main. `MoxhiModelStore.kt`, `MoxhiSettingsRows.kt` |
| `mymoxhimt` | Swap file mô hình bỏ qua lỗi `renameTo` khi tạo `.bak`, có thể ghi đè mất bản cũ trước khi rollback | Ném `IOException` nếu không tạo được backup để kích hoạt rollback. `MoxhiModelStore.kt` |
| `mymoxhimt` | `MoxhiRetranslatePageEffect` thiếu key `restoringPageTranslation` | Thêm vào danh sách key `LaunchedEffect`. `MoxhiReaderHooks.kt` |
| `mytextfix` | `TextFixTransfer.merge` thêm cùng khóa mới 2 lần trong một file JSON: `writes` có 2 entity `id=0`, `upsertAll` chèn 2 dòng | Dùng `LinkedHashMap` theo khóa cho `writes` (và `byKey`), lần trùng cập nhật bản ghi đang chờ thay vì thêm mới. `TextFixTransfer.kt` |
| `mytextfix` | `update/delete/setEnabled/restore/deleteBook` không khóa chung với `add/importRules` | Bọc toàn bộ trong `writeMutex.withLock`. `TextFixStore.kt` |
| `mytextfix` | Xem trước chạy async trong `LaunchedEffect` nhưng chưa reset `preview`, hiện kết quả cũ trong lúc xử lý | Lưu `Pair(previewKey, PreviewResult)` và chỉ hiển thị khi khớp key hiện tại. `TextFixRuleDialog.kt` |
| `mytextfix` | `repairParagraphs` chỉ lặp 8 lần (`MAX_REPAIR_PASSES`) nên `<p>` lồng sâu hơn vẫn lỗi | Lặp `while (true)` tới khi không còn thay đổi (mỗi lần replace ngắn hơn nên chắc chắn dừng). `JunkDetect.kt` |
| `myimport` | `utf16WithoutBom` chỉ nhìn tỉ lệ byte NUL ≥25%; UTF-16 không BOM toàn chữ Hán có rất ít NUL nên rơi sang GB/Big5 và ra chữ rác | Giữ heuristic NUL trước strict UTF-8; sau khi strict UTF-8 thất bại chấm điểm cặp code unit UTF-16LE/BE theo miền CJK/Kana/punct/ASCII, chọn khi ≥0.92 và hơn chiều kia >0.05. `ImportTextDecoder.kt` |
| `myimport` | `PreviewMetadata` khóa `rememberSaveable` chỉ theo `preview.uri`, đổi charset xong tiêu đề/tác giả/ngôn ngữ phát hiện cũ vẫn còn | Khóa thêm `preview.charset`. `ImportScreen.kt` |
| `myimport` | `cancel()` lúc đang `Importing(SHELVING)` hủy coroutine khiến UI báo hủy nhưng `importExternalBook` vẫn thêm sách | Bỏ qua cancel khi step đang `SHELVING` để chờ bước ngắn hoàn tất. `ImportController.kt` |
| `myqt` | `openOrRepairQtdb` chỉ tự xóa/giải nén lại với 4 loại ngoại lệ; cache `.bin` hỏng kiểu khác làm dịch lỗi mãi | `catch (Exception)` + `catch (OutOfMemoryError)` rồi xóa và giải nén lại một lần (`repairAndParse`). `QtBinaryDict.kt` |
| `myqt` | Menu chọn file nhập từ điển `pendingKind` dùng `remember` thường, xoay màn hình mất lựa chọn | Lưu tên enum bằng `rememberSaveable`, tra lại khi picker trả về. `QtSettingsRows.kt` |
| `myupdate` | `onAppStart` băm SHA-256 APK chờ cài trong coroutine nhưng chỉ nhận nếu state còn `Idle`; `ON_RESUME` kiểm tra mạng chen ngang đổi state làm mất `ReadyToInstall`; `pendingSha256 == null` được coi là hợp lệ | Đặt state `Checking` trước khi băm để chặn kiểm tra chen ngang; chỉ chấp nhận khi có `pendingSha256` khớp hash; lỗi thì reset `Idle` rồi auto-check. `MyUpdateController.kt` |
| `myupdate` | `FileProvider.getUriForFile` nằm ngoài `runCatching` | Bọc cả việc dựng URI/intent trong `runCatching`, lỗi thành `Failed(INSTALL)`. `MyUpdateController.kt` |
| `mypretranslate` | Nút Stop trong Cài đặt truyền `suppressCurrentBook = false` nên lật chương là effect chạy lại job | Stop Running/Paused dùng `controller.stop()` mặc định (suppress); nút Close ở Completed giữ `stop(suppressCurrentBook = false)`. `PreTranslateUi.kt` |
| `mypretranslate` | `DisposableEffect(bookUrl)` dừng job ahead khi Activity xoay màn hình | Kiểm tra `Activity.isChangingConfigurations` qua ContextWrapper; chỉ dừng khi thật sự rời màn hình. `PreTranslateReaderHooks.kt` |

Kiểm tra sau khi sửa cho vòng này:
- `testPlayDebugUnitTest` cho toàn bộ module fork + `PageTranslationTest`, `SentenceTranslationsTest`, `PageSwapsTest`: **BUILD SUCCESSFUL**.
- `lintPlayDebug`: **BUILD SUCCESSFUL** (chỉ còn cảnh báo deprecation `ListItem` sẵn có).
- `assemblePlayDev`: **BUILD SUCCESSFUL**.
- `testFossDebugUnitTest` cho toàn bộ module fork: **BUILD SUCCESSFUL**.
- Test mới thêm: UTF-16LE/BE không BOM (`ImportTextParserTest`), giữ charset khi chuyển HTML (`MoxhiTextConverterTest`), gộp luật trùng (`TextFixTransferTest`), lồng 20 lớp `<p>` (`JunkDetectTest`), nhận diện tiếng Nhật (`WebNovelLogicTest`).
- Chưa kiểm tra trên emulator/máy thật.

## Dọn gọn chỗ nối sang code gốc (19/12/2026)

Không thêm tính năng, chỉ làm phần nối vào code gốc dễ merge hơn khi kéo
bản gốc mới (không sửa hành vi; `FocusReadingOverlay` ghi rõ 2 chỗ cố ý đổi
mặc định cho **mọi** trang: tự thu cỡ chữ chỉ thu không phóng, padding 24dp/40dp):

| Việc | Kết quả |
|---|---|
| Tách pill Focus-đi-theo-Đọc-to | `FocusReadingHud.kt` từ +77/−49 còn +19/−2 (thân UI gốc giống từng byte); pill mới ở file fork `reader/focus/FocusReadAloudHud.kt`; 2 hàm dùng chung đổi `private`→`internal` |
| Gộp `present` trong `AppContainer.kt` | 2 khối 19 dòng còn 2 dòng gọi file fork `mywebnovel/TranslationPresence.kt` (+4/−38) |
| Gắn `// Fork hook` từng khối | `FocusReadingOverlay.kt` 6 khối, `ChapterMap.kt` 1 khối `Fork fix` — dò bằng grep là thấy hết |
| Test Rhino cho JS của fork | file mới `PageSwapsForkTest.kt` (5 test); không sửa `PageSwapsTest.kt` gốc |
| Ghi bảng | thêm 3 file test gốc đã sửa; quy tắc 11 thêm giới hạn `ReaderScreen.kt` 1 lời gọi/tính năng (trần 64 KB method) |

Kiểm tra: `testPlayDebugUnitTest` cho `PageSwapsForkTest`, `PageSwapsTest`,
`FocusReadingUiTest`, `ChapterMapTest`, `SentenceTranslationsTest`: 69 test pass;
`testFossDebugUnitTest` lọc module fork + 5 lớp trên: 326 test pass;
`lintPlayDebug`: **BUILD SUCCESSFUL**; `assemblePlayRelease` + `assembleFossRelease`:
**BUILD SUCCESSFUL**. Test toàn bộ suite trên Windows có lỗi sẵn từ trước, không liên
quan đợt này (`MigrationTest` lệch đường dẫn vì `applicationId` có `.fork`; DataStore
không rename được file `.tmp` trên Windows).

## Gộp upstream 20/12/2026 (39 commit, tới `26394c1b`)

Upstream hợp nhất đọc to với audiobook vào một trình phát mới (`ListeningPlayer`,
`AudiobookSpeedSheet`, `ReadAloudSpeed` 0,75×–3× bước 0,05), gom các effect
dịch/đọc to trong `ReaderScreen` vào lambda `listeningAndTranslationEffects`,
và đổi tham số `resumeListeningRequested` thành `listening: ListeningRequest?`.

6 file conflict:
- `ReaderScreen.kt`, `ReaderViewModel.kt`: giữ hook fork theo tên mới của upstream;
  `colors = bilingualColorFlow` đặt lại vào `TranslatedPages.follow` trong lambda.
- 4 file `tts/` (SpeechReadAloud, ReadAloudPlayer, ReadAloudService, PcmOutput):
  chỉ có hook mytts → lấy nguyên bản upstream, **gỡ `mytts`** (xem dòng mytts ở
  bảng trên và `docs/fork/mytts.md`; **đã khôi phục cùng ngày** — xem đoạn cuối mục này).
20 file trùng còn lại (kể cả 10 `strings.xml`) tự merge sạch; chuỗi
`read_aloud_speed_button` của mytts đã xóa ở 10 `strings.xml`.

Kiểm tra (20/12/2026): `testPlayDebugUnitTest` bộ lọc hook + `tts`/`readaloud`/
`audiobook`: **BUILD SUCCESSFUL**; hook pre-push (`test`, `lintPlayDebug`,
`assembleFossRelease` + `assemblePlayRelease`): **Passed** cả 3. Chưa kiểm tra
trên máy thật.

Rà #5 cùng ngày: tách tiếp logic Focus khỏi `ReaderScreen` sang file fork
`reader/focus/FocusReadAloud.kt` (`FocusReadAloudFollowEffect` +
`ReaderFocusReadingActions.startFromPlace`), `ReaderScreen` chỉ còn lời gọi.

Tách module cùng ngày (#4): slice 1 — engine thuần `myqt` + `myimport`; slice 2 —
engine thuần `mywebnovel` (Models/Http/3 nguồn/Throttle/SourceRegistry); slice 3 —
`mytextfix` (TextFixEngine/JunkDetect/TextFixHtml/TextFixTransfer + entity
`TextFixRule` tách khỏi `TextFixData.kt`), `myupdate` (`MyForkVersion.kt`),
`mymoxhimt` (BeamSearch/Context/Config/Polish/TextConverter/Glossary/ModelFiles/
Tokenizer) — tất cả sang Android library `:fork-core` (186 test trong module; test
dính class app-only giữ/tách về `:app`), xem
[`docs/fork/fork-core.md`](docs/fork/fork-core.md).

Khôi phục mytts (20/12/2026 tối): sau khi dùng thử thanh trượt 0,75×–3× bước 0,05 của
upstream ở `v0.39.0-fork.17`, khôi phục module `mytts` (0,5×–3× bước 0,1) và gắn lại hook
lên trình nghe hợp nhất: `ReadAloudPlayer.SpeedButton` gọi `MySpeedButton(feature)`,
`SpeechReadAloud` dùng `MyReadAloudSpeed.of`, `ReadAloudService` dùng
`MyReadAloudSpeed.next`/`commandLabel`, `PcmOutput` dùng `minimum()`; chuỗi
`read_aloud_speed_button` thêm lại 10 locale; `AudiobookSpeedSheet` của upstream không còn
đường nào mở tới.

Sửa hiển thị tiếng Việt cùng ngày (sau `v0.39.0-fork.17`): `codex_title` → "Đồng hành",
33 nhãn viết hoa chữ đầu, sửa dịch sai (Màu nhấn (hex), Căn đều, Truyện miền Tây, Thao tác
kệ, Ấn hiệu…), `home_browse_all` → "Xem tất cả các sách", `home_recently_added` → "Mới lên
kệ"; xếp dọc lại khối ghi chú + nút cài đặt TTS ở `DeviceSpeechService.kt` cho tiếng Việt
+ font lớn (xem `docs/fork/vietnamese.md`).

## Sửa UX các module fork (21/12/2026)

Phản hồi từ máy thật (ảnh hộp thoại Sửa từ):
- `mytextfix`: ô "Thay bằng" điền sẵn chữ bôi đen trở lại (bản 18/12 để trống
  làm mất thói quen cũ; nút × xóa nhanh vẫn còn, Lưu vẫn khóa kèm gợi ý khi
  trùng chữ cần tìm). Hàng phạm vi "Mọi sách | Sách này" giãn hết chiều ngang
  và chia đều 2 nút — trước đây `SingleChoiceSegmentedButtonRow` (Material3
  1.5.0) ép `width(IntrinsicSize.Min)` nên hàng co lại, chữ tiếng Việt font lớn
  bị xuống dòng và cắt dòng 2.
- Nút thông tin (`InfoButton`/`InfoDialog` có sẵn của app, không sửa code gốc)
  thêm cho các tùy chọn fork thiếu mô tả: "Biểu thức chính quy" và "Sửa từ trong
  bản dịch" (`mytextfix`), "Chế độ dịch" + "Văn phong" (`myqt`), "Tự dọn rác khi
  nhập" (`myimport`). 5 chuỗi giải thích mới `*_help` ở đủ 10 file strings; sửa
  tiếng Việt `settings_info_about_section` thành "Giải thích: %1$s".
- `mytextfix` (21/12/2026): đổi nhãn `textfix_remove_it` thành "Xóa chữ khớp" ở
  10 ngôn ngữ (cập nhật `textfix_same_find_replace`), thêm Toast `textfix_rule_saved`
  sau khi lưu ("Đã lưu quy tắc. Bản dịch đổi ngay; chữ trong sách gốc đổi từ lần
  mở sách kế tiếp.") để người dùng mới biết quy tắc đã lưu và khi nào thấy kết quả.
- Tiếng Việt (21/12/2026): rà lại 857 nhãn ngắn, sửa 100+ chuỗi dịch sai nghĩa
  kiểu `save`="Cứu" → "Lưu", `remove`="Di dời" → "Xóa", `back`="Mặt sau" →
  "Quay lại", `dismiss`="Miễn nhiệm" → "Đóng", `advanced`="Trình độ cao" →
  "Nâng cao", "Tình báo" → "AI", "Quả cam" → "Màu cam", "Chức vụ" → "Vị trí",
  "Phong tục" → "Tùy chỉnh", "Người mẫu" → "Mô hình", "Mặt sau", "chìa khóa" →
  "khóa"…; chi tiết trong `docs/fork/vietnamese.md`.
- In nghiêng lời thoại (21/12/2026): bỏ việc đổi sang `Inter-Italic`. Trên trang
  dịch, Literata/Atkinson dùng alias chỉ có face thường
  (`LiseurLiterataSlant`/`LiseurAtkinsonSlant`) để WebView tự tổng hợp nghiêng
  từ chính font đó; font khác giữ `font-style: italic`. Trong khung dịch,
  `moxhiDialogueItalicFamily()` trả face thường của Literata để Compose tự
  nghiêng; `MoxhiCompare` dùng phông hiện tại và không còn in nghiêng khi tắt
  công tắc. Kiểm tra: `PageSwapsForkTest` (7 test), `MoxhiDialogueTextTest` (6),
  `PageSwapsTest` (9) pass; `assemblePlayDev` thành công; cài `play/dev` lên
  máy thật, mở sách Trung có bản dịch QT (công tắc "In nghiêng lời thoại" bật):
  thoại `"La Campanella"` nghiêng cùng phông Literata (serif), không đổi sang Inter.
- Sửa build: `fork-core/build.gradle.kts` thiếu buildType `dev`/`devOptimized`
  (tách module 20/12) nên `assemblePlayDev`/`make dev-install` gãy variant.
- Kiểm tra: `testPlayDebugUnitTest --tests com.chmouel.liseur.mytextfix.*` pass;
  `assemblePlayDev` thành công; cài đè `com.chmouel.liseur.fork.dev` lên máy thật
  (Galaxy S21) và xem tận màn hình: nút thông tin mở hộp thoại giải thích, hàng
  phạm vi hiện đủ 2 nhãn không cắt, ô Thay bằng có sẵn chữ đã chọn.

## Sửa lỗi rà soát Gemini (21/12/2026)

Rà soát 11 tính năng fork bằng nhiều luồng song song; 11 lỗi nghiêm trọng
đã kiểm chứng trong code và vá:

| Module | Lỗi / nguyên nhân kỹ thuật | Cách sửa & file |
|---|---|---|
| `mypretranslate` | Khóa màn hình lúc trang đang `Translating`: `collectAsStateWithLifecycle` ngừng thu ở `ON_STOP` nên `visiblePageBusy` kẹt `true`, FGS dịch cả sách chờ mãi + giữ WakeLock tới 6h | Thêm `LifecycleEventObserver`: `ON_STOP` → `setVisiblePageBusy(false)`, `ON_START` → đọc thẳng `pageTranslation.state.value` | `PreTranslateReaderHooks.kt` |
| `mypretranslate` | `runWithPublication` gặp `OnDeviceOnly` gán `Paused` rồi return; caller ghi đè ngay thành `Completed` mất nút Tiếp tục/thông báo | `runWithPublication` trả `Boolean` "chạy hết"; chỉ gọi `toCompleted` khi `true` (nhánh `OnDeviceOnly` trả `false`) | `PreTranslateController.kt` |
| `mypretranslate` | Xóa sách không dọn `sessionFallbackCaches` (BookCache giữ `epoch` cũ → `sweep()` tăng epoch → `put()` bị bỏ âm thầm nếu nhập lại cùng URL) và không dừng FGS | Trong `onBooksForgotten` (committed): `sessionFallbackCaches.remove(url)` + `PreTranslate.stopForBook(url)` | `AppContainer.kt` |
| `bilingual-colors` | `sentColors` chỉ khóa theo `WebView`, không theo `href` và không xóa khi trang tải lại; Readium dùng lại WebView → document mới `textColors = null` nhưng app tưởng đã gửi màu. `setColors` không kiểm tra `here(url)` | `sentColors` khóa `(href, màu)`, xóa khi `held < from` rồi gửi lại màu sau sync; `setColors(url, ...)` kiểm tra `here(url)` | `TranslatedPages.kt`, `PageSwaps.kt`, `PageSwapsForkTest.kt` |
| `focus-translation` | Mở Focus khi đang nghe Audiobook hoặc TTS đang `preparing`: `voice` khác null nhưng chữ rỗng → `startFromPlace` vào follow với câu `""` → overlay bị ẩn theo `sentence.isNotBlank()`, không còn vùng chạm mở HUD, cử chỉ trang bị khóa | `startFromPlace` chỉ follow khi `focusReadAloudText` có chữ; rỗng thì rơi xuống trang dịch/chữ gốc như bình thường | `FocusReadAloud.kt`, `FocusReadAloudTest.kt` (mới) |
| `focus-translation` | `TranslatedPageMark` + `PageCredit` vẽ đè lên thanh trên của Focus (nút đóng × góc trái); bấm nhầm vào mark bật `chromeVisible` → strip/PageBar đè Focus | Thêm `&& !focusReadingActive` vào điều kiện vẽ | `ReaderScreen.kt` |
| `mymoxhimt`, `mytextfix` | Encode lại XHTML theo charset gốc: sách Big5 sau giản thể hóa, hoặc rule thay chữ Việt vào trang GBK/ISO-8859-1, thành `?` | `encodeHtmlBytes`: nếu `charset.newEncoder().canEncode(html)` thì giữ charset gốc, không thì ghi UTF-8 và đổi khai báo `encoding`/`charset` ở đầu file | `MoxhiSimplifiedContainer.kt`, `TextFixContainer.kt`, `MoxhiHtmlConversionTest.kt`, `TextFixCharsetTest.kt` (mới) |
| `mymoxhimt` | `SOURCE = "zh-Hans"` nên từ chối sách khai `zh-Hant`/`zh-TW`/`zh-HK` dù nội dung đã được giản thể hóa khi đọc (`same()` phân biệt script) | Đổi `SOURCE = "zh"` như `myqt` | `MoxhiTranslationService.kt` |
| `mymoxhimt`, `mypretranslate` | `switchModel`/`deleteModel` nhả khóa `inference` trước khi xóa file / đổi model; FGS `promote()` không bọc lỗi; `onTimeout` gọi `stopSelfResult(startId)` (Android 15+ crash nếu chưa dừng); observer cũ có thể `stopForeground` nhầm start mới | Bao `closeHeld` + clear cache + `setModelChoice` / `deleteAll` trong `inference.withLock`; `promote` trả `Boolean` + try/catch; `onTimeout` dừng hẳn bằng `stopSelf()`; chặn observer cũ bằng `latestStartId` | `MoxhiTranslationService.kt`, `MoxhiDownloadService.kt`, `PreTranslateService.kt` |
| `myimport` | Regex tùy chỉnh `(a+)+$` quay lui vô hạn trên thread IO; vòng lặp nặng không kiểm tra hủy; mọi lệnh mới `cancelAndJoin()` → treo chết. File lớn bị copy nhiều bản; singleton giữ `rawPreview` sau khi rời màn hình | Regex chạy qua `DeadlineCharSequence` (ngân sách 100ms/dòng → `BAD_PATTERN`); `cancelled` kiểm tra trong `splitLines`/`splitLong`/`paragraphsOf`/`ImportCleaner.clean`; `stripMetadataLines` + `splitLines` bỏ 2 bản sao toàn văn, mẫu ngôn ngữ chỉ ghép 200k ký tự; `releasePreview()` khi rời màn hình (trừ xoay) | `ImportChapterSplitter.kt`, `ImportCleaner.kt`, `ImportController.kt`, `ImportScreen.kt`, test mới |
| CI | `.github/workflows/build.yml` `paths-filter` thiếu `fork-core/**`: commit chỉ sửa `:fork-core` bỏ qua CI, báo xanh giả | Thêm `fork-core/**` vào cả `code` và `android` | `.github/workflows/build.yml` |

Kiểm tra sau khi sửa:
- `:fork-core:testDebugUnitTest`: **BUILD SUCCESSFUL** (190 test / 19 suite, gồm test mới cho ngân sách regex, pattern bình thường, hủy giữa split/clean).
- `testPlayDebugUnitTest` lọc `mypretranslate.*`, `myimport.*`, `mymoxhimt.*`, `mytextfix.*`, `reader.PageSwaps*`, `reader.focus.*`: **BUILD SUCCESSFUL** (97 test / 18 suite, gồm `PageSwapsForkTest` 8 test, `MoxhiHtmlConversionTest` 3 test, `TextFixCharsetTest` 2 test, `FocusReadAloudTest` 2 test).
- `ReaderScreen(...)` sau sửa: 62.227/65.535 byte bytecode (95%) — vẫn sát trần 64 KB.
- Chưa chạy `lintPlayDebug`/`assemble`/máy thật ở vòng này.

## Sửa lỗi rà soát Gemini — nhóm trung bình (21/12/2026)

| Module | Lỗi / nguyên nhân kỹ thuật | Cách sửa & file |
|---|---|---|
| `mytextfix` | "Xóa chữ khớp" chỉ xét `find.isNotBlank()` (lưu được regex lỗi / báo "Đã lưu" cho chuỗi toàn ký tự ẩn); xem trước không debounce và chạy `findMatches` + `apply` hai lượt; `cachedEngines.clear()` trước `mutableRules.value` ghim engine cũ; `update`/`restore` không chống trùng khóa; `optString` biến JSON `null` thành `"null"`; container bỏ sót `.xml`; `chapterDigest` chỉ đọc 8 KB đầu | `canRemove` cho nút xóa + `save`; `delay(200ms)` và `TextFixEngine.applyPreview` một lượt (`TextFixPreview`); đặt `mutableRules.value` rồi mới `clear()`; `sameKey` + xóa bản trùng khi `update`/`restore`; `optText` kiểm `isNull`; thêm `.xml`; `DIGEST_BYTES = 1 MiB` (`TextFixRuleDialog.kt`, `TextFixStore.kt`, `TextFixEngine.kt`, `TextFixTransfer.kt`, `TextFixContainer.kt`, `TextFixFeature.kt`) |
| `myupdate` | `refreshCanInstall()` xóa cờ `awaitingInstallPermission` khi `onAppStart` còn băm APK → quay lại sau khi cấp quyền không mở lại hộp thoại; `runCheck` tin file trên đĩa theo tên + `pendingSha256 == null`/`asset.sha256 == null` được qua, không băm lại; tải bỏ qua xác minh khi API không trả digest; khôi phục từ đĩa xong `latestRelease == null` nên "Mở trên GitHub" không chạy | Cờ chỉ được tiêu khi `ReadyToInstall`; `runCheck` băm lại file, digest lệch/thiếu → xóa pending + `Available`; thiếu digest khi tải → `VerifyMismatch`; nhớ `pendingPageUrl` cho nút mở GitHub (`MyUpdateController.kt`, `MyUpdatePreferences.kt`) |
| `mywebnovel` | Cuộn nhanh sinh hàng trăm `async` không bị hủy trên `webNovel.scope` (chiếm `Semaphore(2)`, đốt quota); `isChapterCached` `SELECT *` cả `content_text` cho từng chương; Jsoup parse chạy trên Main (3 nguồn gọi từ `rememberCoroutineScope`); `WebNovelHttp` trả `gb2312`/`GBK` thô từ header; `runCatching` nuốt `CancellationException`; "Thêm vào kệ" lúc chưa có mục lục ghi bản nháp vào thư viện; xóa cache/lưu kệ chạy trên `rememberCoroutineScope` chết khi xoay | `Flight` đếm waiter: waiter cuối hủy → `deferred.cancel()`; DAO `hasChapterContent` (`content_text IS NOT NULL`); `withContext(Dispatchers.IO)` trong `browse/search/detail/chapterContent` của 3 nguồn; `promoteGb` (GBK/GB2312 → GB18030); try/catch giữ `CancellationException`; menu "Thêm vào kệ" yêu cầu `totalCount > 0` + `shelveBook` từ chối khi chưa có chương; `webNovel.scope` + `launchPersistent` cho thao tác sống qua xoay (`WebNovelDisplayTranslator.kt`, `WebNovelData.kt`, `WebNovelContainer.kt`, `Sudugu520Source.kt`, `PiaotiaSource.kt`, `Txt520Source.kt`, `WebNovelHttp.kt`, `WebNovel.kt`, `WebNovelDetailScreen.kt`, `WebNovelQueryTranslator.kt`) |
| `mypretranslate` | `preTranslateIdentityKey` thiếu `qtRevision`; chương bị ngắt giữa chừng khi đổi model vẫn cộng `completedChapters`; `onTimeout()` gắn nhầm `UserPaused` | Thêm `qtRevision`; `ChapterTranslateStats.aborted` + controller không đếm chương dở, giữ `resumePosition`; `pause(reason = ...)` và timeout dùng `Error(Other)` (`PreTranslatePlan.kt`, `PreTranslateEngine.kt`, `PreTranslateController.kt`, `PreTranslateService.kt`) |
| `mymoxhimt`, `myqt` | Compare/Speed test mở phiên ONNX thứ 2 khi phiên đang chọn vẫn mở (~600–800 MB native); hộp thoại tải có 2 nút "Hủy tải"; `LocalContext.current.resources.assets` (Compose lint); Qt trả `""` cho đoạn chỉ có `的/了/着` khi lược trợ từ | `closeHeld()` trước khi mở bộ khác; bỏ `dismissButton` trùng trong `MoxhiDownloadDialog`; `LocalContext.current.assets`; rỗng → `TranslationError.Empty()` (`MoxhiTranslationService.kt`, `MoxhiSettingsRows.kt`, `MoxhiDialogueText.kt`, `QtTranslationService.kt`) |
| `focus-translation`, `bilingual-colors`, `ReaderScreen` | Crossfade dùng `originalLength` mới cho câu đang mờ dần (nháy màu); `fitFocusFontSizeSp` đo tuyến tính tới 49 lần/frame; `setForkPaused(true)` để kẹt `Translating` chặn flush e-ink; Focus dùng chung `SentenceTranslations` không `acquire()`/`release()`; phím cứng/âm lượng không chuyển câu khi Focus đi theo Đọc to; `ReaderScreen` 62.227/65.535 byte (95%) | `Crossfade(sentence to originalLength)` + hoist `rememberTextMeasurer`; tìm nhị phân; hạ `Translating` → `Ahead` khi pause; `FocusSentenceTranslator.acquire/release` + controller giữ/nhả hold; `stepFocusOrVoice` gọi `readAloudFeature.skip*`; tách khối overlay/HUD sang file fork `FocusReadingHost.kt` (`FocusReadingOverlay.kt`, `PageTranslation.kt`, `FocusTranslatedReading.kt`, `FocusReadingController.kt`, `ReaderActivity.kt`, `ReaderScreen.kt`, `FocusReadingHost.kt`) |
| `mytts` | `SpeedButton` bỏ tham số `audio` (nhãn Audiobook thành "Tốc độ đọc"); `-`/`+` không có `contentDescription`; 4 nút preset dễ tràn ở cỡ chữ lớn; `onDismissRequest` `scope.launch` không cần thiết | `MySpeedButton(feature, audiobook)` chọn `audiobook_speed`/`read_aloud_speed`; dùng chuỗi `focus_reading_slower/faster`; `FlowRow` cho preset; gọi thẳng `feature.setSpeed` (`MyReadAloudSpeed.kt`, `ReadAloudPlayer.kt`) |
| `myimport` | `importNow` chụp preview cũ nếu `reclean` vừa chạy; hủy lúc `BUILDING` bỏ lại `.epub` mồ côi; catch sau hủy ghi đè `Failed`; regex tùy chỉnh không ghi đè heading Markdown; `picker.launch` không bọc `ActivityNotFoundException` | Đọc lại preview mới nhất sau `cancelAndJoin`, xóa `.epub` mới tạo nếu hủy/lỗi trước `SHELVING`, `ensureActive()` trong catch; `custom` đứng trước `MD_HEADING`; `runCatching` quanh `picker.launch` (`ImportController.kt`, `ImportChapterSplitter.kt`, `ImportScreen.kt`) |
| Lặt vặt | 2 chuỗi Việt còn "người mẫu" (`companion_hint_refused`, `companion_hint_limit`); `.pre-commit-config.yaml` build 2 bản release không `--max-workers=1`; 2 dòng MY_CHANGES cũ (`TranslationSheet`, `LibraryScreen`) | Sửa bản dịch tiếng Việt; thêm `--max-workers=1`; cập nhật mô tả đúng hiện trạng (`values-vi/strings.xml`, `.pre-commit-config.yaml`, `MY_CHANGES.md`). `home_browse_all` bỏ `%d` là **cố ý** từ feca37c9 (đổi nhãn "Xem tất cả sách"), không sửa. |

Kiểm tra sau khi sửa:
- `:fork-core:testDebugUnitTest`: **BUILD SUCCESSFUL** — 193 test / 19 suite (thêm test `applyPreview` đếm khớp, JSON `null` giữ null, regex tùy chỉnh đè heading Markdown).
- `testPlayDebugUnitTest` lọc 14 nhóm package của các module fork + `PageTranslation*`/`SentenceTranslations*`/`bilingualcolors`/`FocusReadingUiTest`: **BUILD SUCCESSFUL** — 197 test / 30 suite (`FocusTranslatedReadingTest` thêm test Focus giữ `translations` tới khi phiên kết thúc).
- `lintPlayDebug`: **BUILD SUCCESSFUL** (12m; 0 lỗi, cảnh báo đều có sẵn từ trước; cảnh báo `LocalContextResourcesRead` ở `MoxhiDialogueText` đã hết).
- `ReaderScreen(...)` sau khi tách `FocusReadingHost.kt`: 59.317/65.535 byte bytecode (90,5%, trước là 62.227).
- Chưa chạy `assemble`/foss flavor/máy thật ở vòng này.

## Vá 9 điểm Gemini kiểm tra lại 2 commit (21/12/2026)

| Module | Lỗi / nguyên nhân kỹ thuật | Cách sửa & file |
|---|---|---|
| `mypretranslate` | `stats.aborted` trả `false` mà không đổi state: WHOLE_BOOK không có reader sync thì kẹt `Running` mãi → FGS + WakeLock 6h | Trong `startJobLocked` lặp lại `runWithPublication` sau abort (mở translator mới theo cấu hình hiện tại, chạy tiếp từ `resumePosition`); quá 3 lần thì `Paused(Error(Other))` (`PreTranslateController.kt`) |
| `mywebnovel` | Flight tạo `waiters = 0` rồi `putIfAbsent` trước khi creator giữ chỗ → caller khác hủy xen giữa làm creator nhận `CancellationException`; hủy LAZY flight không chạy `finally` → sót entry `inFlight` | `Flight(deferred, waiters = 1)` trước `putIfAbsent`; `leaveFlight(cacheKey, flight)` gỡ `inFlight` khi hủy (`WebNovelDisplayTranslator.kt`) |
| `focus-translation` | Hủy coroutine đúng lúc `TranslatedFocusSource.open` dịch câu đầu → `translator.release()` không được gọi (rò holders, không đóng được translator) | try/catch quanh `open`: nhả hold đã acquire rồi ném lại (`FocusReadingController.kt`) |
| `bilingual-colors` | `evaluateJavascript` đổi JS `null` thành chuỗi `"null"` nên `!= null` luôn đúng, guard `here(url)` của `setColors` vô hiệu; trang reload lúc `from == 0 && held == 0` không gửi lại màu | Chỉ nhận `== "true"`; xóa `sentColors[web]` khi `held < from` hoặc `from == 0 && held == 0` (`TranslatedPages.kt`) |
| `myimport` | Android ICU regex chuyển input thành `String` một lần nên deadline không cắt được backtracking; `find` quét tới 120 vị trí/dòng; ngân sách tính riêng từng dòng; còn nút "Chọn tệp khác" gọi `picker.launch` trực tiếp | Chuyển pattern chương sang RE2J (tuyến tính, không quay lui): `chapterPatternError`/`compileChapterPattern`, `lookingAt()`; lookaround/backref bị từ chối `BAD_PATTERN`; `launchPicker` dùng chung cho cả 2 nút (`ImportChapterSplitter.kt`, `ImportController.kt`, `ImportScreen.kt`) |
| `focus-translation` | `PreTranslateReaderStrip` + `PageBar` đáy vẫn vẽ đè Focus (PageBar hiện khi Halted/resumed cue); giọng chưa có chữ rơi về Focus thường nhưng không tắt Đọc to (âm thanh phát nền) | Bọc cả cụm trong `if (!focusReadingActive)`; tính `voiceHasText` trước, không có thì `readAloudFeature.stop()` + `voice = null` (`ReaderScreen.kt`) |
| `mymoxhimt`, `mytextfix` | `encodeHtmlBytes` chưa kiểm `charset.canEncode()`, regex đổi khai báo quét cả thân bài; MoxhiMT nhận thẳng chữ phồn thể (web novel/Compare/tắt giản thể hóa) | `charset.canEncode() && newEncoder().canEncode(html)`; chỉ sửa khai báo trong 2048 ký tự đầu; `MoxhiTranslationService.simplifiedInput` chuyển phồn→giản passage + context ở cả `translate` và `withModelSession` (`MoxhiSimplifiedContainer.kt`, `TextFixContainer.kt`, `MoxhiTranslationService.kt`) |
| `myupdate` | `runCheck` còn `expected == null ||` cho `ReadyToInstall` khi release thiếu digest; `install()` sót xóa `pendingPageUrl` | Bắt buộc `expected != null`; xóa `pendingPageUrl` cùng tag/sha (`MyUpdateController.kt`) |
| FGS | Observer không tự dừng sau `stop*Foreground` (state kịp `Running` thì bắn lại notification) | Ném `CancellationException` sau khi dừng để observer one-shot (`PreTranslateService.kt`, `MoxhiDownloadService.kt`) |

Kiểm tra sau khi sửa:
- `:fork-core:testDebugUnitTest`: **BUILD SUCCESSFUL** — 194 test / 19 suite (thêm test `looksCatastrophic` cho các dạng ReDoS và pattern hợp lệ).
- `testPlayDebugUnitTest` lọc 14 nhóm package của các module fork + `PageTranslation*`/`SentenceTranslations*`/`bilingualcolors`/`FocusReadingUiTest`: **BUILD SUCCESSFUL** — 198 test / 30 suite (thêm test nhả `translator` hold khi hủy câu đầu trong `FocusTranslatedReadingTest`).
- `ReaderScreen(...)`: 59.367/65.535 byte (90,6%). Chưa chạy lại `lintPlayDebug`/`assemble`/máy thật ở vòng này.

**Còn lại (ReDoS trên Android)**: đã xử lý dứt điểm bằng RE2J — xem mục dưới.

## Thêm RE2J cho biểu mẫu chia chương (21/12/2026)

- Quyết định: thêm `com.google.re2j:re2j:1.8` (BSD-3, Maven Central, thuần Java) — engine tuyến tính, không bao giờ quay lui nên `(a+)+$` không thể treo ICU/Android; đổi lại không hỗ trợ lookaround/backreference (báo `BAD_PATTERN` kèm lỗi của RE2).
- `gradle/libs.versions.toml` + `fork-core/build.gradle.kts`: khai báo `re2j` (comment fork-only).
- `ImportChapterSplitter`: `custom` đổi từ `Regex?` sang `String?`; bỏ heuristic `looksCatastrophic`/`DeadlineCharSequence`/ngân sách thời gian; thêm `chapterPatternError(pattern)` để controller báo lỗi ngay trước khi đọc file; `splitLines` dùng `Pattern.compile(pattern).matcher(trimmed).lookingAt()` (khớp đầu dòng, không quét).
- `ImportController`: bỏ `Regex(it)`/`PatternSyntaxException`, dùng `chapterPatternError`.
- Kiểm tra sau khi sửa: `:fork-core:testDebugUnitTest` **BUILD SUCCESSFUL** (194 test / 19 suite, gồm test RE2: từ chối lookaround/backreference, `(a+)+$`/`(a|aa)+$` xong ngay, pattern chỉ khớp đầu dòng); `testPlayDebugUnitTest` lọc 14 nhóm **BUILD SUCCESSFUL** (198 test / 30 suite). Chưa chạy `lintPlayDebug`/`assemble`/máy thật sau khi thêm RE2J.

## Rà soát lại toàn bộ fork (24/12/2026)

Rà 2 trục (chuẩn repo + spec `MY_CHANGES.md`/`docs/fork/`) trên toàn bộ diff
fork so với upstream `26394c1b`:

- `mytextfix`: hai nút Nhập/Xuất bọc `runCatching` quanh `launcher.launch(...)`
  + `Log.w`; khối đọc/ghi file không còn `runCatching` nuốt
  `CancellationException`; `adding`/`editingId` dùng `rememberSaveable`; bỏ
  `flattenLinks`/`dropLinks` chết (`TextFixManagerScreen.kt`, `TextFixFeature.kt`).
- `bilingual-colors`: slider R/G/B có `contentDescription`/`stateDescription`
  (`BilingualColorSettings.kt`).
- `focus-translation`: `startFromPlace` bỏ nhánh fallback chết (`!= null` trên
  hàm trả `Unit`), gọi `startTranslated` khi có trang dịch + action, còn lại
  `start`; test mới ở `FocusReadAloudTest.kt`.
- `PageTranslation` song ngữ: lượt dịch bắt đầu giữa đoạn không thụt `　　` nữa
  (`paragraphStart` dùng `sentence.before` khi chưa có `predecessor`); test
  trong `PageTranslationTest.kt`.
- `myimport`: hoist 6 `Regex` của `stripInlineMarkdown` ra hằng
  (`ImportDocumentParser.kt`).
- `mywebnovel`/`mypretranslate`/`focus-translation`: thêm `Log.w` cho nhánh bắt
  lỗi im lặng (`WebNovelDetailScreen.kt` `launchPersistent`/`ensureBookSaved`,
  `WebNovel.kt` nhập kệ, `WebNovelDisplayTranslator.kt` flight dịch,
  `PreTranslateController.kt` tải chương web, `FocusTranslatedReading.kt`);
  yêu thích ở danh sách chạy trên `webNovel.scope`; hộp thoại `rememberSaveable`
  (`QtSettingsRows.kt`, `MoxhiSettingsRows.kt`, `WebNovelDialogs.kt`).
- Comment `Fork hook` còn thiếu (`ReaderScreen.kt` `changeTranslation`/
  `stopTranslatingBook`/effect Focus, `ReaderViewModel.kt` `scriptConversion`);
  sửa docs lệch code (`moxhimt.md` §6 + thêm "Cách gỡ bỏ", `myqt.md` `model()`,
  `focus-translation.md`, `mywebnovel.md`, `mytts.md`, `textfix.md` bất biến
  `revision`, wiki `fork-core.md`/`fork-features.md`) và KDoc lệch
  (`MyForkVersion.kt`, `MoxhiTranslationService.kt`, `MoxhiPreferences.kt`).
- `docs/PRIVACY.md`: thêm mục "On-device model downloads (fork builds)"
  (`huggingface.co`) và "Web novels (fork builds)" (3 domain nguồn + domain dự phòng).
- Ngoại lệ có chủ đích ghi vào docs: `mytts`/`focus-translation` không có công
  tắc riêng; đổi mô hình khi chưa tải bộ nào không hỏi xác nhận;
  `setFixTranslation` tăng `revision`; quy tắc 11 `ReaderScreen` là ngưỡng
  bytecode chứ không cứng 1 lời gọi.
- Kiểm tra (24/12/2026): `:fork-core:testDebugUnitTest` **BUILD SUCCESSFUL**;
  `testPlayDebugUnitTest` lọc 9 nhóm module fork (`mytextfix`, `myimport`,
  `bilingualcolors`, `mywebnovel`, `mymoxhimt`, `myqt`, `mypretranslate`,
  `reader.focus`, `translate.PageTranslationTest`) **BUILD SUCCESSFUL**
  (`FocusReadAloudTest` 4 test, `PageTranslationTest` 34 test, 0 lỗi);
  `lintPlayDebug` **BUILD SUCCESSFUL** (11m; 0 lỗi). Chưa chạy `foss`,
  `assemble` và máy thật ở vòng này.

## Thêm nguồn truyện mạng xszj.org (24/12/2026)

- Adapter mới `fork-core/.../mywebnovel/XszjSource.kt` (id `xszj`, UTF-8, truyện chữ Trung, tag `RAW`), đăng ký trong `WebNovelSourceRegistry`; duyệt **Mới** từ `#sec-update` trang chủ và **Xếp hạng** từ `/t/week`.
- Chi tiết: header `/b/{id}` (tác giả, bìa `meta[property=og:image]` — CDN `cdn.tongjiba.top`, bỏ ảnh mặc định `/static/default/`, trạng thái `span.badge`, mô tả `section[aria-labelledby=sec-intro]`); mục lục lặp `/b/{id}/cs/1…N` (`nav[aria-label="目录分页"] a[rel=next]`, khử trùng theo `chapterPath`) — đã kiểm tra trực tiếp sách dài `/b/347269` (12 trang × 200 chương).
- Chương: `#booktxt` xoá `script/style/canvas/ins/iframe/noscript/.sec-last`; nối trang con `?page=2…` khi `a[rel=next]` vẫn cùng path `/b/{id}/c/{id}` (đã kiểm tra chương 3 trang `/b/347269/c/4000024`).
- Tìm kiếm `/s?keyword=`: gọi tự động bị chặn bằng **captcha ảnh** ("搜索验证", `POST /code`) → adapter trả danh sách rỗng; parser kết quả bám khuôn card của site (chưa xác minh trang kết quả thật vì captcha).
- `matchBookPath`: `/b/{id}`, `/b/{id}/c/{cid}`, `/b/{id}/cs/{n}` (khớp cả domain mặc định lẫn domain người dùng sửa) → `/b/{id}`.
- Cập nhật `docs/PRIVACY.md` (thêm `xszj.org`), `docs/fork/mywebnovel.md` (bảng file + bẫy kỹ thuật) và test `fork-core/.../WebNovelSourcesTest.kt`.
- Kiểm tra (24/12/2026): `:fork-core:testDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` **BUILD SUCCESSFUL** (`WebNovelSourcesTest` 7 test); `testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` **BUILD SUCCESSFUL**; `:fork-core:lintDebug` **BUILD SUCCESSFUL**. Probe trực tiếp site thật (tạm, đã xoá): trang chủ ra 20 sách "最近更新"; `/t/week` 102 sách; `/b/510576` 63 chương; `/b/347269` 2.360 chương qua 12 trang mục lục. Chưa chạy lại `lintPlayDebug`/`assemble`/máy thật cho nguồn mới.

## Phân trang, dạng lưới, tải TXT truyện mạng & lỗi màn hình tắt (24/12/2026)

- Đổi `WebNovelSource.browse` trả `WebNovelBrowsePage(items, nextPagePath)` (tham số `pagePath`); `sudugu520` đọc `.page a` "下一页" (trang `2.html`…), `piaotia` đọc `#pagelink a.next` (`/booktop…/0/N.html`, hoàn thành `?fullflag=1&page=N`), `txt520` đọc `.page a` "下一页" và tab Mới chuyển sang `/latest/`; `xszj` không phân trang. `WebNovelScreen` thêm `nextPagePath/loadingMore/loadMoreError/loadMoreJob`, tự gọi `loadMore()` khi cuộn gần cuối (còn 4 mục), footer báo lỗi + Thử lại, khử trùng `bookPath`.
- Dạng xem lưới: preference `WebNovelPreferences.gridView` (`grid_view`, mặc định danh sách), nút đổi dạng ở TopAppBar màn chính & màn duyệt nguồn; `LazyVerticalGrid` + `NovelSummaryCard`/`SavedBookCard` áp cho kết quả tìm kiếm gộp, duyệt nguồn, tab Nhật ký và Đã lưu.
- Tải TXT: `WebNovelSource.txtDownload` (mặc định `null`) + `WebNovelTxtPart`/`WebNovelTxtDownload`; `sudugu520` lấy các phần từ `/txt.html` (`/txt/?id=…&p=…`, thêm tag `TXT_DOWNLOAD`), `txt520` lấy link `DownSys` từ trang chi tiết rồi `a#downurl` ở trang tải (gửi đúng Referer). `WebNovelHttp.getFileBytes` tải file lớn (tối đa 64 MB, có Referer, ném lỗi HTTP). `WebNovelTxtExporter` (file mới) giải mã bằng `ImportTextDecoder`, bỏ header lặp của từng phần sudugu, lưu `.txt` UTF-8 vào thư mục Tải về (`MediaStore.Downloads` API 29+, `getExternalFilesDir` cũ hơn), rồi chia chương (`ImportChapterSplitter`, pattern `N.Tên` cho sudugu), dọn bằng `ImportCleaner` theo tùy chọn `myimport`, dựng EPUB `files/myimport/<sha256>.epub` và `importExternalBook` lên kệ. `WebNovel` giữ `txtExports`/`startTxtExport`/`cancelTxtExport`/`clearTxtExport`; chi tiết truyện có nút **Tải file TXT** khi nguồn có tag `TXT_DOWNLOAD`, thẻ tiến độ/hủy, lỗi + thử lại và hộp thoại **Mở trong trình đọc**.
- Lỗi bật lại màn hình đứng ở chỗ cũ khi đọc trực tuyến + dịch trang + nghe bản dịch: trên trang dịch, `TranslatedPages.follow` áp swap làm trang reflow và Readium phát vị trí mới bị xem là người đọc rời giọng đọc (`followDetached = true`), follow bị chặn. Thêm `shouldDetachFollow` (bỏ qua emission `READER_MOVEMENT/LOCAL_JUMP` ngay sau `onRewritten` nếu số lượt người đọc không tăng kể từ emission trước) và `ON_START` gọi `requestReturn()` khi giọng đang phát để trang luôn quay về câu hiện tại.
- Test mới: `WebNovelSourcesTest` (phân trang 3 nguồn, parse link TXT, `getFileBytes` Referer/lỗi HTTP), `WebNovelTxtExportTest` (bỏ header, chia chương sudugu, tên file an toàn), `ReadAloudAwayTest` (`shouldDetachFollow`). Chạy `:fork-core:testDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*"` và `testPlayDebugUnitTest --tests "com.chmouel.liseur.mywebnovel.*" --tests "com.chmouel.liseur.reader.ReadAloudAwayTest"` — BUILD SUCCESSFUL.
- Vá rà soát 24/12/2026: kiểm `isTxtPayload` chặn HTML/XML/archive + `getFileBytes` từ chối `Content-Type` HTML/XML/archive; khóa job `startTxtExport` theo identity + `txtExportLock`/`ensureActive()`; `visitedPagePaths` chống lặp trang + bỏ `javascript:`/`#`; lọc `/txt/?id=<bookId>` ở `sudugu520`; `TxtExportState` tách `bookUrl`/`bookId` (dùng `openableUri()`), nút TXT khóa khi chưa có `savedBook`; nhận `TXT下載`; ẩn nút Lưới ở tab Nguồn; parse HTML 1 lần.

## Gộp upstream v0.40.0 (`c9e0f091`, 26/12/2026)

- Gộp 66 commit từ `26394c1b` tới `c9e0f091` (`v0.40.0` + `fix: clear abandoned book upload copies`): giọng đọc nhúng trong EPUB 3 (Media Overlays) qua Media3 có cache, menu nhấn giữ mini player, nút **Nghe** trên thẻ Home, nhớ kích thước trình phát (mặc định thu gọn), chọn độ dài tóm tắt chương ngắn/vừa/dài, sách mẫu đa ngôn ngữ trong menu `+`, đồng bộ audiobook với vị trí đọc đã sync, sửa quét thư mục đọc cột theo tên và sửa dọn lịch sử nghe khi xóa sách.
- Xử lý 5 file xung đột + 2 file nối:
  - `app/build.gradle.kts`: nâng `versionName = "0.40.0"`, giữ nguyên `applicationId = "com.chmouel.liseur.fork"`, `versionCode = 144`, `FORK_BUILD = 21`, `composeCompiler`, `:fork-core`, `onnxruntime`. (Khi phát hành fork tiếp theo cần nâng `versionCode` vượt `144` vì upstream `v0.40.0` cũng dùng `144`.)
  - `AppContainer.kt`: giữ luồng `onBooksForgotten` mới của upstream (`NonCancellable`, dừng phiên nghe trên Main, `readingPositions.inOrder`) và bọc cleanup của fork (`TextFix.deleteBook`, `sessionFallbackCaches.remove`, `PreTranslate.stopForBook`) bằng `runCatching` riêng trên `Dispatchers.IO`.
  - `ReadAloudPlayer.kt` & `SpeechReadAloud.kt`: giữ hook `mytts` (`MySpeedButton`, `MyReadAloudSpeed.of`) thay cho `ReadAloudSpeedSheet` mới của upstream; lấy đủ `onOpenBookInfo`, `PlayCircle`, `ChapterPicker`, `SleepTimerMenu`, `playerSize`, `stopWithoutSavingIfReading`.
  - `ReaderViewModel.kt` & `ReaderScreen.kt`: lấy đủ `PositionMove`, `syncedOpening`, `openingAudioPull`, `ListeningAfterOpening`, giữ đủ các hook fork (`scriptConversion`, `textFix`, `webNovel`, `shouldDetachFollow`).
  - `ReadAloudAway.kt`: đổi `event != NavigatorPositionEvent.LOCAL_JUMP` sang `!event.localJump` để khớp thêm `AUDIO_BOOKMARK` của upstream.
  - `docs/PRIVACY.md`: giữ cả mục `Sample books` của upstream lẫn 4 mục fork.
  - `app/src/main/res/values-vi/strings.xml`: xoá 3 chuỗi mẫu cũ, sửa 2 chuỗi (`reader_sync_book_in_step`, `mobile_download_explanation`), thêm 24 chuỗi mới (`v0.40.0`).
- Kiểm tra (26/12/2026): `:fork-core:testDebugUnitTest` **BUILD SUCCESSFUL** (`UP-TO-DATE`); `testPlayDebugUnitTest` 7.118 test (6.883 pass; 235 fail đều là lỗi có sẵn trên Windows: `FileMoves.android.kt`/DataStore, dấu `\` trong `SegmentedChoiceRowTest`/`HeadingTableOfContentsOpeningTest`, và migration SQLite — toàn bộ test fork, `ReadAloudAwayTest`, `ReaderReadAloudTest`, `Sample*`, `ListeningPresentationTest`, `PausedListeningTest`, `MyReadAloudSpeedTest` đều pass); `lintPlayDebug` **0 errors, 920 warnings, 5 hints**; `assemblePlayDev` **BUILD SUCCESSFUL** (`ReaderScreen` dưới trần 64 KB); `assembleFossDebug` + `testFossDebugUnitTest` (lọc `my*`, `ReadAloudAwayTest`, `ReaderReadAloudTest`, `readaloud.*`, `Sample*`) **BUILD SUCCESSFUL**. Đã cập nhật tăng dần 7 module trong `docs/wiki/` (`validate_wiki.py`: 0 lỗi, 0 cảnh báo; giữ nguyên `baseline_commit` tới sau khi commit). Chưa chạy toàn bộ suite `testFossDebugUnitTest` (bỏ qua các test lỗi sẵn trên Windows để tiết kiệm ~13 phút), chưa chạy bản release và chưa thử trên máy thật.

## Vá 10 lỗi rà soát toàn app (29/12/2026)

- `mypretranslate`: chốt `chapterIdentity` trong `PreTranslateEngine.preTranslateChapter`; khi `answering()` đổi hoặc `translate()` trả `null` sau rebound, trả `aborted = true` ngay thay vì âm thầm chạy sang dịch vụ mới; kiểm tra lại `prefs.onDeviceOnly` ở đầu mỗi chương trong `PreTranslateController.runWithPublication`.
- `PageTranslation`: thay `checkNotNull(failureScope)` bằng `failureScope ?: return` ở đầu `translateSkipped()` và kiểm tra `if (stopped) return` sau `behind(candidate.sentence)` để tránh crash `IllegalStateException` khi dừng dịch lúc đang kiểm tra câu nhảy cóc.
- `myimport`: giữ tham chiếu `job` trong `cancel()` để lượt sau luôn `cancelAndJoin()`; `importNow()` chờ `recleanJob` đang chạy xong; `ImportEpubBuilder.build` nhận cờ `cancelled` để thoát sạch trong vòng ghi chương và trước `replaceAtomically`.
- `mymoxhimt` & `myenmt`: chuẩn hóa `word` khi `learnTerm` và chuẩn hóa `source` của thuật ngữ đã lưu khi dịch (`ZH_EN`/MoxhiMT) để term Phồn thể khớp đoạn Giản thể; cache SHA encoder + đưa `targets()` sang `Dispatchers.IO` trong `MoxhiTranslationService` (đồng bộ với `EnMtTranslationService`).
- `PageSwaps`: trong `bilingualLayout`, edit song ngữ rỗng (`e.bilingual && e.text.length === 0`) trả `eOrig = ""` thay vì chép lại `base.slice(...)` để không lặp đuôi câu vắt qua thẻ inline (`<em>`/`<span>`/`<a>`).
- `myimport` & `mychaptertitles`: tách `hasVietnameseSpecificChars` khỏi nguyên âm Latin-1 dùng chung và thêm nhận diện Cyrillic trong `ImportDocumentParser.detectLanguage`; truyền `sourceTagOverride` qua `WebNovelDisplayTranslator` + `GoToSheet` để sách ngoài `{zh, ja, en, vi}` (như `fr`, `ru`) giữ đúng mã ngôn ngữ và không báo cần dịch với `"und"`.
- `PageTranslationStartSheet`: hủy `stageJob` đầu `LaunchedEffect(reseed)` và tách `reseedTargetAction` để cập nhật lại ngôn ngữ đích khi người dùng chỉ đổi đích trong Cài đặt.
- `myupdate`: không chặn `maybeAutoCheck`/`checkNow` khi `ReadyToInstall` chưa đối chiếu GitHub trong phiên hiện tại (tách `resolvePendingCheckAction`, giữ `ReadyToInstall` khi offline); gắn `invokeOnCompletion { call.cancel() }` trong `downloadTo()`; báo `Failed(INSTALL)` và bỏ `awaitingInstallPermission` khi không mở được màn cấp quyền cài đặt.
- `mywebnovel`: thêm `pauseAndWait`/`pauseAllAndWait`/`clearStatusAndWait` trong `WebNovelDownloader` và gọi trong `WebNovel.clearBookCache`/`clearAllCaches`/`deleteSavedBook`; bổ sung `enMtModelRevision`, `mlKitModelRevision`, `appModelFingerprint` và `sourceTagOverride` vào `displaySessionKey`/`DisplayTranslateSnapshot`.

## Cách cập nhật từ repo gốc sau này

1. Merge code gốc như bình thường; dò lại từng dòng trong bảng chỗ nối ở trên.
2. Mở file chi tiết của tính năng liên quan (cột "Chi tiết") và làm theo mục
   "kiểm tra sau khi kéo code gốc" của nó.
