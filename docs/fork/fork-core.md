# Module `:fork-core` — engine thuần của fork

- Trạng thái: đã nối (20/12/2026), đã pass test JVM; chưa kiểm tra trên máy thật
  (chuyển chỗ code, không đổi hành vi).
- **Mục đích**: tạo ranh giới biên dịch thật (Gradle module) cho phần engine thuần
  của fork, thay vì chỉ là quy ước đặt tên package trong một module `:app` duy nhất.
  Code trong `:fork-core` không thấy `internal` của `:app` và ngược lại app chỉ dùng
  được public API của module — refactor upstream ở `:app` khó làm gãy engine fork hơn.
- **Gì nằm trong module** (`fork-core/src/main/kotlin/com/chmouel/liseur/`):
  - `myqt/`: `QtEngine`, `QtNumberRules`, `QtLuatNhan`, `QtBinaryDict` (gồm
    `QtDictStore` đọc asset/cache bằng `Context`).
  - `myimport/`: `ImportTextDecoder`, `ImportChapterSplitter`,
    `ImportDocumentParser`, `ImportCleaner`, `ImportEpubBuilder`, `ImportModels`.
  - `mywebnovel/` (slice 2, 20/12/2026): `WebNovelModels` (model + helper URL/host/slug),
    `WebNovelHttp` (OkHttp, decode charset, giới hạn bytes), `Sudugu520Source`,
    `PiaotiaSource`, `Txt520Source`, `WebNovelThrottle`, `WebNovelSourceRegistry`.
  - `mytextfix/` (slice 3, 20/12/2026): `TextFixEngine`, `JunkDetect`,
    `TextFixHtml`, `TextFixTransfer` + entity `TextFixRule` (tách khỏi
    `TextFixData.kt` của app để engine dùng được; Room vẫn chạy ở `:app`).
  - `myupdate/` (slice 3): `MyForkVersion.kt` (gồm `MyReleaseAsset`, `MyRelease`,
    `MyReleaseParser`).
  - `mymoxhimt/` (slice 3): `MoxhiBeamSearch`, `MoxhiContext`, `MoxhiConfig`,
    `MoxhiPolish`, `MoxhiTextConverter`, `MoxhiGlossary`, `MoxhiModelFiles`,
    `MoxhiTokenizer`.
  - Test đi kèm (`fork-core/src/test/...`) — **186 test**: myqt/myimport/mywebnovel
    (60), mytextfix `JunkDetectTest`/`TextFixEngineTest`/`TextFixHtmlTest`/
    `TextFixTransferTest` (55), myupdate `MyForkVersionTest`/`MyReleaseParserTest`
    (19), mymoxhimt `MoxhiBeamSearchTest`/`MoxhiContextTest`/`MoxhiGlossaryTest`/
    `MoxhiPolishTest`/`MoxhiTextConverterTest`/`MoxhiTokenizerTest` (52).
- **Vẫn ở `:app`** (dính Compose/Android/Room/Readium đặc thù): `QtPreferences`,
  `QtSettingsRows`, `QtTranslationService`, `ImportController`, `ImportScreen`;
  phía `mywebnovel`: `WebNovel.kt`, `WebNovelData.kt` (Room), `WebNovelDownloader`,
  `WebNovelContainer` (Readium), `WebNovelEpubBuilder` (dùng entity Room),
  `WebNovelDisplayTranslator`, `WebNovelQueryTranslator`, `WebNovelPreferences`,
  các màn hình Compose, `WebNovelFeature`, `TranslationPresence`;
  phía `mytextfix`: `TextFixData.kt` (DAO/DB), `TextFixStore`, `TextFixFeature`,
  `TextFixContainer`, `TextFixPreferences`, UI; phía `myupdate`:
  `MyUpdateController`, `MyUpdatePreferences`, `MyUpdateUi`; phía `mymoxhimt`:
  `MoxhiModelStore`, `MoxhiOnnxTranslator`, `MoxhiTranslationService`,
  `MoxhiPreferences`, `MoxhiDownloadService`, `MoxhiBenchmark`, `MoxhiCompare`,
  `MoxhiDialogueText`, `MoxhiReaderHooks`, `MoxhiSettingsRows`,
  `MoxhiSimplifiedContainer`, `PageTranslationRefresh`.
  Chúng gọi engine qua public API (các khai báo trong module đã bỏ `internal`).
