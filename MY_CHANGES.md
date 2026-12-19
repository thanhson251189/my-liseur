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
    - `ReaderScreen.kt` **chỉ được nhận thêm 1 lời gọi hàm cho mỗi tính năng**
      (logic và `remember`/state gom vào file hook riêng như
      `mypretranslate/PreTranslateReaderHooks.kt`, `mymoxhimt/MoxhiReaderHooks.kt`):
      file này đã sát giới hạn 64 KB method của JVM, thêm vài dòng inline là
      build gãy (`MethodTooLargeException`).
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
| Sửa từ & Dọn rác (`mytextfix`) | Đã nối, đã xác nhận trên máy thật | Bôi đen từ/câu (trong sách hoặc bản dịch) → "Sửa từ" (mặc định phạm vi *"Sách này"* khi đang đọc, tách nút xóa sạch/hủy, nút xóa nhanh ô thay) → quy tắc toàn cục hoặc riêng sách, tách chuẩn hóa tìm/thay có ánh xạ khoảng trắng/ký tự ẩn & HTML entity. Quản lý quy tắc bằng `LazyColumn` có ô tìm kiếm, Snackbar hoàn tác khi xóa và tự dọn rule khi xóa sách. Dọn rác: bỏ dòng tiêu đề chương lặp trong trang, sửa tag `<p/>`/`<p>` hỏng, xóa đoạn quảng cáo lặp, ẩn chương trùng tên cùng cấp TOC khỏi mục lục và bỏ qua khi lật trang (bảo vệ truyện mạng chưa tải). File EPUB gốc không bị sửa. DB riêng `mytextfix.db`, công tắc riêng. Thêm 12/2026: **regex**, **xem trước** trong hộp thoại, **nhập/xuất** bộ luật JSON (DB v2, cột `is_regex`). UX 18/12/2026: ô Thay bằng để trống (không khóa Lưu), gợi ý lý do khóa Lưu, nhãn nút Xóa từ rõ nghĩa. | [`docs/fork/textfix.md`](docs/fork/textfix.md) |
| Hy-MT3 — dịch trên máy, đa ngôn ngữ | **Đã gỡ (12/2026)** | Model 1.8B chạy trên máy dịch quá chậm (~6 chữ/giây trên chip MediaTek), không cứu được bằng cấu hình. Bài học còn giữ trong file chi tiết. | [`docs/fork/hyllm.md`](docs/fork/hyllm.md) |
| mytts — tốc độ đọc 0,5×–3× bước 0,1 | Đang dùng, đã xác nhận trên máy thật | Nút tốc độ trong trình đọc to thành tiếng thay danh sách cứng 6 mức (0,75–2×) bằng **thanh trượt 26 mức bước 0,1** (chặn giá trị `NaN`/vô cực, lưu cả khi kéo dở rồi đóng menu, hỗ trợ TalkBack `stateDescription`) kèm nút `-`/`+` `0,1×` và 4 nút nhanh `0,8×`/`1×`/`1,5×`/`2×`; nút chu kỳ qua tai nghe xoay 7 mức thực dụng (`0,8×–2,5×`). Module riêng `mytts/`, code gốc `ReadAloudSpeed.kt` giữ nguyên. UX 18/12/2026: nút tốc độ có icon Speed + nhãn trợ năng/title rõ ràng. | [`docs/fork/mytts.md`](docs/fork/mytts.md) |
| Tự cập nhật (`myupdate`) — cập nhật từ GitHub Release của fork | Đã nối, chưa kiểm tra trên máy thật | Chọn 3 chế độ tự kiểm tra (**Khi mở app** [mặc định] / **Mỗi ngày** / **Tắt**), kèm kiểm tra khi quay lại app từ nền sau 60s; hiện hộp thoại kèm **ghi chú phát hành cuộn được**, tải APK đúng flavor qua file `.part` tạm + đổi tên nguyên tử, đối chiếu HTTPS & SHA-256 64-hex (kể cả khi `digest: null`), **giữ lại APK đã tải** qua bước xin quyền `REQUEST_INSTALL_PACKAGES` rồi mở cài đặt hệ thống. Chỉ chạy ở bản release của fork. UX 18/12/2026: tự kiểm tra ngầm không tự mở hộp thoại, trạng thái hiện ở hàng Cài đặt, giải thích bước "Cho phép cài". | [`docs/fork/myupdate.md`](docs/fork/myupdate.md) |
| Nguồn truyện mạng (`mywebnovel`) — đọc online & tải EPUB | Đã nối, đã xác nhận trên máy thật (riêng tab Nhật ký/Đã lưu mới pass test + build, chưa kiểm tra máy thật) | Module riêng kéo truyện từ web (`sudugu520`, `piaotia`, `txt520`) có công tắc bật/tắt từng nguồn, sửa domain dự phòng, bộ lọc thông minh & ẩn nguồn 18+, **tìm kiếm gộp song song** (giữ nguyên kết quả & vị trí duyệt khi xem chi tiết rồi quay lại), **công cụ dịch từ khóa tìm kiếm riêng** (mặc định **Google Dịch trực tuyến** tự nhận diện ngôn ngữ gõ và dịch sang ngôn ngữ của nguồn truyện, tự dự phòng sang công cụ trong app, cho đổi trong Cài đặt), dán link bỏ `?`/`#`, **dịch hiển thị tách độc lập hoàn toàn khỏi `translationProvider` của trình đọc** (Trung→Việt tự động ưu tiên **QT Translator** → **MoxhiMT** → ML Kit, tối ưu bằng `DisplayTranslateSnapshot` qua `CompositionLocal` + lọc chương cả tên gốc lẫn tên dịch), dịch mô tả từng đoạn độc lập (bỏ qua dòng dấu câu `……`, timeout riêng từng đoạn, giữ ngắt đoạn `\n\n`, không cache bản dịch dở) + xem trước 6 dòng kèm nút **Xem thêm/Thu gọn**, tiêu đề màn hình 1 dòng. **3 tab Nguồn / Nhật ký / Đã lưu**: Nhật ký tự ghi mọi truyện đã mở/tải, Đã lưu chỉ chứa truyện người dùng bấm bookmark (nút ở chi tiết & từng dòng; bỏ lưu không xóa cache/chương). Đọc online qua Readium (kể cả khi ẩn nút thư viện) kèm LRU 20 chương, tải offline EPUB khóa `Mutex` theo sách + kiểm tra ảnh bìa thật (JPEG/PNG/GIF/WebP). DB riêng `mywebnovel.db` (v3, `MIGRATION_1_2` + `MIGRATION_2_3` thêm cột `favorite`). UX 18/12/2026: lối vào nằm trong menu ⋮ Thư viện, lưu sớm dòng truyện để bookmark/kệ sách dùng ngay, gợi ý mục lục rỗng, tìm kiếm gợi ý bật dịch từ khóa, danh sách nguồn mô tả + gợi ý nguồn tắt, dialog tải có tóm tắt/tùy chọn nâng cao, thay lỗi kỹ thuật thô, tiêu đề dự phòng. | [`docs/fork/mywebnovel.md`](docs/fork/mywebnovel.md) |
| Dịch trước theo chương & Toàn bộ (`mypretranslate`) | Đã nối, đã pass unit test JVM | Thêm chế độ **Dịch trước N chương cuốn chiếu** (mặc định `5`, chỉnh `1–20`) và **Dịch toàn bộ sách chạy nền** (FGS `dataSync` kèm WakeLock 6h, Pause/Resume giữ nguyên số đếm & vị trí, Stop không tự chạy lại khi lật trang), mặc định chỉ tự chạy cho dịch trên máy để bảo vệ API trả phí, tự bỏ qua chương web chưa tải kèm thông báo số chương bỏ qua, đồng thời giữ cache `SavedTranslations` qua `sessionFallbackCaches` dùng chung. UX 18/12/2026: mặc định Tắt; nếu `onDeviceOnly` chặn dịch vụ ngoài máy thì dừng ở trạng thái Tạm dừng kèm lỗi rõ ràng. | [`docs/fork/mypretranslate.md`](docs/fork/mypretranslate.md) |
| QT Translator (`myqt`) — dịch nhanh theo từ điển trên máy | Đã nối, đã xác nhận trên máy thật | Dịch tức thì Trung→Việt (<1 ms/câu) thuần Kotlin/FOSS trên cả `play` và `foss`, dùng từ điển nhị phân `QTDB` mmap từ gộp Google Drive + vBook (~828k VietPhrase, 175k+2.6k Names, 16.7k Phiên âm, 693 luật số/`{0}`), hỗ trợ chế độ **VietPhrase / Hán–Việt**, văn phong **Cổ điển / Hiện đại**, kho Name mở rộng, lược `的/了/着`, song ngữ, in nghiêng lời thoại, nhập file `.txt` đè và đặt làm ưu tiên #1 cho dịch hiển thị `mywebnovel`. UX 18/12/2026: xác nhận trước khi xóa override, chú thích định dạng + mô tả 3 file, báo lỗi nhập cụ thể (rỗng/quá lớn/đọc lỗi). | [`docs/fork/myqt.md`](docs/fork/myqt.md) |
| Nhập sách văn bản (`myimport`) | Đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật | Nhập TXT/Markdown/HTML (tối đa 64 MB) → tự nhận mã hóa (BOM, UTF-8, GB18030, Big5, UTF-16), đọc metadata `书名/作者`, chia chương (`第X章`, `序章`, `Chapter N`, `# heading` hoặc regex riêng), chương quá dài cắt theo đoạn ≤20k ký tự, dựng EPUB 3 nội bộ tại `files/myimport/<sha256>.epub` rồi đưa lên kệ qua `importExternalBook`. UX 18/12/2026: hủy giữa chừng, Thử lại đúng request/Chọn file khác, hiện chi tiết lỗi, gom mã hóa/mẫu chia chương vào Tùy chọn nâng cao. **Tự dọn rác khi nhập** (18/12/2026, mặc định bật, 4 tùy chọn con bật/tắt riêng): chương trùng tên + nội dung giống hệt (giữ bản đầu, cùng tên khác nội dung giữ cả hai), dòng tiêu đề lặp đầu chương, quảng cáo theo mẫu đa ngôn ngữ (Trung/Việt/Anh/Nhật/Hàn + URL/tên miền + dòng lỗi font `??`), quảng cáo lặp ≥ nửa số chương (dòng ≥12 ký tự, ≥3 chương); hiện tóm tắt số đã bỏ, đổi tùy chọn tự dọn lại bản xem trước; file mẫu 5.27 MB giảm 489→485 chương, bỏ 369 dòng quảng cáo. | [`docs/fork/myimport.md`](docs/fork/myimport.md) |
| Màu chữ song ngữ (`bilingual-colors`) | Đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật | Trong Cài đặt MoxhiMT/QT Translator, bật Song ngữ có thêm 2 hàng **Màu chữ bản gốc** / **Màu chữ bản dịch** (dùng chung một bộ màu cho cả 2 mô hình): mặc định theo giao diện sáng/tối của app (`null` = `theme.foreground`), hoặc tự chọn bằng 3 thanh R/G/B + mã Hex, có nút Mặc định và xem trước; ấn Song ngữ tắt thì ẩn màu. Màu thể hiện trên trang dịch song ngữ (tô 2 span trong `PageSwaps`, đổi màu cập nhật tại chỗ không dịch lại) và trong Focus Reading song ngữ (kể cả Focus đi theo Đọc to). | [`docs/fork/bilingual-colors.md`](docs/fork/bilingual-colors.md) |
| Focus Reading trên trang đã dịch + đi theo Đọc to (`focus-translation`) | Đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật | Mở Focus Reading ngay trên trang đang dịch (trước bị tắt vì đọc XHTML gốc thay vì bản dịch): câu hiện trong Focus là bản dịch tiếng Việt, giữ locator câu gốc để đồng bộ trang/lưu vị trí/thoát đúng chỗ; **song ngữ** hiện `nguyên văn\nbản dịch`; dùng chung `SentenceTranslations` (dịch vụ/model/cache/TextFix) của lượt dịch trang và tạm dừng lượt dịch trang khi Focus mở để tránh dịch trùng; lỗi dịch quay về nguyên văn. Khi đang **Đọc to** (kể cả đọc bản dịch), bật Focus Reading không làm mất giọng đọc: Focus nhảy theo câu đang đọc (song ngữ ghép nguyên văn + bản dịch), HUD chỉ còn play/pause + câu trước/sau điều khiển thẳng giọng đọc; hết phiên đọc thì tự thoát Focus. Chữ trong Focus tự thu cỡ bằng `TextMeasurer` để câu dài/song ngữ không bị cắt (tối thiểu 12sp, bớt padding dọc còn 40dp khi HUD ẩn). | [`docs/fork/focus-translation.md`](docs/fork/focus-translation.md) |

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
| `app/src/main/.../translate/PageTranslation.kt` | thêm cờ `bilingual` + `italic` vào `PageSwap`; cờ `italicDialogue` vào `SentenceTranslator`; ghép câu gốc + bản dịch khi tạo swap; cờ `backfillSkipped` lấp bù các câu bị nhảy cóc trong cùng chương (ưu tiên ngay khi cuộn lên hoặc rảnh sau cửa sổ trước mắt) | xóa các khối Fork hook |
| `app/src/main/.../translate/ServiceTranslate.kt` | trả cờ song ngữ + cờ nghiêng thoại theo công tắc MoxhiMT trong translator của trang | xóa các override + import |
| `app/src/main/.../translate/TranslationSettingsScreen.kt` | báo cho `TranslationSettingsTracker` lúc mở/đóng màn hình cài đặt dịch (trì hoãn dịch lại trang tới khi đóng) và lúc bấm xóa bản dịch đã lưu | xóa `DisposableEffect` + lời gọi `notifyCacheCleared()` |
| `app/src/main/.../reader/PageSwaps.kt` | gửi cờ `bilingual`/`italic` xuống JS; `pre-wrap` cho đoạn song ngữ; không thụt đầu dòng lên `H1..H6`/căn giữa; tạm mở bọc/bọc lại span nghiêng, áp lại tô sáng đọc to `activeSpoken` và neo vị trí `scrollY` khi lấp câu phía trên | xóa các khối Fork hook trong JS + dòng JSON |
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
| 10 file `res/values*/strings.xml` | (textfix) chuỗi `textfix_*` (kèm thư mục mới `values-vi`) | xóa các dòng `textfix_` + xóa `values-vi` |
| 10 file `res/values*/strings.xml` | thêm chuỗi `moxhi_*` đủ 10 ngôn ngữ (kèm dịch hoàn chỉnh ở `values-vi`) | xóa các dòng `moxhi_` |
| `app/src/main/.../tts/SpeechReadAloud.kt` | `speed` + `setSpeed` đổi hướng về `MyReadAloudSpeed.of` (mytts) | xóa import + khôi phục 2 dòng dùng `ReadAloudSpeed` |
| `app/src/main/.../tts/ReadAloudPlayer.kt` | gọi `MySpeedButton` thay `SpeedButton` của gốc | xóa import + đổi lại tên gọi |
| `app/src/main/.../tts/ReadAloudService.kt` | nút chu kỳ tốc độ + nhãn MediaSession đi qua `MyReadAloudSpeed` | xóa import + khôi phục 2 dòng gọi hàm gốc |
| `app/src/main/.../tts/PcmOutput.kt` | ngân sách stall chia theo `MyReadAloudSpeed.minimum()` | xóa import + khôi phục 1 dòng |
| `app/build.gradle.kts` | (fork id) `applicationId = "com.chmouel.liseur.fork"` (giữ `namespace` gốc; bản `dev` thành `.fork.dev`) | trả `applicationId` về `"com.chmouel.liseur"` |
| `app/src/main/res/values/strings.xml` | (fork id) đổi `app_name` và `library_title` thành `My Liseur` | đổi lại `Liseur` |
| `app/src/dev/res/values/strings.xml` | (fork id) đổi `app_name` thành `My Liseur (dev)` | đổi lại `Liseur (dev)` |
| `app/src/main/res/xml/shortcuts.xml` | (fork id) đổi 3 `android:targetPackage` sang `com.chmouel.liseur.fork` | đổi lại `com.chmouel.liseur` |
| `app/src/dev/res/xml/shortcuts.xml` | (fork id) đổi 3 `android:targetPackage` sang `com.chmouel.liseur.fork.dev` | đổi lại `com.chmouel.liseur.dev` |
| `app/build.gradle.kts` | (myupdate) `FORK_BUILD` trong `defaultConfig` (bump cùng `versionCode` mỗi lần phát hành fork) | xóa dòng `buildConfigField` + comment |
| `app/build.gradle.kts` | (merge v0.39.0) khối `composeCompiler { includeSourceInformation = false; includeTraceMarkers = false }`: `ReaderScreen` vượt giới hạn 64 KB method của JVM; chỉ mất thông tin debug của Compose, không đổi hành vi | xóa khối + comment `Fork hook` |
| `app/src/main/.../reader/ReaderScreen.kt` | (merge v0.39.0) các khối wiring được tách sang `mypretranslate/PreTranslateReaderHooks.kt` và `mymoxhimt/MoxhiReaderHooks.kt` để `ReaderScreen` nằm dưới giới hạn 64 KB | thay lời gọi bằng code cũ rồi xóa 2 file helper |
| `app/src/main/AndroidManifest.xml` | (mymoxhimt) 1 `<service>` `MoxhiDownloadService` (`foregroundServiceType="dataSync"`) để giữ lượt tải mô hình khi chuyển app | xóa khối `<service>` + comment |
| `app/src/main/AndroidManifest.xml` | (myupdate) quyền `REQUEST_INSTALL_PACKAGES` + provider FileProvider `${applicationId}.myupdate` | xóa quyền + khối provider |
| `app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt` | (myupdate) 2 import + `LaunchedEffect` gọi `onAppStart()` + `MyUpdateHost()` ngay sau `LiseurApp` | xóa 2 import + khối Fork hook |
| `app/src/main/kotlin/com/chmouel/liseur/ui/settings/SettingsScreen.kt` | (myupdate) 1 import + hàng `MyUpdateSettingsRow()` trong nhóm About (tự vẽ `RowDivider()` khi bật) | xóa import + các dòng Fork hook |
| 10 file `res/values*/strings.xml` | (myupdate) chuỗi `myupdate_*` (33 chuỗi) | xóa các dòng `myupdate_` |
| `docs/PRIVACY.md` | (myupdate) mục "App updates from GitHub (fork builds)"; (mywebnovel) mục "Web novel search query translation (fork builds)" cho `translate.googleapis.com` | xóa hai mục đó |
| `app/src/main/kotlin/.../ui/navigation/Routes.kt` | (mywebnovel) thêm `Route.WebNovel` (5 dòng) | xóa `WebNovel` khỏi `Route`, `tag`, `objectRoutes` |
| `app/src/main/kotlin/.../MainActivity.kt` | (mywebnovel) truyền `onOpenWebNovel` vào `LibraryRoute`/`SettingsScreen`, thêm nhánh `Route.WebNovel` | xóa các dòng `Fork hook` `onOpenWebNovel` và nhánh `Route.WebNovel` |
| `app/src/main/kotlin/.../ui/library/LibraryScreen.kt` | (mywebnovel) tham số `onOpenWebNovel` + 1 nút mở nhanh trên `TopAppBar` khi module bật | xóa import `Public`, tham số và khối nút `Fork hook` |
| `app/src/main/kotlin/.../ui/settings/SettingsScreen.kt` | (mywebnovel) tham số `onOpenWebNovel` + 1 hàng `WebNovelSettingsRow` | xóa tham số + 2 dòng `Fork hook` |
| `app/src/main/kotlin/.../reader/ReaderViewModel.kt` | (mywebnovel) tham số `webNovel`, wrap `container` trong `onCreatePublication`, gọi `enableNetwork()` sau `open()` | xóa tham số, lần gắn trong `factory` và các khối `Fork hook` |
| 10 file `res/values*/strings.xml` | (mywebnovel) chuỗi `webnovel_*` | xóa các dòng `webnovel_` |
| `app/src/main/AndroidManifest.xml` | (mypretranslate) khai báo `<service>` `PreTranslateService` (`foregroundServiceType="dataSync"`) | xóa khối `<service>` + comment |
| `app/src/main/kotlin/.../AppContainer.kt` | (mytextfix) dọn rule theo sách trong `BookRemoval.onBooksForgotten`; (mypretranslate) `present = mywebnovel.translationPresentUrls(context, database.bookDao())` (1 dòng, 2 chỗ) — logic giữ cache EPUB truyện web nằm ở file fork `mywebnovel/TranslationPresence.kt`; chia sẻ `sessionFallbackCaches`, và gọi `TranslationSettingsTracker.notifyCacheCleared()` trong `clearBookTranslations` | khôi phục `present` 1 dòng, `onBooksForgotten`, `clearBookTranslations` và bỏ `SessionFallbackPageTranslationCache` |
| `app/src/main/kotlin/.../translate/WholeBookPublication.kt` | (mypretranslate) overlay `WebNovelFeature.wrap` trong `onCreatePublication` | xóa field + lời gọi `wrap` |
| `app/src/main/kotlin/.../translate/TranslationSettingsScreen.kt` | (mypretranslate) chèn `PreTranslateSettingsGroup()` trước `WholeBookTranslationsGroup()` | xóa lời gọi `PreTranslateSettingsGroup()` |
| `app/src/main/kotlin/.../reader/ReaderScreen.kt` | (mypretranslate) chờ `preTranslateIdentity` sẵn sàng, theo dõi chương hiện tại & trạng thái trang bận để chạy `PreTranslateController`, `stopForBook` khi tắt/đổi công cụ, vẽ `PreTranslateReaderStrip`; truyền `backfillSkipped = true` vào `PageTranslation` | xóa khối `Fork hook` `preTranslate*` và tham số `backfillSkipped` |
| 10 file `res/values*/strings.xml` | (mypretranslate) chuỗi `pretranslate_*` | xóa các dòng `pretranslate_` |
| `app/src/foss/.../TranslateFeatureFactory.kt` & `app/src/play/.../TranslateFeatureFactory.kt` | (myqt) thêm `QtTranslationService` vào danh sách dịch | xóa import + dòng |
| `app/src/main/.../translate/ServiceTranslate.kt` & `TranslationSheet.kt` | (myqt) mở rộng `bilingual` và `italicDialogue` cho `QtTranslationService` | xóa nhánh `QtTranslationService` + import |
| `app/src/main/.../mymoxhimt/PageTranslationRefresh.kt` & `reader/ReaderScreen.kt` | (myqt) thêm `qtRevision` và quan sát `QtPreferences.settingsRevision` | xóa `qtRevision` + `qtSwitches` |
| `app/src/main/.../mywebnovel/` (`WebNovelDisplayTranslator.kt`, `WebNovelQueryTranslator.kt`, `WebNovelScreen.kt`) | (myqt) ưu tiên #1 `myqt` cho Trung→Việt hiển thị, bỏ qua `concurrencyGate`, gắn `qtRevision`, loại `myqt` khỏi dịch từ khóa | gỡ `QtTranslationService.ID` & `qtRevision` |
| 10 file `res/values*/strings.xml` | (myqt) thêm chuỗi `myqt_*` + cập nhật `webnovel_display_zh_provider_auto` | xóa các dòng `myqt_` |
| `.gitignore` | (myqt) bỏ qua 3 thư mục dữ liệu `.txt` nguồn nặng trong `QT Translator/` (`QT Translator/QT Translator_*/`) | xóa 2 dòng comment + ignore đó |
| `app/src/main/kotlin/.../ui/navigation/Routes.kt` | (myimport) thêm `Route.MyImport` (3 dòng) | xóa `MyImport` khỏi `Route`, `tag`, `objectRoutes` |
| `app/src/main/kotlin/.../MainActivity.kt` | (myimport) `onOpenImport` vào `LibraryRoute`/`SettingsScreen`, nhánh `Route.MyImport` | xóa các dòng `Fork hook` `onOpenImport` và nhánh `Route.MyImport` |
| `app/src/main/kotlin/.../ui/library/LibraryScreen.kt` | (myimport) tham số `onOpenImport` + 1 mục trong menu "+" | xóa tham số + khối `Fork hook` |
| `app/src/main/kotlin/.../ui/settings/SettingsScreen.kt` | (myimport) tham số `onOpenImport` + 1 hàng `ImportSettingsRow` | xóa tham số + 2 dòng `Fork hook` |
| 10 file `res/values*/strings.xml` | (myimport) chuỗi `myimport_*`; (textfix) 12 chuỗi mới `textfix_regex*`/`textfix_preview*`/`textfix_import*`/`textfix_export*`/`textfix_transfer*` | xóa các dòng tương ứng |
| `app/schemas/com.chmouel.liseur.mytextfix.TextFixDatabase/2.json` | (textfix) schema DB v2 (cột `is_regex`) | xóa file, trả DB về version 1 |
| `app/schemas/com.chmouel.liseur.mywebnovel.WebNovelDatabase/3.json` | (mywebnovel) schema DB v3 (cột `favorite` cho tab Đã lưu) | xóa file, trả DB về version 2 |
| `app/src/main/.../reader/focus/FocusReadingController.kt` | (focus-translation) field `cursor` đổi sang `FocusSentenceSource` (file fork), thêm tham số `translator: FocusSentenceTranslator? = null` cho `start`, bọc `PlainFocusSource` ở `startWithCursor` | khôi phục kiểu `FocusReadingCursor`, bỏ tham số translator |
| `app/src/main/.../reader/ReaderScreen.kt` | (focus-translation) bỏ `!pageTranslated` ở `focusReadingFromHere`, gọi `startTranslated` khi có `pageTranslation`, thêm field `startTranslated` vào `ReaderFocusReadingActions`, `LaunchedEffect` gọi `setForkPaused` | xóa các khối Fork hook, khôi phục điều kiện `!pageTranslated` |
| `app/src/main/.../reader/ReaderActivity.kt` | (focus-translation) truyền `startTranslated` vào `ReaderFocusReadingActions` | xóa khối + import `FocusSentenceTranslator` |
| `app/src/main/.../reader/ReaderViewModel.kt` | (focus-translation) overload `startFocusReading(selection, translator)` | xóa overload + import |
| `app/src/main/.../translate/PageTranslation.kt` | (focus-translation) `forkPaused` + `setForkPaused` và nhánh chờ trong `walk` | xóa field, method và nhánh Fork hook |
| `app/src/main/.../reader/focus/FocusReadingHud.kt` | (focus-translation) đầu `FocusBottomPill`: `if (state.followingReadAloud) { FocusReadAloudPill(...); return }` (thân UI gốc bên dưới giữ nguyên từng byte); đổi 2 hàm `FocusPlayPauseButton`/`FocusControlButton` từ `private` sang `internal`. Pill mới `FocusReadAloudPill` nằm ở file fork `reader/focus/FocusReadAloudHud.kt` | xóa nhánh `if (state.followingReadAloud)`, xóa `FocusReadAloudHud.kt`, trả 2 hàm về `private` |
| `app/src/main/.../reader/focus/FocusReadingController.kt` | (focus-translation) field `followReadAloud`, `followingReadAloud` ở state, `startFollowingReadAloud`/`updateFollowingReadAloud`, chặn `play/pause/step/setAutoAdvance` khi follow | xóa field/method và các cờ `followingReadAloud` |
| `app/src/main/.../reader/chrome/FocusReadingOverlay.kt` | (focus-translation, 6 khối `// Fork hook` theo vùng) đo chữ bằng `TextMeasurer` + `fitFocusFontSizeSp` để tự thu cỡ chữ vừa màn hình (`MIN_FIT_SP`, chỉ thu chứ không phóng — chạy cho **mọi** trang, kể cả trang không dịch), padding dọc 40/96dp theo HUD và ngang 24dp (gốc 28/96dp); (bilingual-colors) đọc `BilingualColorPreferences`, tham số `originalLength`, `focusDisplayText` tô màu 2 dòng | khôi phục padding 28/96dp, bỏ `fitFocusFontSizeSp`, trả `fontSizeSp = focusSentenceFontSizeSp(...)`; trả `text = text` màu `theme.foreground` |
| `app/src/main/.../mymoxhimt/MoxhiSettingsRows.kt` & `myqt/QtSettingsRows.kt` | (bilingual-colors) import + `if (bilingual) BilingualColorRows()` sau hàng Song ngữ | xóa import + 2 dòng `if (bilingual)` |
| `app/src/main/.../reader/PageSwaps.kt` | (bilingual-colors) `setColors`/`colorLiteral`, `textColors`, JS `unwrapStyled`/`styleSwaps` thay `unwrapDialogue`/`italiciseDialogue`, API `setColors` | xóa các khối Fork hook, khôi phục `unwrapDialogue`/`italiciseDialogue` |
| `app/src/main/.../reader/TranslatedPages.kt` | (bilingual-colors) tham số `colors`, `sentColors`, merge `colors.map {}`, gọi `PageSwaps.setColors` | xóa tham số/khối Fork hook |
| `app/src/main/.../reader/ReaderScreen.kt` | (bilingual-colors) `bilingualColorFlow` truyền vào `TranslatedPages.follow`; truyền `originalLength` qua `focusReadAloudText`/action/overlay | xóa import, `bilingualColorFlow` và tham số `originalLength` |
| `app/src/main/.../reader/ReaderViewModel.kt` & `ReaderActivity.kt` | (bilingual-colors) thêm tham số `originalLength` cho follow action | bỏ tham số `originalLength` |
| `app/src/main/.../reader/focus/FocusTranslatedReading.kt`, `FocusReadAloud.kt`, `FocusReadingCursor.kt`, `FocusReadingController.kt` | (bilingual-colors) `FocusDisplayText`, `originalLength` trong `FocusSentence`/state, truyền qua `display`/`focusReadAloudText`/start-update follow | xóa `FocusDisplayText`/`originalLength` và trả kiểu String như cũ |
| 10 file `res/values*/strings.xml` | (bilingual-colors) 6 chuỗi `bilingual_color_*` | xóa các dòng `bilingual_color_` |
| `app/src/test/.../companion/ChapterMapTest.kt` | (lỗi gốc) 1 test mới `a serial-sized book maps without walking the order per entry` (12 001 chương) khóa bản sửa ANR `ChapterMap.of()` | xóa test đó |
| `app/src/test/.../reader/FocusReadingUiTest.kt` | (bilingual-colors) 1 test mới `focusDisplayText colors the original and translation lines separately` | xóa test đó |
| `app/src/test/.../translate/SentenceTranslationsTest.kt` | (textfix) 1 test mới `dynamic word rules re-apply over shared accepted translations without re-asking translator` | xóa test đó |

