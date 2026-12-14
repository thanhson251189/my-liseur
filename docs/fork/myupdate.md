# myupdate — tự cập nhật từ GitHub Release của fork — đã nối, chưa kiểm tra trên máy thật

## Mục đích

Fork phát hành trên GitHub Release của chính fork
(`thanhson251189/my-liseur`), không qua F-Droid/Google Play. Tính năng này
giúp máy đang cài bản fork tự biết có bản mới và cập nhật đè lên được,
thay vì phải tự vào GitHub tải APK bằng tay.

## Cách chạy

```
mở app → MainActivity (Fork hook) → MyUpdateController.onAppStart()
  cổng: bản release của fork (đúng applicationId, không phải DEBUG)
        + công tắc tự kiểm tra đang bật + chưa kiểm tra trong 24h gần nhất
  → GET api.github.com/repos/thanhson251189/my-liseur/releases/latest
  → phân tích tag (vX.Y.Z-fork.N) và so với (versionName + FORK_BUILD)
  → không mới hơn: im lặng
  → mới hơn và chưa từng bấm "Để sau" cho tag đó: hiện hộp thoại
hộp thoại → [Tải và cài đặt] → tải đúng APK theo flavor
  (app-foss-release.apk / app-play-release.apk) vào cache/myupdate/
  → đối chiếu kích thước + SHA-256 (digest của GitHub) → mở trình cài đặt
  → thiếu quyền cài từ nguồn này: mở trang quyền của Android trước
hộp thoại → [Mở GitHub Release]: đường tay dự phòng trên trình duyệt
Cài đặt → Giới thiệu → "Cập nhật ứng dụng": kiểm tra ngay bằng tay
```

- Chỉ bản release thật của fork chạy tính năng: build debug và build
  `.dev` (cài song song) bị bỏ qua cả tự động lẫn tay, vì APK release
  không cài đè lên chúng được (khác chữ ký) mà hiện hộp thoại gây rối.
- Bản trên CH Play / bản F-Droid chính thức không có code này và ký bằng
  khóa khác, nên không có chuyện tự cập nhật "lẫn" sang fork hay ngược
  lại: Android chặn cài đè khi khác chữ ký ở cả hai chiều.
- Tắt công tắc "Tự kiểm tra mỗi ngày" trong hộp thoại thì app không còn
  tự gọi GitHub nữa; kiểm tra tay vẫn còn.

## File mới

- `app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt` —
  logic thuần: phân tích tag `v0.37.0-fork.2` / `v0.38.0`, so thứ tự
  phiên bản, chọn APK theo flavor, phân tích JSON của GitHub.
- `.../myupdate/MyUpdateController.kt` — kiểm tra/tải/xác minh/cài,
  trạng thái hộp thoại, cổng 24h, tag đã "Để sau".
- `.../myupdate/MyUpdatePreferences.kt` — SharedPreferences riêng
  `myupdate`: công tắc tự kiểm tra, mốc kiểm tra cuối, tag đã bỏ qua.
- `.../myupdate/MyUpdateUi.kt` — hàng trong Cài đặt và hộp thoại.
- `app/src/main/res/xml/myupdate_paths.xml` — đường cache cho FileProvider.
- `app/src/test/kotlin/com/chmouel/liseur/myupdate/MyForkVersionTest.kt`,
  `MyReleaseParserTest.kt` — test logic thuần.

## Chỗ nối trong code gốc

Trùng bảng "Bảng chỗ nối" trong `MY_CHANGES.md` (mục myupdate): 1 dòng
`buildConfigField` trong `app/build.gradle.kts`, quyền + provider trong
`AndroidManifest.xml`, 2 import + 3 dòng trong `MainActivity.kt`, 1 import
+ hàng cập nhật trong `SettingsScreen.kt`, chuỗi `myupdate_*` trong 10
file `strings.xml`, một mục trong `docs/PRIVACY.md`.

## Đã kiểm tra

- `./gradlew testPlayDebugUnitTest testFossDebugUnitTest --tests "com.chmouel.liseur.myupdate.*"`
  — 16 test pass ở cả hai flavor (so thứ tự fork.1 < fork.2, upstream mới
  thắng mọi số fork, không tự đề nghị chính tag của mình, chọn đúng APK
  theo flavor, JSON draft/prerelease/tag hỏng bị bỏ qua).
- Suite play đầy đủ trên máy này có sẵn 224 test fail ở HEAD sạch (đã chạy
  đối chiếu trong worktree riêng ở `f6489bb1`: `MigrationTest`,
  `AppSettingsRepositoryTest`, `SegmentedChoiceRowTest` fail y hệt do
  đường dẫn Windows) — không liên quan thay đổi này.
- `./gradlew lintPlayDebug lintFossDebug assemblePlayRelease assembleFossRelease`
  — lint đạt cả hai flavor, build release đạt cả hai APK. Lần đầu R8 của
  bản play tràn heap daemon 3 GiB mặc định trên máy này; tăng tạm lên
  6 GiB cho lần build rồi khôi phục `gradle.properties` nguyên trạng.
