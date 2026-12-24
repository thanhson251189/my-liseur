# my-liseur — Repo Wiki

_Chế độ: `lite` · Modules: 12/12._

- [Kiến trúc tổng quan](ARCHITECTURE.md)

## Modules

- [Vỏ ứng dụng và UI chính](modules/app-shell.md) — Điểm vào Android, composition root thủ công và vỏ UI Compose (thư viện, cài đặt, điều hướng).
- [Trình đọc EPUB](modules/reader.md) — Mở EPUB bằng Readium, hiển thị trang, chrome đọc, chú thích, từ điển, Focus Reading và tiến độ đọc.
- [Reading Companion](modules/companion.md) — Hỏi đáp nhân vật/sự kiện, tóm tắt chương và Codex quan hệ nhân vật từ các đoạn đã đọc.
- [Đọc to và audiobook](modules/read-aloud.md) — Text-to-speech theo câu, dịch vụ giọng đọc, MediaSession phát nền và audiobook đồng bộ theo bản ghi.
- [Dịch thuật](modules/translate.md) — Dịch đoạn chọn và cả trang/cả cuốn qua translator hệ thống, server OpenAI-compatible hoặc Gemini ở bản Play.
- [Vocabulary Builder](modules/vocabulary.md) — Lưu từ đã tra kèm đoạn nguồn và ôn tập lặp lại ngắt quãng (spaced repetition) ngoại tuyến.
- [Domain và dữ liệu cục bộ](modules/domain-data.md) — Logic hợp nhất trạng thái đọc thuần và tầng lưu cục bộ: Room, DataStore settings, thư viện trên máy, backup.
- [Kết nối máy chủ và đồng bộ](modules/data-remote-sync.md) — Client calibre-web/Komga/BookOrbit/liseur-sync/OPDS/KOReader sau RemoteRouter, cùng điều phối đồng bộ vị trí.
- [Fork Core (engine thuần)](modules/fork-core.md) — Module :fork-core của fork: engine QT, sửa chữ, nhập TXT/Markdown thành EPUB, nguồn truyện mạng và MoxhiMT thuần Kotlin.
- [Tính năng fork trong :app](modules/fork-features.md) — Lớp Android/UI của fork trong :app: truyện mạng, dịch trước, Moxhi ONNX, QT, sửa chữ, màu song ngữ và tự cập nhật.
- [Flavor play/foss và báo cáo](modules/flavors.md) — Impl riêng theo flavor: Play có Gemini/ML Kit/PostHog/Drive/Hardcover, foss là stub/no-op để F-Droid không chứa code độc quyền.
- [Build, CI và công cụ](modules/build-tooling.md) — Gradle hai module, hai flavor, Makefile thiết bị, GitHub Actions, hack/ và kịch bản thiết bị tests/.

_Tự sinh bằng `scripts/sync_index.py` — không sửa tay._