Test riêng của fork nằm ở file thêm mới `app/src/test/.../reader/PageSwapsForkTest.kt`
(5 test Rhino cho phần span màu/nghiêng của `PageSwaps`: tách màu 2 dòng song ngữ,
nghiêng chỉ phần lời thoại, đọc lại câu sau khi bọc span, gỡ màu trả lại text node,
phông nghiêng yếu dùng Inter) — xóa file là gỡ, không đụng `PageSwapsTest.kt` gốc.

Ngoài ra: toàn bộ code tính năng nằm trong các file/danh mục riêng thêm mới —
xem mục "file mới hoàn toàn" trong từng file chi tiết (xóa danh mục là gỡ hết).

## Phát hành fork

- **v0.39.0-fork.16** (19/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.16`, `versionCode 139`,
  `FORK_BUILD 16`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `f99ede29ff7ebf5d45e286602c9b5454d32b0138de6eaad3a8211852b2c01f6b`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `e8d5d015ed78a530b261be8461c14c640aee41c9e1f79dbdf7c4374fb1df0cf5`).
  Nội dung: **dọn gọn chỗ nối vào code gốc** (không thêm tính năng; hành vi giữ nguyên)
  — tách pill Focus-đi-theo-Đọc-to sang `reader/focus/FocusReadAloudHud.kt`, gộp `present`
  ở `AppContainer.kt` sang `mywebnovel/TranslationPresence.kt`, gắn mốc `Fork hook` từng
  khối ở `FocusReadingOverlay.kt`/`ChapterMap.kt`, thêm 5 test Rhino `PageSwapsForkTest.kt`.
- **v0.39.0-fork.15** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.15`, `versionCode 138`,
  `FORK_BUILD 15`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `4e00fa091e3556d4e905d21952f23cd24c5e710a4da93bf67ecba83a17d174b9`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `51b469c8d6a999dc956d80bd07703fe6b4d903acd9a00747fb0812cffc5abec3`).
  Nội dung: **màu chữ song ngữ** (MoxhiMT/QT dùng chung): mặc định theo giao
  diện sáng/tối, hoặc tự chọn RGB/Hex; áp dụng trang dịch song ngữ và Focus
  Reading (kể cả follow Đọc to).
