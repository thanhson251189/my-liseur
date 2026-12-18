# myimport — nhập TXT/Markdown/HTML thành sách EPUB

## Nhập sách văn bản (`myimport`) — đã nối, đã pass unit test JVM; chưa kiểm tra trên máy thật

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

- **File mới** (`app/src/main/kotlin/com/chmouel/liseur/myimport/`):

  | File | Việc |
  |---|---|
  | `ImportModels.kt` | `SplitChapter`, `ParsedDocument`, `ImportError`, `ImportException`, `ImportState` dùng chung |
  | `ImportTextDecoder.kt` | Nhận mã hóa: BOM, UTF-16 không BOM, UTF-8 strict, rồi chọn GB18030/Big5 bằng tỉ lệ chữ Hán thông dụng; giới hạn 64 MiB |
  | `ImportChapterSplitter.kt` | Thuần JVM: nhận tiêu đề chương (Trung/Anh/Markdown/regex riêng), đọc `书名/作者`, cắt chương quá dài theo đoạn, `paragraphsOf` (nối dòng bị wrap cứng, giữ từng đoạn Hán) |
  | `ImportDocumentParser.kt` | Phân loại TXT/MD/HTML, HTML→text qua Jsoup, bỏ marker Markdown nội dòng, nhận diện ngôn ngữ sách |
  | `ImportEpubBuilder.kt` | Sinh EPUB 3 (mimetype STORED trước, OPF/nav/NCX, XHTML từng chương), `escapeXml` theo code point |
  | `ImportController.kt` | Singleton `MyImport`: đọc URI có giới hạn, giữ trạng thái qua xoay màn hình, dựng EPUB và gọi `importExternalBook`; kèm `ImportPreferences` (công tắc bật/tắt) |
  | `ImportScreen.kt` | `ImportScreen` (chọn file, mã hóa, mẫu chia chương, xem trước chương, nhập) và `ImportSettingsRow` (Cài đặt) |

  Test: `app/src/test/.../myimport/ImportTextParserTest.kt` (19 test).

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