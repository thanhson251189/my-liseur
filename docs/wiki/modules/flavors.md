# Flavor play/foss và báo cáo

Implementation riêng theo flavor build: bản Play có Gemini, ML Kit, PostHog, Google Drive và Hardcover; bản foss (F-Droid/GitHub) thay bằng stub/no-op để không chứa code độc quyền. Interface dùng chung nằm ở `providers/` và `insights/` của source chính.

## File chính

- [app/build.gradle.kts:153-165](../../../app/build.gradle.kts#L153-L165) — hai flavor foss/play trên một dimension; play gắn token PostHog và proguard riêng.
- [app/build.gradle.kts:254-255](../../../app/build.gradle.kts#L254-L255) — PostHog là `playImplementation`, không vào được bản foss.
- [app/build.gradle.kts:304-312](../../../app/build.gradle.kts#L304-L312) — ML Kit dịch và Play Services Auth cho Drive cũng chỉ `playImplementation`.
- [LibrarySyncBackendFactory.kt:12-23](../../../app/src/play/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L12-L23) — Play đăng ký Drive làm backend đồng bộ thư viện; bản foss cùng họ tên trả `LibrarySyncBackend.None` ([LibrarySyncBackendFactory.kt:10-20](../../../app/src/foss/kotlin/com/chmouel/liseur/providers/LibrarySyncBackendFactory.kt#L10-L20)).
- [UsageReporting.kt:67-80](../../../app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L67-L80) — interface báo cáo dùng chung với allowlist sự kiện cố định ([UsageReporting.kt:5-14](../../../app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L5-L14)).

## Ranh giới và luồng

- Code gọi Gemini/ML Kit chỉ nằm trong `app/src/play/` (+ `testPlay/`); bản foss có cùng họ tên class dạng stub (`providers/`, `insights/`, `translate/`, `tts/`) để source chính không nhánh theo flavor.
- Đọc to/dịch/companion ở chế độ trên máy (gồm MoxhiMT, QT và OPUS-MT đăng ký ở cả hai [TranslateFeatureFactory.kt (foss):24-31](../../../app/src/foss/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L24-L31) và [TranslateFeatureFactory.kt (play):25-34](../../../app/src/play/kotlin/com/chmouel/liseur/translate/TranslateFeatureFactory.kt#L25-L34)) hoặc server người dùng tự kê có ở cả hai flavor; Gemini và ML Kit (kèm tùy chọn fork mặc định tắt tại [MlKitTranslationService.kt:81-92](../../../app/src/play/kotlin/com/chmouel/liseur/translate/MlKitTranslationService.kt#L81-L92), [MlKitForkSettingsRows.kt:59-107](../../../app/src/play/kotlin/com/chmouel/liseur/mymlkit/MlKitForkSettingsRows.kt#L59-L107)) chỉ có ở Play ([DEVELOPER.md:23-31](../../../DEVELOPER.md#L23-L31)).
- Service accounts (`ServerConnections`, `ServicePicker`) ở source chính giữ danh sách server/key dùng chung; impl từng flavor quyết định dịch vụ nào xuất hiện trong picker.
- Báo cáo: Play bật theo mặc định và tôn trọng opt-out trong Settings ([DEVELOPER.md:20-22](../../../DEVELOPER.md#L20-L22)); foss/GitHub không gửi usage report.

## Quy ước riêng

- Thêm dependency độc quyền: khai `playImplementation`, đặt impl trong `app/src/play/`, tạo stub cùng tên ở `app/src/foss/`, và cập nhật `docs/PRIVACY.md` nếu mở rộng dữ liệu gửi đi.
- Test theo flavor nằm ở `app/src/testPlay/` và `app/src/testFoss/` tương ứng; test chung ở `app/src/test/`.
- `app/src/dev/res/` chỉ chứa tài nguyên bản dev cài song song ([app/build.gradle.kts:149-151](../../../app/build.gradle.kts#L149-L151)), không phải flavor thứ ba.

## Khi nào cần đụng module này

- Thêm dịch vụ chỉ-có-ở-Play: impl trong `app/src/play/`, stub cùng tên ở `app/src/foss/`,
  dependency khai `playImplementation` như ML Kit/Drive ([app/build.gradle.kts:304-312](../../../app/build.gradle.kts#L304-L312)).
- Thêm sự kiện báo cáo mới: thêm vào enum allowlist cố định ([UsageReporting.kt:5-56](../../../app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L5-L56))
  rồi mới gọi `capture`; ngoài allowlist sẽ bị loại trước khi vào hàng đợi ([UsageReporting.kt:71-76](../../../app/src/main/kotlin/com/chmouel/liseur/insights/UsageReporting.kt#L71-L76)).
- Đổi backend đồng bộ ngoài: sửa factory của đúng flavor; foss luôn trả `None`.
- Test riêng flavor: đặt vào `testPlay/` hoặc `testFoss/`, test dùng chung ở `app/src/test/`.

- Đổi token/khoá phát hành: chỉ khai ở play; token trống trong debug là chủ ý để máy dev không gửi báo cáo thật.
- Kiểm tra foss không rò code độc quyền: grep họ tên class Gemini/ML Kit trong `app/src/foss` phải ra stub,
  và bản foss build độc lập vẫn xanh.

## Module liên quan

- [app-shell.md](app-shell.md), [data-remote-sync.md](data-remote-sync.md), [translate.md](translate.md), [read-aloud.md](read-aloud.md), [companion.md](companion.md)