- **v0.39.0-fork.14** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.14`, `versionCode 137`,
  `FORK_BUILD 14`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `320b05688dd2af006bf49c8117267b0fa091d0d0f97945107c45d120f4851f9e`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `0648a62946b66cadd83e29084004804d3a0fa6e221430d1bb2426ec266401e44`).
  Nội dung: sửa Focus Reading bị cắt chữ khi câu dài/song ngữ (tự thu cỡ chữ
  bằng `TextMeasurer` vừa khung màn hình, giảm padding dọc khi HUD ẩn).
- **v0.39.0-fork.13** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.13`, `versionCode 136`,
  `FORK_BUILD 13`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `9c6a1078a7b2f8ec71e7d1c579a08066042cfa32065478e1f49f2aa75cc2a4b7`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `c1c37170d0953b1fff36ffdface7499a24220318a8b431fcb8794e8e8cef19df`).
  Nội dung: **Focus Reading đi theo Đọc to** (giữ giọng đọc khi bật Focus, Focus
  nhảy theo câu đang đọc kể cả bản dịch/song ngữ, HUD điều khiển thẳng giọng đọc,
  thoát Focus không mất giọng).
- **v0.39.0-fork.12** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.12`, `versionCode 135`,
  `FORK_BUILD 12`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `89462ddd7cf9a7cfb1481425c6c530cc8c2ebc02f51814ea7e6f830290e8828a`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `a7fb87792249ef15a2dbf62d1e2026dc52468ad58eed5baaf9c01ea7609ba1ce`).
  Nội dung: **Focus Reading trên trang đã dịch** kể cả chế độ song ngữ (câu hiện
  bản dịch, giữ locator câu gốc để đồng bộ/lưu vị trí/thoát đúng chỗ; dùng chung
  `SentenceTranslations` của lượt dịch trang, tạm dừng dịch trang khi Focus mở;
  lỗi dịch hiện nguyên văn).
- **v0.39.0-fork.11** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.11`, `versionCode 134`,
  `FORK_BUILD 11`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `196d98a2e39f58963a1ccfe15ca7772bdf85c9f7abbc45811ba8832f3f6ce6b5`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `eb1f4d09b724ecabea38fc213bbd64f1c7a7848e89fcb909dc254d3f41967a97`).
  Nội dung: sửa nhận diện ngôn ngữ `myimport` cho truyện Trung có ký tự `ー`
  hoặc kana/hangul lẻ (trước bị nhận nhầm tiếng Nhật/Hàn nên Dịch không dùng
  được mô hình MoxhiMT/QT); sách cũ cần xoá và nhập lại file TXT.
