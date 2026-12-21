# myupdate — tự cập nhật từ GitHub Release của fork — đã nối, chưa kiểm tra trên máy thật

> **20/12/2026**: `MyForkVersion.kt` (gồm `MyReleaseAsset`, `MyRelease`, `MyReleaseParser`) và test `MyForkVersionTest`/`MyReleaseParserTest` đã chuyển sang module `:fork-core` (`docs/fork/fork-core.md`); `MyUpdateController`, `MyUpdatePreferences`, `MyUpdateUi` vẫn ở `:app`. Test engine: `./gradlew :fork-core:testDebugUnitTest --tests "com.chmouel.liseur.myupdate.*"`; phần `shouldAutoCheck` tách riêng ở `:app` (`MyUpdateAutoCheckTest.kt`).

## Mục đích

Fork phát hành trên GitHub Release của chính fork
(`thanhson251189/my-liseur`), không qua F-Droid/Google Play. Tính năng này
giúp máy đang cài bản fork tự biết có bản mới và cập nhật đè lên được,
thay vì phải tự vào GitHub tải APK bằng tay.

## Cách chạy

```
mở app → MainActivity (Fork hook) → MyUpdateController.onAppStart() / onAppResume()
  cổng: bản release của fork (đúng `applicationId` = `com.chmouel.liseur.fork`, không phải DEBUG)
        + chế độ kiểm tra: Khi mở app (mặc định, cooldown 60s khi resume) / Mỗi ngày / Tắt
  → GET api.github.com/repos/thanhson251189/my-liseur/releases/latest
  → phân tích tag (vX.Y.Z-fork.N) và so với (versionName + FORK_BUILD)
  → không mới hơn: im lặng
  → mới hơn: kiểm tra tự động chỉ cập nhật trạng thái ở hàng "Cập nhật ứng dụng"
    (không tự mở hộp thoại); người dùng chạm hàng mới mở hộp thoại và kiểm tra tay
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
- Chuyển chế độ **Tự động kiểm tra** sang **Mỗi ngày** hoặc **Tắt** trong hộp thoại
  để giảm tần suất hoặc tắt tự kiểm tra; kiểm tra tay vẫn luôn còn trong Cài đặt.

## File mới

- `app/src/main/kotlin/com/chmouel/liseur/myupdate/MyForkVersion.kt` —
  logic thuần: phân tích tag `v0.37.0-fork.2` / `v0.38.0`, so thứ tự
  phiên bản, chọn APK theo flavor, phân tích JSON của GitHub.
- `.../myupdate/MyUpdateController.kt` — kiểm tra/tải/xác minh/cài,
  trạng thái hộp thoại, cổng 24h; kiểm tra tự động giữ im lặng, chỉ kiểm tra tay mới mở hộp thoại.
- `.../myupdate/MyUpdatePreferences.kt` — SharedPreferences riêng
  `myupdate`: chế độ kiểm tra (`MyUpdateCheckMode`: `OFF`/`DAILY`/`ON_LAUNCH`, migrate từ `auto_check` cũ), mốc kiểm tra cuối,
  `pendingTag` / `pendingSha256` / `awaitingInstallPermission` (giữ APK đã xác minh qua bước xin quyền).
- `.../myupdate/MyUpdateUi.kt` — hàng trong Cài đặt và hộp thoại.
- `app/src/main/res/xml/myupdate_paths.xml` — đường cache cho FileProvider.
- `app/src/test/kotlin/com/chmouel/liseur/myupdate/MyForkVersionTest.kt`,
  `MyReleaseParserTest.kt` — test logic thuần.

## Chỗ nối trong code gốc

Trùng bảng "Bảng chỗ nối" trong `MY_CHANGES.md` (mục myupdate): 1 dòng
`buildConfigField` trong `app/build.gradle.kts`, quyền + provider trong
`AndroidManifest.xml`, 2 import + 3 dòng trong `MainActivity.kt`, 1 import
+ hàng cập nhật trong `SettingsScreen.kt`, chuỗi `myupdate_*` trong 10
file `strings.xml` (33 chuỗi), một mục trong `docs/PRIVACY.md`.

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
- **Vá chuỗi bug & UX đợt `v0.38.0-fork.2` (14/12/2026)**:
  `testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `com.chmouel.liseur.myupdate.*` pass 100%, `lintPlayDebug` 0 lỗi, build & xác minh chữ ký release Play + FOSS (`v0.38.0-fork.2` và `v0.38.0-fork.3`); chi tiết ở bảng **Bug đã phát hiện và cách sửa** bên dưới.
