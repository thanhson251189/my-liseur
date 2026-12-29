# Build, CI và công cụ

Gradle hai module + hai flavor, Makefile cho thiết bị/emulator, GitHub Actions và script tay trong `hack/`; kịch bản thiết bị end-to-end nằm ở `tests/`.

## File chính

- [settings.gradle.kts:17-19](../../../settings.gradle.kts#L17-L19) — root project `Liseur` gồm `:app` và `:fork-core`.
- [build.gradle.kts:1-10](../../../build.gradle.kts#L1-L10) — AGP 9 kèm hỗ trợ Kotlin tích hợp; không được thêm plugin `org.jetbrains.kotlin.android`.
- [Makefile:80-84](../../../Makefile#L80-L84) — `build`/`build-all` ráp APK debug theo `FLAVOR` mặc định play.
- [Makefile:115-124](../../../Makefile#L115-L124) — `test` (cả hai flavor), `test-fast` (play), `lint`, `check` gồm test + lint + build-all.
- [build.yml:3-11](../../../.github/workflows/build.yml#L3-L11) — CI kích hoạt trên `main`/`my-app` và PR, có cổng label `full-ci` cho build đầy đủ.
- [app/build.gradle.kts:66-76](../../../app/build.gradle.kts#L66-L76) — định danh fork `applicationId = "com.chmouel.liseur.fork"` cùng `versionCode = 148`, `versionName = "0.40.0"` và `FORK_BUILD = 25` (tăng `versionCode` và `FORK_BUILD` mỗi bản release fork; `myupdate` so theo `FORK_BUILD`).
- [app/build.gradle.kts:104-108](../../../app/build.gradle.kts#L104-L108) — `buildTypes.release` lọc `abiFilters += "arm64-v8a"` (bỏ `x86`/`x86_64`/`armeabi-v7a` của ONNX/ML Kit để giảm dung lượng APK release, giữ nguyên tên file cho `myupdate`).

## Ranh giới và luồng

- Dependency khai tại `gradle/libs.versions.toml`; module `:app` tiêu thụ `:fork-core` và các dependency flavor ([app/build.gradle.kts:254-258](../../../app/build.gradle.kts#L254-L258)).
- Build type: debug dùng applicationId thật, `dev` cài song song trên máy thật nên có package riêng ([app/build.gradle.kts:109-132](../../../app/build.gradle.kts#L109-L132)); release là bản tái tạo byte-for-byte cho F-Droid nên `dependenciesInfo`/strip native bị tắt ([app/build.gradle.kts:186-207](../../../app/build.gradle.kts#L186-L207)).
- Kiểm tra thường nhật theo AGENTS gốc: test play + lint play + build play; chạy foss trước release hoặc khi đụng `app/src/foss/`/flavor wiring.
- `hack/` chứa script phát hành, screenshot, `ai-stub` (server giả cho dịch/đọc trên emulator) và reproducer tay dưới `hack/reproducer/`; `tests/` là kịch bản thiết bị thật, cố ý không nằm trong `make check` ([Makefile:138-142](../../../Makefile#L138-L142)).

## Quy ước riêng

- Luôn dùng Gradle wrapper với JDK 17, không dùng Gradle hệ thống; không chạy KSP/Room hai flavor song song vì ghi đè schema trong `app/schemas/`.
- Cài pre-push hook một lần bằng `pre-commit install --hook-type pre-push` (test + lint + release build).
- Thư mục `promo/` là trang/video quảng bá (npm), không thuộc luồng build app; chỉ `promo/package.json` được tính vào module này.

## Khi nào cần đụng module này

- Cài bản thử lên máy thật không đè app chính: dùng các target `dev-*`, chúng từ chối chạy trên emulator
  và khi không có máy thật ([Makefile:218-235](../../../Makefile#L218-L235)).
- Kiểm tra AI trên emulator: chạy `make ai-stub` rồi trỏ app tới server giả để đọc request đã gửi
  ([Makefile:144-146](../../../Makefile#L144-L146)).
- Thêm dependency: sửa `gradle/libs.versions.toml`, không khai version rải rác trong file build module.
- Thêm kịch bản thiết bị: đặt trong `tests/` và chạy bằng `make e2e`; nó không thuộc `make check`
  vì cần thiết bị với thư viện đã seed ([Makefile:138-142](../../../Makefile#L138-L142)).

- Đổi build type/flavor: sửa trong `app/build.gradle.kts`, nhớ bản release bị khoá tái tạo byte-for-byte
  nên không gắn metadata máy build vào APK phát hành.
- Chạy nhanh hàng ngày: chỉ test play và build đúng một bản dev rồi cài đè; foss để dành trước release
  hoặc khi đụng flavor dùng chung.

## Module liên quan

- [app-shell.md](app-shell.md), [fork-core.md](fork-core.md), [flavors.md](flavors.md)