- **v0.39.0-fork.10** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.10`, `versionCode 133`,
  `FORK_BUILD 10`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `f99fd720a9694ecdf00b4f1e18ead59360b0a832bec73707ca972fb0c2ace0f9`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `b5128d9cb9b7ab89c58c9216711356fd42b9cd45f973e9b8b68992e9580231a9`).
  Nội dung: thêm **Tự dọn rác khi nhập** cho `myimport` (công tắc mặc định bật + 4
  tùy chọn con: chương trùng lặp, dòng tiêu đề lặp, quảng cáo theo mẫu đa ngôn ngữ,
  quảng cáo lặp ≥ nửa số chương; tóm tắt số đã bỏ, đổi tùy chọn dọn lại bản xem trước;
  file mẫu 5.27 MB giảm 489→485 chương, bỏ 369 dòng quảng cáo).
- **v0.39.0-fork.9** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.9`, `versionCode 132`,
  `FORK_BUILD 9`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `4db0adb94bb5e5f71fd36f8c57be25f83705f9ba6abb930b821eac9b24ca11f3`) + `app-foss-release.apk`
  (172.3 MiB, SHA-256 `a41418d0bd2dc6b61dd789343255c6c3eab5c25fc8dea58ccc0d0b4e28c59429`).
  Nội dung: sửa lỗi toàn bộ module fork (xem mục "Rà soát và sửa lỗi các module
  fork (18/12/2026)" ở trên) và các cải thiện UX từ commit `fix(ux)` (trạng thái
  giữ qua xoay màn hình, hộp thoại gọn hơn, mô tả/nhãn rõ ràng hơn).
