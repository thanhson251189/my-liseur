# Domain và dữ liệu cục bộ

Logic nghiệp vụ thuần cho trạng thái đọc/thư viện và tầng lưu trên máy: Room (`liseur.db`), DataStore settings, thư viện cục bộ từ thư mục SAF/file lẻ, backup và quotes trang chủ.

## File chính

- [ReadingStateMerge.kt:229-246](../../../app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L229-L246) — `reconcileReadingState`: luật hợp nhất vị trí/trạng thái duy nhất của app, trả `SyncDecision` (InSync/Pull/Push/AdoptStatus).
- [ReadingStateMerge.kt:3-10](../../../app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L3-L10) — `ReadingStatus` và cách phiên dịch sang wire Kobo; ngưỡng `FINISHED_PROGRESSION` dùng chung để không lệch định nghĩa "đã đọc xong".
- [LiseurDatabase.kt:70-81](../../../app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L70-L81) — Room database version 93, export schema, auto/manual migration; schema JSON xuất vào `app/schemas/`.
- [SampleCatalog.kt:31](../../../app/src/main/kotlin/com/chmouel/liseur/data/library/SampleCatalog.kt#L31) — danh mục sách điện tử/sách nói mẫu đa ngôn ngữ (thay thế `SampleBooks.kt` đã xoá ở `v0.40.0`).
- [LocalLibraryRepository.kt:75-92](../../../app/src/main/kotlin/com/chmouel/liseur/data/library/LocalLibraryRepository.kt#L75-L92) — lập chỉ mục EPUB từ folder SAF đệ quy và file mở lẻ bằng `PublicationOpener`.

## Ranh giới và luồng

- `domain/` chủ yếu thuần và test JVM được, nhưng một số file thao tác trực tiếp entity `data.db` (Book, BookAnnotation...) nên domain-data được xem là một module nền chung, không phải tầng sạch tuyệt đối.
- Mọi đường hợp nhất vị trí/trạng thái đều phải qua `ReadingStateMerge`: `updated_at` (máy này ghi) tách khỏi `read_at` (lúc đọc) — bất biến ghi trong `AGENTS.md` gốc repo.
- Thư viện cục bộ là nguồn của shelf: scan folder và mở file lẻ đều qua `importLock` chống trùng ([LocalLibraryRepository.kt:94-103](../../../app/src/main/kotlin/com/chmouel/liseur/data/library/LocalLibraryRepository.kt#L94-L103)).
- Settings gồm app settings, reader prefs và pace đọc, đều DataStore qua repository trong `data/settings/`; backup cài đặt đóng gói các repository này ([AppContainer.kt:642](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L642)).
- Mặc định riêng của fork trong `AppSettings.kt`: tắt phím âm lượng chuyển trang (`VolumeKeyMode.Default = OFF` ở [AppSettings.kt:113](../../../app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L113)) và bật chế độ đọc cuộn dọc (`scrollMode = true` ở [AppSettings.kt:420](../../../app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L420), fallback [AppSettings.kt:758](../../../app/src/main/kotlin/com/chmouel/liseur/data/settings/AppSettings.kt#L758)).

## Quy ước riêng

- Thêm cột/entity: tăng version, viết migration, giữ `exportSchema = true` và commit schema JSON; test migration replay mọi schema cũ.
- Bảng theo peer/account (sync, vocabulary, translation) phải được rekey khi đổi account và dọn khi xoá sách — xem `RemoteAccountRepository`/`BookRemoval` ở [data-remote-sync.md](data-remote-sync.md).
- DB phụ (companion, dịch trang, quotes) tách riêng khỏi `liseur.db` để backup/sweep độc lập; vocabulary ngược lại nằm chính trong DB chính.

## Khi nào cần đụng module này

- Thêm entity/cột DB: khai entity, tăng version và migration trong `LiseurDatabase`
  ([LiseurDatabase.kt:17-79](../../../app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L17-L79)),
  commit schema JSON mới vào `app/schemas/`.
- Sửa luật hợp nhất vị trí: chỉ sửa trong `ReadingStateMerge` và chạy test của nó; mọi provider thi hành theo `SyncDecision`.
- Đổi cách quét thư mục/mở file: `LocalLibraryRepository` với khoá chống trùng import.
- Thêm cài đặt mới: để trong repository settings tương ứng ở `data/settings/` và nối vào backup khi cần khôi phục.

- Sửa xoá sách/account: nối vào `BookRemoval` và đường rekey, gồm cả bảng theo peer mà module mới thêm vào.
- Đổi export/backup: các repository backup nằm trong `data/library/`; định dạng file phải đọc lại được bởi bản cũ hơn.

- Đổi quotes trang chủ: thuộc `data/quotes/` của module này, không đẩy vào UI trang chủ.

## Module liên quan

- [data-remote-sync.md](data-remote-sync.md), [reader.md](reader.md), [vocabulary.md](vocabulary.md)
