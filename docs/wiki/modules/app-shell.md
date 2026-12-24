# Vỏ ứng dụng và UI chính

Điểm vào Android, composition root thủ công (`AppContainer`) và vỏ UI Compose: thư viện, cài đặt, thống kê, widget, điều hướng tab/route.

## File chính

- [LiseurApplication.kt:29-50](../../../app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt#L29-L50) — `Application` tạo `AppContainer`, lên lịch sync khi vào foreground và dựng Coil loader ký cover.
- [MainActivity.kt:204-259](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L204-L259) — activity chính: splash chờ quyết định resume, edge-to-edge, theme/e-ink, `LiseurApp`.
- [AppContainer.kt:136-142](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L136-L142) — composition root: mọi dependency dùng chung nằm tại đây, truy cập qua `Context.container`.
- [AppContainer.kt:186-190](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L186-L190) — Room `liseur.db` với toàn bộ migration, và `PublicationOpener` ở [AppContainer.kt:170-179](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L170-L179).
- [Routes.kt:9-17](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L9-L17) — route của main activity là sealed interface trên back stack; danh sách đầy đủ tới [Routes.kt:50-54](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L50-L54).

## Ranh giới và luồng

- `MainActivity` chỉ quyết định resume-lần-mở-cuối và đặt content; màn hình thật nằm trong `ui/library`, `ui/settings`, `ui/stats`, còn reader là activity riêng ([MainActivity.kt:321-348](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L321-L348)).
- `AppContainer` nối mọi module: database, remote account/router, sync coordinator, companion store, saved translations, vocabulary, flavor feature đều khởi tạo lazy tại đây ([AppContainer.kt:554-567](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L554-L567)).
- Điều hướng hai chế độ: pager một pane và list-detail hai pane cho màn hình rộng đều từ cùng back stack ([MainActivity.kt:428-436](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L428-L436)).
- **Không** đặt logic provider/sync trong UI: UI gọi qua container (`remoteAccount`, `positionSync`, `librarySync`) và ViewModel tương ứng.
- Hook fork tại vỏ: tự cập nhật được gọi ngay trong content của `MainActivity` ([MainActivity.kt:268-272](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L268-L272)) và route fork (TextFix/WebNovel/MyImport) khai trong [Routes.kt:44-49](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L44-L49).

## Quy ước riêng

- Định danh fork nằm ở build config, không phải namespace: `applicationId = "com.chmouel.liseur.fork"` ([app/build.gradle.kts:63-71](../../../app/build.gradle.kts#L63-L71)); namespace Kotlin giữ nguyên `com.chmouel.liseur` ([app/build.gradle.kts:57-61](../../../app/build.gradle.kts#L57-L61)).
- Hàng nút phân đoạn dùng `SegmentedChoiceRow`/`Segment` để nhãn dài không làm nút lệch (quy tắc repo trong `AGENTS.md`).
- Widget/glance nằm trong `ui/widget/`, e-ink policy tập trung trong `ui/eink/` và `ui/theme/` — sửa theme phải qua đường này, không rải màu trực tiếp.

## Khi nào cần đụng module này

- Thêm màn hình chính: thêm route vào sealed `Route` ([Routes.kt:17-24](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L17-L24))
  rồi nối vào `entryProvider` của `NavDisplay` trong `LiseurApp`; back stack gốc là
  `Route.Library` ([MainActivity.kt:366-371](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L366-L371)).
- Thêm dependency dùng chung: khai singleton/lazy trong `AppContainer`, đừng khởi tạo rải rác trong composable.
- Đổi cách chọn impl theo server: sửa map trong `RemoteRouter` ở container ([AppContainer.kt:1005-1011](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1005-L1011)),
  không sửa UI.
- Đổi theme/e-ink: vào `ui/theme/` và `ui/eink/`; `MainActivity` chỉ truyền trạng thái xuống.
- Đổi resume khi mở app: logic nằm ở `resumeLastBook`, có rào chống crash-loop khi có crash report chờ xử lý
  ([MainActivity.kt:321-340](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L321-L340)).

## Module liên quan

- [reader.md](reader.md), [domain-data.md](domain-data.md), [data-remote-sync.md](data-remote-sync.md), [flavors.md](flavors.md)