- **v0.39.0-fork.8** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.8`, `versionCode 131`,
  `FORK_BUILD 8`, release kèm `app-play-release.apk` (233.5 MB) + `app-foss-release.apk` (172.3 MB).
  Nội dung: tách định danh **My Liseur** (`com.chmouel.liseur.fork`) khỏi Liseur
  CH Play/F-Droid, thêm 3 tab Nguồn/Nhật ký/Đã lưu và bookmark cho `mywebnovel`
  (DB v3), ghi chú khóa OAuth Google Drive cho bản dev/release.
- **Định danh & nâng cấp từ bản cũ (`v0.39.0-fork.7` trở về trước):** từ bản build tiếp theo trở đi, fork dùng `applicationId = "com.chmouel.liseur.fork"` (`dev`: `com.chmouel.liseur.fork.dev`) và tên `My Liseur` (`dev`: `My Liseur (dev)`). Khi cài lần đầu bản mới lên máy đang dùng bản fork cũ (`com.chmouel.liseur`), Android sẽ cài song song 2 app: vào bản cũ bấm **Sao lưu (Backup)** → mở `My Liseur` bấm **Khôi phục (Restore)** → rồi gỡ bản cũ; từ các bản sau trở đi lại cập nhật đè bình thường và không trùng CH Play nữa.
- **v0.39.0-fork.7** (17/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.7`, `versionCode 130`,
  `FORK_BUILD 7`, release kèm `app-play-release.apk` (233.5 MB) + `app-foss-release.apk` (172.3 MB).
  Nội dung: thêm `myimport` (nhập TXT/Markdown/HTML thành EPUB lên kệ) và nâng `mytextfix`
  (regex, xem trước, nhập/xuất bộ luật JSON, DB v2).
