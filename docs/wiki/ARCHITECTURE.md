# My Liseur — Kiến trúc tổng quan

Fork của Liseur, trình đọc EPUB mã nguồn mở cho Android (Kotlin, Jetpack Compose, Readium Kotlin Toolkit), mở sách cục bộ và kết nối calibre-web, Komga, BookOrbit, liseur-sync và OPDS ([README.md:20](../../README.md#L20-L20)). Repo có hai module Gradle: `:app` và module engine của fork `:fork-core` ([settings.gradle.kts:17-19](../../settings.gradle.kts#L17-L19)), hai flavor phân phối `foss`/`play` ([app/build.gradle.kts:153-165](../../app/build.gradle.kts#L153-L165)). Bản fork giữ `applicationId = "com.chmouel.liseur.fork"` tách khỏi bản gốc ([app/build.gradle.kts:63-71](../../app/build.gradle.kts#L63-L71)).

## Bản đồ module

| Module | Nhiệm vụ | Phụ thuộc | Chi tiết |
| --- | --- | --- | --- |
| Vỏ ứng dụng và UI chính | Điểm vào, `AppContainer`, điều hướng và màn hình thư viện/cài đặt | reader, domain-data, data-remote-sync, companion, read-aloud, translate, vocabulary, fork-features, flavors | [app-shell.md](modules/app-shell.md) |
| Trình đọc EPUB | Readium navigator, chrome đọc, chú thích, tiến độ | domain-data, data-remote-sync, companion, translate, read-aloud, fork-features | [reader.md](modules/reader.md) |
| Reading Companion | Hỏi đáp, recap chương, Codex nhân vật | domain-data, translate, flavors | [companion.md](modules/companion.md) |
| Đọc to và audiobook | TTS theo câu, MediaSession nền, audiobook theo bản ghi | reader, domain-data, data-remote-sync, flavors | [read-aloud.md](modules/read-aloud.md) |
| Dịch thuật | Dịch đoạn chọn, trang và cả cuốn qua nhiều dịch vụ | domain-data, data-remote-sync, fork-features, flavors | [translate.md](modules/translate.md) |
| Vocabulary Builder | Lưu từ kèm đoạn nguồn, ôn tập ngắt quãng | domain-data, data-remote-sync | [vocabulary.md](modules/vocabulary.md) |
| Domain và dữ liệu cục bộ | Hợp nhất trạng thái đọc, Room/DataStore, thư viện cục bộ, backup | (không) | [domain-data.md](modules/domain-data.md) |
| Kết nối máy chủ và đồng bộ | Client từng loại server sau `RemoteRouter`, điều phối sync | domain-data | [data-remote-sync.md](modules/data-remote-sync.md) |
| Fork Core (engine thuần) | Engine QT/sửa chữ/import/Moxhi thuần Kotlin trong `:fork-core` | (không) | [fork-core.md](modules/fork-core.md) |
| Tính năng fork trong :app | Lớp Android/UI của fork: truyện mạng, dịch trước, ONNX, tự cập nhật | fork-core, translate, reader, domain-data | [fork-features.md](modules/fork-features.md) |
| Flavor play/foss và báo cáo | Impl riêng theo flavor và interface báo cáo dùng chung | domain-data, data-remote-sync | [flavors.md](modules/flavors.md) |
| Build, CI và công cụ | Gradle, Makefile, Actions, `hack/`, `tests/` | (không) | [build-tooling.md](modules/build-tooling.md) |

## Luồng chính

```mermaid
graph LR
    subgraph APP
        SHELL["Vỏ UI & AppContainer (:app)"]
        READER["Reader (Readium)"]
        CORE["Domain & Room/DataStore"]
        ROUTER["RemoteRouter"]
        FORK["Fork features (:app)"]
        FC["fork-core (engine thuần)"]
    end
    SHELL --> READER
    SHELL --> CORE
    READER --> CORE
    FORK --> FC
    FORK --> READER
    ROUTER --> CORE
    SHELL --> ROUTER
```

- Khởi động: `LiseurApplication.onCreate` tạo `AppContainer` ([LiseurApplication.kt:44-50](../../app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt#L44-L50)), container giữ DB Room và `PublicationOpener` của Readium ([AppContainer.kt:170-190](../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L170-L190)).
- Màn hình chính: `MainActivity.onCreate` đặt Compose content dưới theme/e-ink ([MainActivity.kt:220-259](../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L220-L259)); các route là sealed interface trên back stack ([Routes.kt:17-54](../../app/src/main/kotlin/com/chmouel/liseur/ui/navigation/Routes.kt#L17-L54)).
- Đọc sách: `ReaderActivity` giữ `EpubNavigatorFragment` và tạo `ReaderViewModel`/`CompanionViewModel` theo sách đang mở ([ReaderActivity.kt:95-133](../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderActivity.kt#L95-L133)).
- Đồng bộ: `RemoteRouter` chọn impl theo `ServerKind` của server đang nối, caller không nhánh theo loại server ([RemoteRouter.kt:6-15](../../app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L6-L15)).
- Fork: tính năng fork nằm hộp riêng sau toggle, nối vào gốc qua hook tối thiểu có comment `Fork hook` — xem mục lục ở [MY_CHANGES.md:9-14](../../MY_CHANGES.md#L9-L14).

## Điểm vào và lệnh chính

- Điểm vào Android: `LiseurApplication` ([LiseurApplication.kt:29-34](../../app/src/main/kotlin/com/chmouel/liseur/LiseurApplication.kt#L29-L34)), `MainActivity` ([MainActivity.kt:204-220](../../app/src/main/kotlin/com/chmouel/liseur/MainActivity.kt#L204-L220)).
- Build: `./gradlew assemblePlayDebug` và `./gradlew assembleFossRelease` là hai lệnh chuẩn trong [DEVELOPER.md:14-18](../../DEVELOPER.md#L14-L18); chỉ `play` chứa Gemini/ML Kit/PostHog ([DEVELOPER.md:20-28](../../DEVELOPER.md#L20-L28)).
- Test/lint/check qua Makefile: `test` chạy cả hai flavor, `check` gồm test + lint + build hai bản ([Makefile:115-124](../../Makefile#L115-L124)).
- Đọc tiếp: bắt đầu từ [SUMMARY.md](SUMMARY.md) rồi vào module cần đụng; quy tắc chi tiết nằm ở `AGENTS.md`/`DEVELOPER.md` và `MY_CHANGES.md` ở gốc repo.