- **Bổ sung 3 chế độ tự kiểm tra (`v0.38.0-fork.4`, 15/12/2026 — `OFF` / `DAILY` / `ON_LAUNCH`)**:
  `testPlayDebugUnitTest` + `testFossDebugUnitTest` cho `com.chmouel.liseur.myupdate.*` pass 100%, `lintPlayDebug`, `lintFossDebug`, `assemblePlayRelease` (`232.8 MB`) + `assembleFossRelease` (`171.6 MB`) + `apksigner` khớp chữ ký fork trong đợt phát hành `v0.38.0-fork.4`.
- **Gia cố đợt `v0.38.0-fork.5` (15/12/2026)**: hủy HTTP `Call` khi đóng/hủy kiểm tra cập nhật, tắt `.followSslRedirects(false)`, sửa race `@Volatile` + `CoroutineStart.LAZY` và xóa chuỗi thừa `myupdate_auto_check_detail`; pass `testPlayDebugUnitTest` + `testFossDebugUnitTest`, `lintPlayDebug` + `lintFossDebug`, `assemblePlayRelease` (`232.8 MB`) + `assembleFossRelease` (`171.6 MB`) + `apksigner`.

## Cách gỡ bỏ

Xóa package `myupdate/`, `res/xml/myupdate_paths.xml`, các test
`myupdate/`; xóa các chỗ nối Fork hook ở bảng trên (giữ nguyên phần
`textfix`); xóa các dòng `myupdate_*` trong 10 file strings và mục
"App updates from GitHub" trong `docs/PRIVACY.md`. Xong là app như bản gốc.

## Lưu ý

- Quyền `REQUEST_INSTALL_PACKAGES` sẽ bị Google Play cấm nếu bản play của
  fork từng được gửi lên Play: khi đó phải bỏ quyền này và chỉ giữ đường
  mở trang GitHub Release. Fork hiện không gửi Play/F-Droid (xem
  `docs/fork/releases.md`).
- GitHub API không đăng nhập giới hạn 60 request/giờ/IP: mặc định mới là **Khi mở app** (`ON_LAUNCH`, kèm thời gian chờ `60s` giữa các lần quay lại từ nền) vẫn nằm xa dưới mức giới hạn này; người dùng có thể đổi về **Mỗi ngày** hoặc **Tắt** trong hộp thoại cập nhật.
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
| Mất APK vừa tải sau khi xin quyền `REQUEST_INSTALL_PACKAGES`; giữ trạng thái hỏng nếu `onAppStart()` xóa nhầm | `onAppStart()` xóa cache mọi lần mở nếu không lưu `pendingTag`/`pendingSha256`; lỗi cài đặt dùng chung `FailureKind.DOWNLOAD` | Lưu `pendingTag`, `pendingSha256`, `awaitingInstallPermission` trong `MyUpdatePreferences`; khôi phục `ReadyToInstall` và mở lại dialog sau khi cấp quyền; tách `FailureKind.INSTALL` + `myupdate_error_install` (`MyUpdateController.kt`, `MyUpdatePreferences.kt`, `MyUpdateUi.kt`) |
| Lỗ hổng phân tích URL/digest/tag & clock rollback | `toInt()` không guard, không khóa HTTPS-only, `"digest": null` hóa literal `"null"`, digest không phải SHA-256 64-hex bị bỏ qua, đồng hồ lùi giờ qua mốc 24h | Dùng `toIntOrNull()`, khóa `https://` cho `browser_download_url`/`html_url`, đọc `optString`/`isNull`, gắn `"invalid:..."` cho digest sai định dạng để fail xác minh, kiểm tra `elapsed in 0L until DAY_MS`, báo JSON hỏng là `Failed(CHECK)` thay vì `UpToDate`, ghi file `.part` theo job + đổi tên nguyên tử và guard `checkJob`/`downloadJob` (`MyForkVersion.kt`, `MyUpdateController.kt`) |
| Hộp thoại thiếu ghi chú phát hành & nút đóng chưa đúng ngữ cảnh | Chỉ hiện tiêu đề tag, `dismiss()` xóa mất `Available`, Switch chỉ bấm ở nút tròn | Thêm `body` cuộn được, định dạng dung lượng theo `LocalLocale` (`%.1f` khi `< 10 MB`), giữ `Available`/`ReadyToInstall` khi `dismiss()`, toàn hàng `toggleable` cho Auto-check, nhãn `Cancel`/`Close`/`Later` theo trạng thái (`MyForkVersion.kt`, `MyUpdateController.kt`, `MyUpdateUi.kt`) |
| `dismiss()` khi đang kiểm tra vẫn để HTTP call chạy nền; OkHttp mặc định cho phép redirect HTTPS → HTTP; race gán `checkJob`/`downloadJob` (`v0.38.0-fork.5`) | `fetchLatestRelease()` không gắn `invokeOnCompletion { call.cancel() }`; `OkHttpClient` thiếu `.followSslRedirects(false)`; `launch` chạy `Dispatchers.IO` trước khi gán job | Hủy `Call` qua `invokeOnCompletion`, clear `checkJob = null` trước `cancel()`, đặt `.followSslRedirects(false)`, dùng `@Volatile` + `CoroutineStart.LAZY`, xóa chuỗi chết `myupdate_auto_check_detail` (`MyUpdateController.kt`, 10 `strings.xml`) |