- **v0.39.0-fork.6** (17/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.6`, `versionCode 129`,
  `FORK_BUILD 6`, release kèm `app-play-release.apk` (233.4 MB) + `app-foss-release.apk` (172.2 MB).
  Nội dung: đồng bộ nền upstream **v0.39.0** (audiobook nghe offline và phát song song qua
  liseur-sync, sửa đồng bộ Google Drive, tách focus reading khỏi read aloud, sửa ngắt câu sau
  chữ viết tắt) và giữ nguyên toàn bộ tính năng fork; `ReaderScreen` vượt giới hạn 64 KB method
  của JVM nên phần wiring pre-translate/Moxhi được tách sang
  `mypretranslate/PreTranslateReaderHooks.kt` và `mymoxhimt/MoxhiReaderHooks.kt`, kèm tắt
  source information/trace markers của Compose compiler.
- **v0.38.0-fork.5** (15/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.5`, `versionCode 127`,
  `FORK_BUILD 5`, release kèm `app-play-release.apk` (232.8 MB) + `app-foss-release.apk` (171.6 MB).
  Nội dung: rà soát, vá lỗi và tinh gọn 6 module fork cùng bộ từ điển QT:
  - `mywebnovel`: giới hạn stream tải ảnh bìa tối đa 5 MiB qua `readBoundedBytes` (chặn OOM khi `contentLength == -1`); sửa `escapeXml` duyệt theo Unicode code point giữ nguyên emoji & chữ Hán mở rộng (CJK Ext B+) cho cả đọc trực tuyến qua overlay và xuất EPUB; bỏ `!!` khi thử lại tìm kiếm; gom `matchedRelativePath` và `resolvePairState` (thêm fallback cắt mã vùng cho dịch tìm kiếm); xóa 2 hàm chết (`isSourceEnabled`, `resetSourceUrl`).
  - `myqt`: sửa mục từ điển cốt lõi `"新世界"` → `"thế giới mới"` trong `merge_qt_data.py` và đóng gói lại `qt_dict.qtgz` (fingerprint `7c2c5c6e1474`); giới hạn luồng nhập file đè 16 MiB (`readBoundedUtf8`), thay nguyên tử bằng `Files.move(REPLACE_EXISTING)`; kiểm tra header `QTDB` (magic/version/fingerprint/section bounds) và tự giải nén lại nếu file binary cache hỏng (`openOrRepairQtdb`); xóa hàm chết `clearAllOverrides`.
  - `mymoxhimt`: dọn file `.bak`/`.meta.part` mồ côi đầu `downloadMissing`, sao lưu `.meta` và ghi qua `.meta.part` khi swap, nâng WakeLock tải mô hình lên 6 giờ (`WAKE_LOCK_TIMEOUT_MS`), và sửa race condition gán `downloadJob` (`@Volatile` + `CoroutineStart.LAZY`).
  - `myupdate`, `mytextfix` & `mypretranslate`: hủy OkHttp `Call` ngay khi hủy kiểm tra cập nhật (`invokeOnCompletion`), chặn redirect xuống HTTP (`.followSslRedirects(false)`), sửa race condition `checkJob`/`downloadJob` (`@Volatile` + `CoroutineStart.LAZY`) và xóa chuỗi thừa `myupdate_auto_check_detail` ở 10 `strings.xml`; khóa `writeMutex` trong `TextFixStore.add()` tránh trùng rule khi bấm nhanh; dọn `lateinit var launched` thừa ở `PreTranslateController`.
- **v0.38.0-fork.4** (15/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.4`, `versionCode 126`,
  `FORK_BUILD 4`, release kèm `app-play-release.apk` (232.8 MB) + `app-foss-release.apk` (171.6 MB).
  Nội dung: tích hợp công cụ dịch **QT Translator (`myqt`)** thuần Kotlin/FOSS trên cả `play` và
  `foss` (<1 ms/câu, mmap từ điển `QTDB` gộp Google Drive + vBook `qt_dict.qtgz`, hỗ trợ VietPhrase /
  Hán–Việt, Cổ điển / Hiện đại, Name mở rộng, lược trợ từ `的/了/着`, song ngữ, in nghiêng lời
  thoại và nhập `.txt` đè); tách công cụ dịch hiển thị `mywebnovel` độc lập khỏi trình đọc và đặt
  `myqt` làm ưu tiên #1 cho Trung→Việt; dịch mô tả truyện từng đoạn kèm nút Xem thêm/Thu gọn;
  lấp bù các câu bị nhảy cóc trong chương (`backfillSkipped`) kèm neo `scrollY`; và bổ sung 3 chế độ
  tự kiểm tra cập nhật (`Khi mở app` [mặc định] / `Mỗi ngày` / `Tắt`) trong `myupdate`.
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

## Cách cập nhật từ repo gốc sau này

1. Merge code gốc như bình thường; dò lại từng dòng trong bảng chỗ nối ở trên.
2. Mở file chi tiết của tính năng liên quan (cột "Chi tiết") và làm theo mục
   "kiểm tra sau khi kéo code gốc" của nó.