- **Cấu hình** (đều có comment `Fork hook`): `settings.gradle.kts`
  (`include(":app", ":fork-core")`), `build.gradle.kts` gốc
  (`alias(libs.plugins.android.library) apply false`), `gradle/libs.versions.toml`
  (plugin `android-library` trỏ cùng bản `agp`; thêm `kotlinx-coroutines-core`,
  `re2j`),
  `app/build.gradle.kts` (`implementation(project(":fork-core"))`),
  `fork-core/build.gradle.kts` (Android library, namespace
  `com.chmouel.liseur.forkcore`, compileSdk 37 / minSdk 26 / JVM 17 giống app;
  phụ thuộc `jsoup`, `okhttp`, `kotlinx-coroutines-core`, `re2j` (regex tuyến
  tính cho biểu mẫu chia chương `myimport`), `room-runtime` (chỉ
  annotation của entity `TextFixRule`); test dùng `junit`, `coroutines-test`,
  `mockwebserver`, `json` (org.json thật cho JVM)).
- **Sửa build 21/12/2026**: thêm `buildTypes` `dev` và `devOptimized` (initWith
  `debug`) vào `fork-core/build.gradle.kts`; thiếu hai build type này nên
  `assemblePlayDev`/`make dev-install` của app gãy variant matching sau đợt tách
  module (`:fork-core` chỉ có `debug`/`release`). Chỉ là build type của thư viện,
  không đổi hành vi.
- **Kiểm tra / chạy test**:
  - Engine: `./gradlew :fork-core:testDebugUnitTest` (hook pre-push chạy qua
    entry `unit-tests-fork-core`).
  - App dùng module: `./gradlew testPlayDebugUnitTest --tests ...` như cũ; hook
    app có `fork-core/` trong `files` để chạy lại khi module đổi.
  - CI `build.yml` job `unit-tests` chạy thêm `:fork-core:testDebugUnitTest`.
- **Cập nhật khi kéo code gốc**: không đụng gì (module fork-only); nếu upstream
  sửa `settings.gradle.kts`/`build.gradle.kts` gốc thì giữ lại các dòng `Fork hook`.
- **Vì sao là Android library chứ không phải JVM thuần**: `QtDictStore` cần
  `android.content.Context` (assets/cache) và `ImportModels` dùng
  `android.net.Uri`; dùng plugin AGP giống app để khỏi thêm Kotlin JVM plugin
  ngoài quy ước AGP 9 (AGP tự cung cấp Kotlin).
- **Cách mở rộng sau**: các engine thuần còn ở `:app` (vd `MoxhiOnnxTranslator` +
  `MoxhiModelStore`, `MoxhiBenchmark`, phần còn lại của `myupdate`) có thể tách
  tiếp: chuyển file vào `fork-core/src/main/kotlin/...` cùng package, bỏ `internal`
  các khai báo app cần, chuyển test sang `fork-core/src/test/...` (test cần đọc
  file asset hoặc file của `:app` thì thêm đường dẫn tương đối `../app/...`, như
  `QtBinaryDictTest`). Test nào chạm class app-only (vd `MoxhiModelFilesTest` dùng
  `MoxhiBenchmark`, test `shouldAutoCheck` dùng `MyUpdateCheckMode`) thì giữ ở
  `:app` hoặc tách riêng phần đó.
- **Cách gỡ**: xóa thư mục `fork-core/`, bỏ `:fork-core` khỏi `settings.gradle.kts`,
  bỏ dòng `android-library` trong catalog + root build, bỏ
  `implementation(project(":fork-core"))` ở app, chuyển lại 10 file engine về
  `app/src/main/kotlin/...` (giữ nguyên package) và 4 test về `app/src/test/...`,
  bỏ hook `unit-tests-fork-core` + `:fork-core:testDebugUnitTest` ở CI.