## Cập nhật UX (18/12/2026)

- Bỏ tự động mở hộp thoại từ `runCheck(manual = false)` và bỏ tag "Để sau" không còn dùng (`MyUpdatePreferences`); kết quả kiểm tra tự động nằm ở trạng thái hàng Cài đặt (`myupdate_subtitle_new`, `myupdate_subtitle_ready`), chạm hàng mới mở hộp thoại/kiểm tra tay.
- Thêm giải thích các bước khi thiếu quyền cài (`myupdate_allow_installs_detail`) cạnh `myupdate_allow_installs_body`.
- Đã thêm/cập nhật các chuỗi `myupdate_*` ở đủ 10 `strings.xml`; sửa `values-vi` dịch thiếu.

## Bất biến cần giữ (tránh lặp lỗi)

- Đặt cờ hủy chủ động (`userCancelled`) trước khi hủy OkHttp `Call` để `IOException` do đóng socket không bị báo thành lỗi mạng đỏ.
- `checkNow()` không ghi đè trạng thái khi đang `Available`, `Checking`, `Downloading` hoặc `ReadyToInstall`; chỉ mở lại hộp thoại.
- Chỉ dọn `cache/myupdate/liseur-update.apk` khi không có `pendingTag`/`pendingSha256` khớp bản chờ cài hợp lệ, và khôi phục `ReadyToInstall` khi quay lại từ màn cấp quyền `REQUEST_INSTALL_PACKAGES`.
- Luôn kiểm tra HTTPS-only (`.followSslRedirects(false)` chặn chuyển hướng xuống HTTP) + SHA-256 đúng 64 hex ký tự cho digest (mọi digest khác định dạng phải fail xác minh, không bỏ qua), và hủy OkHttp `Call` qua `invokeOnCompletion` khi `checkJob` bị hủy.
- Kiểm tra lại `file.isFile` trước khi cài (phòng Android tự dọn `cacheDir`) và luôn bọc `startActivity` trong `runCatching`.
- `MyUpdateSettingsRow` tự vẽ `RowDivider()` sau chốt `if (!enabled) return` để bản debug/dev không bị đường kẻ đôi.
- `MyUpdateController.BASE_APPLICATION_ID` phải khớp `applicationId` của fork (`com.chmouel.liseur.fork`), nếu không `enabled` sẽ thành `false` trên bản release.

## Sửa lỗi rà soát 18/12/2026

- `onAppStart` giữ trạng thái `Checking` trong lúc băm APK chờ cài để kiểm tra mạng lúc resume không chen ngang làm mất trạng thái `ReadyToInstall`; bắt buộc có `pendingSha256` mới chấp nhận file chờ cài (`MyUpdateController.kt`).
- Bọc việc tạo URI/intent cài đặt trong `runCatching` để lỗi cấu hình không văng app (`MyUpdateController.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.myupdate.*"` pass.

## Vá lỗi rà soát 21/12/2026 (nhóm trung bình)

- `refreshCanInstall()` chỉ tiêu `awaitingInstallPermission` khi state đã `ReadyToInstall` và quyền đã cấp → quay lại sau khi cấp quyền (kể cả khi tiến trình khởi động lại và đang băm APK) vẫn tự mở lại hộp thoại.
- `runCheck` băm lại file đang chờ cài: thiếu `pendingSha256`, `pendingTag` khác hoặc digest lệch → xóa file + `Available`. Khi tải, `asset.sha256 == null` bị coi là `VerifyMismatch` (mọi bản phát hành fork đều có digest GitHub).
- `pendingPageUrl` được lưu cùng tag/sha để nút "Mở trên GitHub" hoạt động sau khi khởi động lại (khi `latestRelease == null`).
- **Kiểm tra lại (21/12/2026)**: `runCheck` bắt buộc `expected != null` (thiếu digest GitHub thì không `ReadyToInstall`, đồng bộ với `downloadTo`); `install()` khi thiếu file xóa luôn `pendingPageUrl`.