# Vỏ ứng dụng và UI chính

Điểm vào Android, composition root thủ công (`AppContainer`) và vỏ UI Compose: thư viện, cài đặt, thống kê, widget, điều hướng tab/route.

## File chính

- [LiseurApplication.kt:29-50](../../../app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt#L29-L50) — `Application` tạo `AppContainer`, lên lịch sync khi vào foreground và dựng Coil loader ký cover.
- [MainActivity.kt:207-263](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L207-L263) — activity chính: splash chờ quyết định resume, edge-to-edge, theme/e-ink, `LiseurApp`.
- [AppContainer.kt:152-158](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L152-L158) — composition root: mọi dependency dùng chung nằm tại đây, truy cập qua `Context.container`.
- [AppContainer.kt:186-190](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L186-L190) — Room `liseur.db` với toàn bộ migration, và `PublicationOpener` ở [AppContainer.kt:170-179](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L170-L179).
- [Routes.kt:9-17](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L9-L17) — route của main activity là sealed interface trên back stack; danh sách đầy đủ tới [Routes.kt:50-54](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L50-L54).

## Ranh giới và luồng

- [SampleSheet.kt:68](../../../app/src/main/kotlin/com/chmouel/liseur/ui/library/SampleSheet.kt#L68) — sheet chọn sách điện tử/sách nói mẫu đa ngôn ngữ (từ menu `+` thư viện và màn chào mừng).
- `MainActivity` chỉ quyết định resume-lần-mở-cuối và đặt content; màn hình thật nằm trong `ui/library`, `ui/settings`, `ui/stats`, còn reader là activity riêng ([MainActivity.kt:324-348](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L324-L348)).
- `AppContainer` nối mọi module: database, remote account/router, sync coordinator, companion store, saved translations, vocabulary, flavor feature đều khởi tạo lazy tại đây; `onBooksForgotten` dừng phiên nghe đang phát trước khi dọn theo thứ tự (`readingPositions.inOrder`) và dọn luôn hook fork ([AppContainer.kt:241-285](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L241-L285)).
- Nút **Nghe** trên thẻ đầu trang Home dùng `onListen` từ `MainActivity` để mở thẳng audiobook/phiên nghe gần nhất ([MainActivity.kt:2026](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L2026)).
- Hook fork tại vỏ: tự cập nhật được gọi ngay trong content của `MainActivity` ([MainActivity.kt:271-275](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L271-L275)) và route fork (TextFix/WebNovel/MyImport) khai trong [Routes.kt:44-49](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L44-L49).

## Quy ước riêng

- Định danh fork nằm ở build config, không phải namespace: `applicationId = "com.chmouel.liseur.fork"` ([app/build.gradle.kts:63-71](../../../app/build.gradle.kts#L63-L71)); namespace Kotlin giữ nguyên `com.chmouel.liseur` ([app/build.gradle.kts:57-61](../../../app/build.gradle.kts#L57-L61)).
- Hàng nút phân đoạn dùng `SegmentedChoiceRow`/`Segment` để nhãn dài không làm nút lệch (quy tắc repo trong `AGENTS.md`).
- Widget/glance nằm trong `ui/widget/`, e-ink policy tập trung trong `ui/eink/` và `ui/theme/` — sửa theme phải qua đường này, không rải màu trực tiếp.

## Khi nào cần đụng module này

- Thêm màn hình chính: thêm route vào sealed `Route` ([Routes.kt:17-24](../../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L17-L24))
  rồi nối vào `entryProvider` của `NavDisplay` trong `LiseurApp`; back stack gốc là
  `Route.Library` ([MainActivity.kt:373](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L373)).
- Thêm dependency dùng chung: khai singleton/lazy trong `AppContainer`, đừng khởi tạo rải rác trong composable.
- Đổi cách chọn impl theo server: sửa map trong `RemoteRouter` ở container ([AppContainer.kt:1058](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1058)),
  không sửa UI.
- Đổi theme/e-ink: vào `ui/theme/` và `ui/eink/`; `MainActivity` chỉ truyền trạng thái xuống.
- Đổi resume khi mở app: logic nằm ở `resumeLastBook`, có rào chống crash-loop khi có crash report chờ xử lý
  ([MainActivity.kt:324](../../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L324)).

## Module liên quan

- [reader.md](reader.md), [domain-data.md](domain-data.md), [data-remote-sync.md](data-remote-sync.md), [flavors.md](flavors.md)
