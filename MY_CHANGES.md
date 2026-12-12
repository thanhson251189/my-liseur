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
7. Kiểm tra sau khi sửa: dùng Gradle wrapper, chủ yếu bản `play`.
   Chạy thêm bản `foss` khi đụng vào phần dùng chung hoặc trước khi phát hành.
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
| MoxhiMT — dịch Trung→Việt trên máy | Đang dùng, đã xác nhận trên máy thật | Cách dịch chạy mô hình ONNX ngay trên điện thoại (không cần mạng/khóa API), kèm: đọc song ngữ Trung–Việt khi dịch trang, lời thoại trong ngoặc in nghiêng (khung dịch luôn nghiêng; trên trang có công tắc riêng, mặc định tắt), sách phồn thể tự hiện chữ giản thể. | [`docs/fork/moxhimt.md`](docs/fork/moxhimt.md) |
| Hy-MT3 — dịch trên máy, đa ngôn ngữ | Đang dùng, đã xác nhận dịch được trên máy thật | Cách dịch thứ hai: model Tencent Hy-MT3 1.8B nhúng trong app qua llama-bro (Android cấm app chạy file nhị phân tự tải — đã đo). Model ~1.35 GB tải một lần, nguồn bất kỳ, đích ~22 ngôn ngữ, công tắc "văn phong tiên hiệp" cho tiếng Việt (mặc định bật). Text không rời máy. | [`docs/fork/hyllm.md`](docs/fork/hyllm.md) |

## Bảng chỗ nối vào code gốc

Mọi chỗ đều có comment `Fork hook` hoặc comment của fork. Cập nhật từ
repo gốc thì kiểm tra đúng các chỗ này:

| File gốc | Chỗ nối | Gỡ bỏ |
|---|---|---|
| `gradle/libs.versions.toml` | thêm bản `onnxruntime = "1.32.0"` + khai báo thư viện; thêm `llamaBro = "2.4.0-alpha"` + khai báo `llamabro-bom`/`llamabro` | xóa các dòng onnxruntime / llamaBro |
| `app/build.gradle.kts` | 1 dòng `implementation(libs.onnxruntime.android)`; 2 dòng `platform(libs.llamabro.bom)` + `implementation(libs.llamabro)`; **`minSdk` 26 → 29** (llama-bro yêu cầu API 29) | xóa các dòng implementation + comment, trả minSdk = 26 |
| `app/src/foss/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT + 1 dòng Hy-MT3 vào danh sách cách dịch | xóa import + dòng |
| `app/src/play/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT + 1 dòng Hy-MT3 vào danh sách cách dịch | xóa import + dòng |
| `app/src/main/.../translate/TranslationSheet.kt` | 2 chỗ: ẩn câu gốc theo công tắc song ngữ; in nghiêng hội thoại MoxhiMT (truyền họ phông nghiêng vào `BodyContent`) | xóa các khối Fork hook + import |
| `app/src/main/.../translate/PageTranslation.kt` | thêm cờ `bilingual` + `italic` vào `PageSwap`; cờ `italicDialogue` vào `SentenceTranslator`; ghép câu gốc + bản dịch khi tạo swap | xóa các khối Fork hook |
| `app/src/main/.../translate/ServiceTranslate.kt` | trả cờ song ngữ + cờ nghiêng thoại theo công tắc MoxhiMT trong translator của trang | xóa các override + import |
| `app/src/main/.../reader/PageSwaps.kt` | gửi cờ `bilingual`/`italic` xuống JS; `pre-wrap` cho đoạn song ngữ; bọc span nghiêng + đóng băng node + mở bọc khi restore | xóa các khối Fork hook trong JS + dòng JSON |
| `app/src/main/.../reader/ReaderScreen.kt` | quan sát công tắc song ngữ và nghiêng thoại, chạy lại `changeTranslation` khi đổi | xóa khối Fork hook |
| `app/src/main/.../reader/ReaderViewModel.kt` | tham số `scriptConversion` (mặc định null), gắn trong `factory`, 1 dòng `wrapIfTraditional` trong `onCreatePublication` | xóa tham số, lần gắn, dòng gọi, import |
| 9 file `res/values*/strings.xml` | thêm chuỗi `moxhi_*` (18 chuỗi) và `hy_*` (12 chuỗi, `hy_label`/`moxhi_label` không dịch) | xóa các dòng `moxhi_` / `hy_` |

Ngoài ra: toàn bộ code tính năng nằm trong các file/danh mục riêng thêm mới —
xem mục "file mới hoàn toàn" trong từng file chi tiết (xóa danh mục là gỡ hết).

## Cách cập nhật từ repo gốc sau này

1. Merge code gốc như bình thường; dò lại từng dòng trong bảng chỗ nối ở trên.
2. Mở file chi tiết của tính năng liên quan (cột "Chi tiết") và làm theo mục
   "kiểm tra sau khi kéo code gốc" của nó.