- `apksigner verify --print-certs` trên cả hai APK vừa build: verified
  v2+v3, 1 signer `CN=Liseur Fork`, SHA-256
  `1bfa1949b165aae6857c2813c0cfc753002136a10e65c6a563f9ce64fc4f4baa` —
  trùng vân tay quy tắc 10 trong `MY_CHANGES.md`.
- Chưa kiểm tra trên máy thật/emulator: luồng tải APK trên điện thoại,
  quyền cài đặt và cài đè fork.1 — cần làm trước khi phát hành fork.2.
- **Vá chuỗi bug 12/2026**: xem chi tiết lỗi, nguyên nhân và cách sửa ở mục **Bug đã phát hiện và cách sửa** bên dưới.

## Cách gỡ bỏ

Xóa package `myupdate/`, `res/xml/myupdate_paths.xml`, các test
`myupdate/`; xóa các chỗ nối Fork hook ở bảng trên (giữ nguyên phần
`textfix`); xóa các dòng `myupdate_*` trong 10 file strings và mục
"App updates from GitHub" trong `docs/PRIVACY.md`. Xong là app như bản gốc.

## Lưu ý

- Quyền `REQUEST_INSTALL_PACKAGES` sẽ bị Google Play cấm nếu bản play của
  fork từng được gửi lên Play: khi đó phải bỏ quyền này và chỉ giữ đường
  mở trang GitHub Release. Fork hiện không gửi Play/F-Droid (xem
  `MY_CHANGES.md`, mục Phát hành fork).
- GitHub API không đăng nhập giới hạn 60 request/giờ/IP: kiểm tra tối đa
  1 lần/ngày theo mặc định là dư sức; bấm tay liên tục cũng chỉ tốn vài
  request.
- Tên APK trong release PHẢI giữ `app-foss-release.apk` /
  `app-play-release.apk`: updater tìm đúng hai tên này, không có đường
  lùi sang APK flavor kia (cài nhầm flavor sẽ âm thầm thêm/bỏ tính năng
  riêng của flavor).
- Mỗi lần phát hành fork phải tăng `versionCode` + `FORK_BUILD` thêm 1
  (quy tắc 10): quên tăng `FORK_BUILD` thì bản vừa phát sẽ tự đề nghị
  chính nó với người dùng.

## Bug đã phát hiện và cách sửa (12/2026)

| Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
|---|---|---|
| Bấm Hủy khi đang tải APK lại hiện báo lỗi mạng đỏ | `downloadCall.cancel()` làm `input.read` ném `IOException` bị bắt thành `Failed(DOWNLOAD)` | Thêm cờ `userCancelled` để quay về `Available` thay vì `Failed` (`MyUpdateController.kt`) |
| Bấm lại hàng Cập nhật khi đang tải ngầm/kiểm tra gây chạy chồng chéo | `checkNow()` không kiểm tra trạng thái đang chạy và subtitle không hiện tiến độ | Giữ nguyên tác vụ đang chạy khi ở `Checking`/`Downloading`/`ReadyToInstall`, quản lý `checkJob`, hiện subtitle cho `Downloading`/`ReadyToInstall`, clamp `%` và bắt `Exception` tổng quát trong `download()` (`MyUpdateController.kt`, `MyUpdateUi.kt`) |
| APK cũ (~160–220 MB) đọng trong cache; mất cache thì bấm Cài đặt đứng im; máy thiếu trình duyệt bị crash | Không dọn APK ở lần mở sau, `if (!file.isFile) return` im lặng, `startActivity` không bọc lỗi | Dọn file cũ trong `onAppStart()` khi `Idle`; nếu mất file chuyển về `Available`/`Failed` để tải lại; bọc mọi `startActivity` bằng `runCatching` (`MyUpdateController.kt`) |
| Đường kẻ đôi thừa trên màn Cài đặt ở bản `debug`/`dev` | `SettingsScreen` vẽ 2 `RowDivider()` kẹp `MyUpdateSettingsRow()` dù hàng này ẩn | Chuyển `RowDivider()` vào trong `MyUpdateSettingsRow()` sau `if (!controller.enabled) return` (`MyUpdateUi.kt`, `SettingsScreen.kt`) |

## Bất biến cần giữ (tránh lặp lỗi)

- Đặt cờ hủy chủ động (`userCancelled`) trước khi hủy OkHttp `Call` để `IOException` do đóng socket không bị báo thành lỗi mạng đỏ.
- `checkNow()` không ghi đè trạng thái khi đang `Checking`, `Downloading` hoặc `ReadyToInstall`; chỉ mở lại hộp thoại.
- Dọn `cache/myupdate/liseur-update.apk` khi mở app ở trạng thái `Idle` để không đọng file APK ~160–220 MB.
- Kiểm tra lại `file.isFile` trước khi cài (phòng Android tự dọn `cacheDir`) và luôn bọc `startActivity` trong `runCatching`.
- `MyUpdateSettingsRow` tự vẽ `RowDivider()` sau chốt `if (!enabled) return` để bản debug/dev không bị đường kẻ đôi.
