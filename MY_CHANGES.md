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

## Danh sách tính năng

| Tính năng | Trạng thái | Tóm tắt | Chi tiết |
|---|---|---|---|
| MoxhiMT — dịch Trung→Việt trên máy | Đang dùng, đã xác nhận trên máy thật | Cách dịch chạy mô hình ONNX ngay trên điện thoại (không cần mạng/khóa API), kèm: đọc song ngữ Trung–Việt khi dịch trang, lời thoại trong ngoặc in nghiêng (khung dịch luôn nghiêng; trên trang có công tắc riêng, mặc định tắt), sách phồn thể tự hiện chữ giản thể. | [`docs/fork/moxhimt.md`](docs/fork/moxhimt.md) |

## Bảng chỗ nối vào code gốc

Mọi chỗ đều có comment `Fork hook` hoặc comment của fork. Cập nhật từ
repo gốc thì kiểm tra đúng các chỗ này:

| File gốc | Chỗ nối | Gỡ bỏ |
|---|---|---|
| `gradle/libs.versions.toml` | thêm bản `onnxruntime = "1.32.0"` + khai báo thư viện | xóa 2 dòng |
| `app/build.gradle.kts` | 1 dòng `implementation(libs.onnxruntime.android)` | xóa dòng + comment |
| `app/src/foss/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch | xóa import + dòng |
| `app/src/play/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch | xóa import + dòng |
| `app/src/main/.../translate/TranslationSheet.kt` | 2 chỗ: ẩn câu gốc theo công tắc song ngữ; in nghiêng hội thoại MoxhiMT (truyền họ phông nghiêng vào `BodyContent`) | xóa các khối Fork hook + import |
| `app/src/main/.../translate/PageTranslation.kt` | thêm cờ `bilingual` + `italic` vào `PageSwap`; cờ `italicDialogue` vào `SentenceTranslator`; ghép câu gốc + bản dịch khi tạo swap | xóa các khối Fork hook |
| `app/src/main/.../translate/ServiceTranslate.kt` | trả cờ song ngữ + cờ nghiêng thoại theo công tắc MoxhiMT trong translator của trang | xóa các override + import |
| `app/src/main/.../reader/PageSwaps.kt` | gửi cờ `bilingual`/`italic` xuống JS; `pre-wrap` cho đoạn song ngữ; bọc span nghiêng + đóng băng node + mở bọc khi restore | xóa các khối Fork hook trong JS + dòng JSON |
| `app/src/main/.../reader/ReaderScreen.kt` | quan sát công tắc song ngữ và nghiêng thoại, chạy lại `changeTranslation` khi đổi | xóa khối Fork hook |
| `app/src/main/.../reader/ReaderViewModel.kt` | tham số `scriptConversion` (mặc định null), gắn trong `factory`, 1 dòng `wrapIfTraditional` trong `onCreatePublication` | xóa tham số, lần gắn, dòng gọi, import |
| 9 file `res/values*/strings.xml` | thêm chuỗi `moxhi_*` (18 chuỗi) | xóa các dòng `moxhi_` |

Ngoài ra: toàn bộ code tính năng nằm trong các file/danh mục riêng thêm mới —
xem mục "file mới hoàn toàn" trong từng file chi tiết (xóa danh mục là gỡ hết).

## Cách cập nhật từ repo gốc sau này

1. Merge code gốc như bình thường; dò lại từng dòng trong bảng chỗ nối ở trên.
2. Mở file chi tiết của tính năng liên quan (cột "Chi tiết") và làm theo mục
   "kiểm tra sau khi kéo code gốc" của nó.
3. Nếu thêm tính năng mới: tạo `docs/fork/<tên>.md` cho chi tiết, rồi khai báo
   một dòng ở "Danh sách tính năng" + các chỗ nối vào bảng ở trên.
