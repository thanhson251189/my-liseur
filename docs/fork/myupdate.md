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
