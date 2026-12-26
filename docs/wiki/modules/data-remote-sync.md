# Kết nối máy chủ và đồng bộ

Client cho từng loại máy chủ (calibre-web, Komga, BookOrbit, liseur-sync, OPDS, KOReader kosync), định tuyến qua `RemoteRouter` và điều phối đồng bộ vị trí/chú thích một lượt tại một thời điểm.

## File chính

- [RemoteRouter.kt:6-15](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L6-L15) — router chọn impl theo `ServerKind`; phần còn lại của app không biết có nhiều loại server.
- [RemoteRouter.kt:15-39](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L15-L39) — các map catalog/file/position/deleter/uploader/audiobook/live theo kind; thiếu trong map nghĩa là hành động không được cung cấp.
- [ServerKind.kt:40-72](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt#L40-L72) — năm kind: BOOKORBIT, LISEUR_SYNC, CALIBRE, KOMGA, CUSTOM; tiền tố URL là một phần của schema DB.
- [PositionSyncCoordinator.kt:25-54](../../../app/src/main/kotlin/com/chmouel/liseur/sync/PositionSyncCoordinator.kt#L25-L54) — điều phối một lượt sync tại một thời điểm; request tới sau chỉ nhập lượt đang chạy nếu lượt đó bắt đầu sau request.

## Ranh giới và luồng

- `data/remote/` giữ contract dùng chung (`CatalogSource`, `FileSource`, `PositionSync`, `RemoteResult`); impl thật nằm theo thư mục con `calibre/`, `komga/`, `bookorbit/`, `liseursync/`, `opds/`, `kosync/`.
- [UploadSpools.kt:7-33](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/UploadSpools.kt#L7-L33) — dọn các bản sao tệp tạm khi upload sách bị bỏ dở.
- `AppContainer` lắp các impl vào `RemoteRouter` theo kind ([AppContainer.kt:1058](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1058)); custom OPDS không có position sync riêng mà đi kèm peer kosync.
- liseur-sync là log chỉ-append: di chuyển cursor và áp dụng trang trong cùng transaction, payload suy ra từ trạng thái đã lưu để retry giống hệt từng byte.
- Vị trí cục bộ là locator Readium; hợp nhất về `domain/ReadingStateMerge.kt` ở [domain-data.md](domain-data.md), module này chỉ thi hành quyết định Push/Pull.
- Đồng bộ nền ngoài `sync/` còn có `PositionSyncWorker` (WorkManager) được lên lịch từ Application ([LiseurApplication.kt:72-76](../../../app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt#L72-L76)).

## Quy ước riêng

- **Không** nhánh theo `ServerKind` ở nơi gọi: thêm server mới = thêm impl + một dòng trong map của router.
- Rekey tài khoản và dọn theo tài khoản nằm ở `RemoteAccountRepository`; thêm bảng theo peer-key phải nối cả hai đường đó.
- Request chú thích lưu đúng bytes trước khi gửi và replay đúng bytes; upload cục bộ nhận định danh server mà không viết lại `books.url`.
- Mạng chặn gọi chạy trên `Dispatchers.IO` trong client chặn (blocking client), không rò rỉ coroutine xuống tầng giao thức.

## Khi nào cần đụng module này

- Thêm loại server mới: thêm `ServerKind`, impl theo thư mục con mới, rồi đăng ký một dòng vào từng map
  của `RemoteRouter`; các kind hiện có liệt kê ở [ServerKind.kt:60-90](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/ServerKind.kt#L60-L90).
- Thêm hành động xoá/tải lên cho một kind: thêm entry vào map tương ứng — vắng mặt nghĩa là UI không cung cấp
  ([RemoteRouter.kt:21-31](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L21-L31)).
- Sửa thứ tự/độ chờ đồng bộ: `PositionSyncCoordinator` — giữ nguyên tắc không báo xong giả khi một lượt cũ join vào.
- Sửa đăng nhập/account: `RemoteAccountRepository` và các dao peer trong `data/db/` ở domain-data.

- Sửa tải sách hàng loạt/downloader nền: đi qua repository tải trong `data/` và thông báo tiến độ dùng chung,
  không tự mở connection thứ hai ngoài router.
- Sửa live-changes (push từ server): thêm kind vào map `live` của router thì coordinator mới nhận được.

## Module liên quan

- [domain-data.md](domain-data.md), [app-shell.md](app-shell.md), [flavors.md](flavors.md)
