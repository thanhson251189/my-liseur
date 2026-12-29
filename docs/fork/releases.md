# Phát hành fork

Nhật ký từng bản phát hành của fork và các bước kiểm tra trước khi đăng.
(Xem ở `MY_CHANGES.md` quy tắc 10 về khóa ký và định danh ứng dụng.)

## Quy tắc chung

- Trước khi upload mỗi bản release: chạy
  `apksigner verify --print-certs` trên cả hai APK và đối chiếu SHA-256
  `1B:FA:19:49:...:4F:4B:AA` (đầy đủ ở quy tắc 10). Lệch vân tay là build
  sai khóa — build lại, đừng đăng.
- Mỗi lần phát hành: tăng `versionCode` và `FORK_BUILD` thêm 1 trong
  `app/build.gradle.kts`, gắn tag `v<versionName>-fork.<FORK_BUILD>`, giữ
  nguyên tên APK mặc định `app-foss-release.apk` / `app-play-release.apk`
  (tính năng tự cập nhật tìm đúng hai tên này trong release).

## Nhật ký các bản

- **v0.40.0-fork.25** (29/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.40.0-fork.25`, `versionCode 148`,
  `FORK_BUILD 25`, release kèm `app-play-release.apk` (81.1 MiB, SHA-256
  `854bedcc37e10565189dd3b1d8d74c1b1c8b79bc20eaf28483feea56262782b6`) + `app-foss-release.apk`
  (63.9 MiB, SHA-256 `d49d0e7dabce2de58fff4ac8364a192dcdc017637d159fb1aa9e6762ae97d59f`).
  Nội dung: **tối ưu dung lượng APK release** (`ndk { abiFilters += "arm64-v8a" }` trong
  `buildTypes.release`, bỏ `x86`/`x86_64`/`armeabi-v7a` của ONNX Runtime & ML Kit: bản `play`
  giảm 234.4 → 81.1 MiB, bản `foss` giảm 173.2 → 63.9 MiB; giữ nguyên tên file APK cho
  `myupdate` và giữ đủ ABI ở `debug`); **nâng cấp chất lượng câu dài OPUS-MT (`myenmt`,
  `gen = 3`)**: chuyển `zh→en` sang `decoder_model_fp16.onnx` (~177 MB, tránh mất chi tiết
  do INT8), đặt `lengthPenalty = 1.0f` riêng cho OPUS-MT (`MoxhiMT` giữ mặc định `0.6f`),
  `MoxhiModelStore.downloadMissing` tự dọn file decoder cũ sau khi swap xong, thêm công tắc
  **Tách câu dài tiếng Trung** (`ChineseClauseSplitter`, mặc định tắt, có ⓘ) kèm chuỗi 10
  ngôn ngữ; cập nhật `MY_CHANGES.md`, `docs/fork/myenmt.md` và `docs/wiki/`. Đã pass unit
  test (`:fork-core`, `play`, `foss` cho `myenmt`/`mymoxhimt`/`myupdate`), `lintPlayDebug`
  (0 lỗi), `assembleFossRelease`, `assemblePlayRelease` và đối chiếu chữ ký khóa fork;
  chưa kiểm thử thủ công bản này trên máy thật.

- **v0.40.0-fork.24** (29/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.40.0-fork.24`, `versionCode 147`,
  `FORK_BUILD 24`, release kèm `app-play-release.apk` (234.4 MiB, SHA-256
  `cb304181b65f31a83abbae9e48127a8886bc0d80dfe88eae8ce031b7da2261a1`) + `app-foss-release.apk`
  (173.2 MiB, SHA-256 `7e15026b79a57b1d9786d0c466b80ed4637574b84b3ad264b55a7fb938f6ff9b`).
  Nội dung: gộp 2 commit vá lỗi `5a482de2` và `41d6f0ab` — siết bộ lọc hệ chữ tiếng Việt
  `SourceScriptGuard` (đếm từ Latin nguyên vẹn kể cả dấu Latin-1/NFD, cho phép chú thích Hán
  ngắn, vẫn chặn từ mượn Anh và câu Trung); chốt `chapterIdentity` và kiểm lại `onDeviceOnly`
  trong `mypretranslate` để đổi dịch vụ giữa chừng không gửi sách lên cloud; vá crash
  `IllegalStateException` ở `PageTranslation.translateSkipped`; sửa lặp đuôi câu vắt qua thẻ
  inline trong `PageSwaps.bilingualLayout`; chuẩn hóa Phồn→Giản khi học/áp thuật ngữ ở MoxhiMT
  và OPUS-MT `zh→en`, cache SHA encoder và chuyển kiểm tra đĩa sang `Dispatchers.IO`; giữ
  `OkHttpClient` dùng chung và cô lập `close()` ONNX; đồng bộ shared flow/ghi thuật ngữ và cuộn
  dọc dialog ML Kit; cập nhật đích khi reseed `PageTranslationStartSheet`; tách nhận diện tiếng
  Việt khỏi dấu Latin-1 chung và thêm Cyrillic ở `myimport`, truyền `sourceTagOverride` ở
  `mychaptertitles`/`GoToSheet`; giữ `job` khi hủy & chờ `reclean` trong `myimport`; chờ trình
  tải truyện mạng dừng hẳn trước khi xóa cache/sách và cập nhật `displaySessionKey`; không kẹt
  APK pending cũ trong `myupdate`, hủy socket tải ngay và báo lỗi mở cài đặt quyền. Đã pass
  4/4 bước pre-push hook (unit test, `:fork-core`, `lintPlayDebug` 0 lỗi, build cả 2 release)
  và test `foss`; chưa kiểm thử thủ công bản này trên máy thật.

- **v0.40.0-fork.23** (28/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.40.0-fork.23`, `versionCode 146`,
  `FORK_BUILD 23`, release kèm `app-play-release.apk` (234.4 MiB, SHA-256
  `cf3c3b3267e0d6c3fc3114c531f7b9a06003e6a745ac1926faee4d5a330e1423`) + `app-foss-release.apk`
  (173.2 MiB, SHA-256 `4de1bada25bb067f9e7fc6903780d1700ec86e42ace1960907fe50a7a59afefc`).
  Nội dung: **OPUS-MT (`myenmt`)** dịch Trung/Việt → Anh trên máy qua ONNX có sẵn (cả `play` và
  `foss`) kèm song ngữ/màu/nghiêng thoại/thuật ngữ/chuyển phồn→giản, sửa beam search chỉ nhận
  EOS trong top `beamWidth` toàn cục (`gen = 2` tự dịch lại cache) và lọc hệ chữ `SourceScriptGuard`
  (nhánh `vi` nhận ký tự đặc trưng tiếng Việt nên câu Anh có `café` không lọt vào model `vi`);
  chọn thủ công nguồn/đích/dịch vụ từ `⋮ → Dịch` qua `PageTranslationStartSheet` (chống ghi đè
  lựa chọn mới khi `stage` chờ mạng), **song ngữ gom theo đoạn** (`bilingualLayout`); tùy chọn fork
  cho Google trên máy (`mymlkit`, chỉ `play`) gồm song ngữ + màu, in nghiêng, 2 công tắc mặc định tắt
  (`polish`, `scriptGuard`) và bảng thuật ngữ chọn rõ gói nguồn/đích đã tải thay vì đoán ký tự/đích
  toàn cục; sửa quay lại câu đang nghe sau khi bị tạm dừng bằng tai nghe nền khi tắt màn hình;
  `ConnectionRow` đặt badge vào `FlowRow` cho mọi cỡ chữ. Đã pass 4/4 hook pre-push (unit test,
  `:fork-core`, `lintPlayDebug` 0 lỗi, build cả 2 release) và đã kiểm tùy chọn ML Kit + học thuật
  ngữ trên máy thật (gói `fork.dev`); chưa thao tác lại dịch cả trang trên máy thật sau bản sửa cuối.
- **v0.40.0-fork.22** (26/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.40.0-fork.22`, `versionCode 145`,
  `FORK_BUILD 22`, release kèm `app-play-release.apk` (234.3 MiB, SHA-256
  `a823978461aac1d34364f601f7cdf7017d7268cb98a1766f814adc8049380f6c`) + `app-foss-release.apk`
  (173.1 MiB, SHA-256 `fc098ca62629c11a95c27f00061af8b07e2afdb10960e8563ae468263f217d7b`).
  Nội dung: gộp nền upstream **v0.40.0** (66 commit `26394c1b..c9e0f091`: giọng đọc nhúng EPUB 3
  Media Overlays qua Media3 có cache, menu nhấn giữ mini player, nút Nghe trên thẻ Home, nhớ kích
  thước trình phát mặc định thu gọn, chọn độ dài tóm tắt chương ngắn/vừa/dài, sách mẫu đa ngôn
  ngữ trong menu `+`, đồng bộ audiobook với vị trí đọc đã sync, sửa quét thư mục đọc cột theo
  tên, dọn lịch sử nghe khi xóa sách và dọn file upload bỏ dở); giữ nguyên toàn bộ hook fork
  (`mytts` 0,5×–3× bước 0,1, `onBooksForgotten`, `PRIVACY.md`, `MY_CHANGES.md`); đổi
  `ReadAloudAway` sang `!event.localJump`; cập nhật `values-vi/strings.xml` (+24 / ~2 / -3);
  đặt mặc định đọc sách mới của fork (**đọc cuộn dọc** `scrollMode = true`, **tắt phím âm lượng
  chuyển trang** `VolumeKeyMode.Default = OFF`) kèm unit test; cập nhật `docs/wiki/` (7 module
  merge + `domain-data` & `build-tooling`). Đã qua unit test gate (`:fork-core` + `play`),
  `lintPlayDebug` (0 lỗi), `assemblePlayRelease`, `assembleFossRelease`, và đã cài đè khởi
  động sạch trên `com.chmouel.liseur.fork.dev` (SM-G991B).
- **v0.39.0-fork.21** (24/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.21`, `versionCode 144`,
  `FORK_BUILD 21`, release kèm `app-play-release.apk` (234.0 MiB, SHA-256
  `32b4c838309ad6bdf3dd7e2af5bcf2bbee19cab591af88cbddab25e2fef39ef6`) + `app-foss-release.apk`
  (172.8 MiB, SHA-256 `20792f74b3afad4834de78e3e9c96c26b95ea3e3ce25a7bf30b92611f1230e18`).
  Nội dung: thêm module `mychaptertitles` — nút/chip **Dịch tên chương** trong **Chuyển đến**
  (tab Chương) và nút dịch ở **Mục lục** (mặc định tắt, nhớ lựa chọn): hiện bản dịch tiếng Việt
  dòng chính + tên gốc nhỏ bên dưới, dịch lười theo dòng đang xem qua đường Dịch hiển thị
  (QT → MoxhiMT → ML Kit/Hệ thống) + cache + `TextFix`; so theo ngôn ngữ đích thực tế và mã
  ngôn ngữ sách; tìm kiếm khớp tên gốc + bản dịch (map cục bộ không mất khi >2.000 chương),
  chỉ QT dịch nền toàn mục lục khi tìm kiếm; nút Mục lục theo theme trang; đủ 10 bộ chuỗi dịch;
  cập nhật `MY_CHANGES.md`, `docs/fork/mychaptertitles.md`, wiki `fork-features`/`reader` và
  `WebNovelDisplayTranslator.effectiveService`. Test `ChapterTitleTranslationTest` (3 test),
  `lintPlayDebug`, `assemblePlayDev` đều pass; chưa kiểm tra trên máy thật ở đợt này.
- **v0.39.0-fork.20** (24/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.20`, `versionCode 143`,
  `FORK_BUILD 20`, release kèm `app-play-release.apk` (234.0 MiB, SHA-256
  `3bd7fa424af3456e0a9d1ceb5159f68b3be46c26e7df7b7078748c3437ebdb24`) + `app-foss-release.apk`
  (172.8 MiB, SHA-256 `60cc056baabf60851875a7a1bd7eef6058a98d83f8dced877f64023b73aff2d5`).
  Nội dung: thêm nguồn truyện mạng `xszj.org` (duyệt Mới/Xếp hạng, mục lục phân trang, chương
  nhiều trang); danh sách duyệt nguồn tự tải tiếp trang kế khi cuộn (`sudugu520`, `piaotia`,
  `txt520`) kèm chống lặp trang; thêm dạng xem lưới bìa lớn cho tìm kiếm/duyệt nguồn/Nhật ký/Đã
  lưu; tải file TXT từ `sudugu520`/`txt520` (lưu UTF-8 vào Tải về + tự chuyển thành EPUB chia
  chương trên kệ, có nút mở trong trình đọc, chặn HTML/archive giả mạo); sửa lỗi đọc trực tuyến +
  dịch trang + nghe bản dịch bị đứng ở chỗ cũ sau khi tắt/bật lại màn hình (tự quay về câu đang
  đọc); vá các điểm rà soát Gemini (khóa job TXT, chống lặp phân trang, lọc link TXT theo id
  truyện, mở đúng URI sách TXT, kiểm `Content-Type`, parse HTML một lần, ẩn nút lưới ở tab Nguồn,
  đủ 10 bộ chuỗi dịch) và cập nhật `MY_CHANGES.md`/`docs/fork/mywebnovel.md`/wiki. Chưa thử lại
  trên máy thật ở đợt này.
- **v0.39.0-fork.19** (21/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.19`, `versionCode 142`,
  `FORK_BUILD 19`, release kèm `app-play-release.apk` (234.0 MiB, SHA-256
  `d70bb9ccc405347271a165a9728016a3c3d157bb779bf83efd289e56c2152212`) + `app-foss-release.apk`
  (172.7 MiB, SHA-256 `57ce381236532fc4c2ee67f285baf0dbf9b9c20342eee3fd66dc882292b45d79`).
  Nội dung: **vá toàn bộ rà soát Gemini** (11 lỗi nghiêm trọng + nhóm trung bình + 9 điểm
  kiểm tra lại — chi tiết ở `MY_CHANGES.md` các mục "Sửa lỗi rà soát Gemini" và "Vá 9 điểm"):
  Dịch trước không kẹt khi khóa màn hình/đổi model, màu song ngữ giữ qua chương, Focus trên
  trang dịch/song ngữ gọn (không nhãn đè, giữ bộ dịch, phím cứng, dừng Đọc to khi giọng rỗng),
  Nhập sách dùng RE2J (chặn dứt điểm treo regex), MoxhiMT/QT (1 phiên mô hình, charset UTF-8
  khi cần, tự chuyển phồn→giản), Tự cập nhật xác minh chặt hơn, Truyện mạng hết race cuộn
  nhanh/parse nền, Tốc độ đọc nhãn + mô tả TalkBack, `ReaderScreen` còn 59,3 KB bytecode.
  Đã thử trên máy thật (Nhập sách RE2J, màu song ngữ chương 2–3, Focus, Dịch trước chạy nền,
  hộp thoại tốc độ, Truyện mạng).
- **v0.39.0-fork.18** (20/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.18`, `versionCode 141`,
  `FORK_BUILD 18`, release kèm `app-play-release.apk` (233.9 MiB, SHA-256
  `9f715bdfbb897f934ecee37afc2a8418f8f76b75eb9be901d1ca8b269ab39400`) + `app-foss-release.apk`
  (172.7 MiB, SHA-256 `941ed0de450b0f6c2ad740aa6d7472aeb10275049ecd1c7ebfacb36f1c9e5806`).
  Nội dung: **khôi phục mytts** — thanh trượt tốc độ 0,5×–3× bước 0,1, nút ±0,1, 4 nút nhanh,
  chu kỳ tai nghe 7 mức (bỏ thanh 0,75×–3× bước 0,05 của upstream); **sửa giao diện tiếng Việt**:
  "Đồng hành" viết hoa, 33 nhãn viết hoa chữ đầu, sửa dịch sai (Màu nhấn (hex), Căn đều,
  Truyện miền Tây, Thao tác kệ, Ấn hiệu…), nút "Xem tất cả các sách" bỏ số đếm, "Mới lên kệ";
  xếp dọc khối ghi chú + nút cài đặt TTS ở `DeviceSpeechService` cho tiếng Việt/font lớn.
- **v0.39.0-fork.17** (20/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.17`, `versionCode 140`,
  `FORK_BUILD 17`, release kèm `app-play-release.apk` (233.9 MiB, SHA-256
  `56c4d8d8deea8c639c33364a56da376ae5423f1a08f2cf7e542ece1da5ab02cf`) + `app-foss-release.apk`
  (172.7 MiB, SHA-256 `dc5426e78d3ccd448b198fbf1c786003b907d7a7bd1837de694895596ebc3247`).
  Nội dung: **gộp 39 commit upstream** (trình nghe hợp nhất Đọc to + audiobook, thanh
  trượt tốc độ 0,75×–3× bước 0,05 thay `mytts` — mất dải 0,5×–0,7×), **tiếng Việt đủ
  toàn bộ 2673 chuỗi + chọn ngôn ngữ trong Cài đặt** (rà lại 98 chuỗi thuật ngữ), tách
  engine thuần (myqt, myimport, mywebnovel, mytextfix, myupdate, mymoxhimt) sang
  module `:fork-core` (186 test), bù 14 test logic, tách helper Focus khỏi
  `ReaderScreen`, gate CI cho nhánh `my-app` + hook pre-push (test, lint, build 2 release).
- **v0.39.0-fork.16** (19/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.16`, `versionCode 139`,
  `FORK_BUILD 16`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `f99ede29ff7ebf5d45e286602c9b5454d32b0138de6eaad3a8211852b2c01f6b`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `e8d5d015ed78a530b261be8461c14c640aee41c9e1f79dbdf7c4374fb1df0cf5`).
  Nội dung: **dọn gọn chỗ nối vào code gốc** (không thêm tính năng; hành vi giữ nguyên)
  — tách pill Focus-đi-theo-Đọc-to sang `reader/focus/FocusReadAloudHud.kt`, gộp `present`
  ở `AppContainer.kt` sang `mywebnovel/TranslationPresence.kt`, gắn mốc `Fork hook` từng
  khối ở `FocusReadingOverlay.kt`/`ChapterMap.kt`, thêm 5 test Rhino `PageSwapsForkTest.kt`.
- **v0.39.0-fork.15** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.15`, `versionCode 138`,
  `FORK_BUILD 15`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `4e00fa091e3556d4e905d21952f23cd24c5e710a4da93bf67ecba83a17d174b9`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `51b469c8d6a999dc956d80bd07703fe6b4d903acd9a00747fb0812cffc5abec3`).
  Nội dung: **màu chữ song ngữ** (MoxhiMT/QT dùng chung): mặc định theo giao
  diện sáng/tối, hoặc tự chọn RGB/Hex; áp dụng trang dịch song ngữ và Focus
  Reading (kể cả follow Đọc to).
- **v0.39.0-fork.14** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.14`, `versionCode 137`,
  `FORK_BUILD 14`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `320b05688dd2af006bf49c8117267b0fa091d0d0f97945107c45d120f4851f9e`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `0648a62946b66cadd83e29084004804d3a0fa6e221430d1bb2426ec266401e44`).
  Nội dung: sửa Focus Reading bị cắt chữ khi câu dài/song ngữ (tự thu cỡ chữ
  bằng `TextMeasurer` vừa khung màn hình, giảm padding dọc khi HUD ẩn).
- **v0.39.0-fork.13** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.13`, `versionCode 136`,
  `FORK_BUILD 13`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `9c6a1078a7b2f8ec71e7d1c579a08066042cfa32065478e1f49f2aa75cc2a4b7`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `c1c37170d0953b1fff36ffdface7499a24220318a8b431fcb8794e8e8cef19df`).
  Nội dung: **Focus Reading đi theo Đọc to** (giữ giọng đọc khi bật Focus, Focus
  nhảy theo câu đang đọc kể cả bản dịch/song ngữ, HUD điều khiển thẳng giọng đọc,
  thoát Focus không mất giọng).
- **v0.39.0-fork.12** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.12`, `versionCode 135`,
  `FORK_BUILD 12`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `89462ddd7cf9a7cfb1481425c6c530cc8c2ebc02f51814ea7e6f830290e8828a`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `a7fb87792249ef15a2dbf62d1e2026dc52468ad58eed5baaf9c01ea7609ba1ce`).
  Nội dung: **Focus Reading trên trang đã dịch** kể cả chế độ song ngữ (câu hiện
  bản dịch, giữ locator câu gốc để đồng bộ/lưu vị trí/thoát đúng chỗ; dùng chung
  `SentenceTranslations` của lượt dịch trang, tạm dừng dịch trang khi Focus mở;
  lỗi dịch hiện nguyên văn).
- **v0.39.0-fork.11** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.11`, `versionCode 134`,
  `FORK_BUILD 11`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `196d98a2e39f58963a1ccfe15ca7772bdf85c9f7abbc45811ba8832f3f6ce6b5`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `eb1f4d09b724ecabea38fc213bbd64f1c7a7848e89fcb909dc254d3f41967a97`).
  Nội dung: sửa nhận diện ngôn ngữ `myimport` cho truyện Trung có ký tự `ー`
  hoặc kana/hangul lẻ (trước bị nhận nhầm tiếng Nhật/Hàn nên Dịch không dùng
  được mô hình MoxhiMT/QT); sách cũ cần xoá và nhập lại file TXT.
- **v0.39.0-fork.10** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.10`, `versionCode 133`,
  `FORK_BUILD 10`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `f99fd720a9694ecdf00b4f1e18ead59360b0a832bec73707ca972fb0c2ace0f9`) + `app-foss-release.apk`
  (172.4 MiB, SHA-256 `b5128d9cb9b7ab89c58c9216711356fd42b9cd45f973e9b8b68992e9580231a9`).
  Nội dung: thêm **Tự dọn rác khi nhập** cho `myimport` (công tắc mặc định bật + 4
  tùy chọn con: chương trùng lặp, dòng tiêu đề lặp, quảng cáo theo mẫu đa ngôn ngữ,
  quảng cáo lặp ≥ nửa số chương; tóm tắt số đã bỏ, đổi tùy chọn dọn lại bản xem trước;
  file mẫu 5.27 MB giảm 489→485 chương, bỏ 369 dòng quảng cáo).
- **v0.39.0-fork.9** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.9`, `versionCode 132`,
  `FORK_BUILD 9`, release kèm `app-play-release.apk` (233.6 MiB, SHA-256
  `4db0adb94bb5e5f71fd36f8c57be25f83705f9ba6abb930b821eac9b24ca11f3`) + `app-foss-release.apk`
  (172.3 MiB, SHA-256 `a41418d0bd2dc6b61dd789343255c6c3eab5c25fc8dea58ccc0d0b4e28c59429`).
  Nội dung: sửa lỗi toàn bộ module fork (xem mục "Rà soát và sửa lỗi các module
  fork (18/12/2026)" ở trên) và các cải thiện UX từ commit `fix(ux)` (trạng thái
  giữ qua xoay màn hình, hộp thoại gọn hơn, mô tả/nhãn rõ ràng hơn).
- **v0.39.0-fork.8** (18/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.8`, `versionCode 131`,
  `FORK_BUILD 8`, release kèm `app-play-release.apk` (233.5 MB) + `app-foss-release.apk` (172.3 MB).
  Nội dung: tách định danh **My Liseur** (`com.chmouel.liseur.fork`) khỏi Liseur
  CH Play/F-Droid, thêm 3 tab Nguồn/Nhật ký/Đã lưu và bookmark cho `mywebnovel`
  (DB v3), ghi chú khóa OAuth Google Drive cho bản dev/release.
- **Định danh & nâng cấp từ bản cũ (`v0.39.0-fork.7` trở về trước):** từ bản build tiếp theo trở đi, fork dùng `applicationId = "com.chmouel.liseur.fork"` (`dev`: `com.chmouel.liseur.fork.dev`) và tên `My Liseur` (`dev`: `My Liseur (dev)`). Khi cài lần đầu bản mới lên máy đang dùng bản fork cũ (`com.chmouel.liseur`), Android sẽ cài song song 2 app: vào bản cũ bấm **Sao lưu (Backup)** → mở `My Liseur` bấm **Khôi phục (Restore)** → rồi gỡ bản cũ; từ các bản sau trở đi lại cập nhật đè bình thường và không trùng CH Play nữa.
- **v0.39.0-fork.7** (17/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.7`, `versionCode 130`,
  `FORK_BUILD 7`, release kèm `app-play-release.apk` (233.5 MB) + `app-foss-release.apk` (172.3 MB).
  Nội dung: thêm `myimport` (nhập TXT/Markdown/HTML thành EPUB lên kệ) và nâng `mytextfix`
  (regex, xem trước, nhập/xuất bộ luật JSON, DB v2).
- **v0.39.0-fork.6** (17/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.39.0-fork.6`, `versionCode 129`,
  `FORK_BUILD 6`, release kèm `app-play-release.apk` (233.4 MB) + `app-foss-release.apk` (172.2 MB).
  Nội dung: đồng bộ nền upstream **v0.39.0** (audiobook nghe offline và phát song song qua
  liseur-sync, sửa đồng bộ Google Drive, tách focus reading khỏi read aloud, sửa ngắt câu sau
  chữ viết tắt) và giữ nguyên toàn bộ tính năng fork; `ReaderScreen` vượt giới hạn 64 KB method
  của JVM nên phần wiring pre-translate/Moxhi được tách sang
  `mypretranslate/PreTranslateReaderHooks.kt` và `mymoxhimt/MoxhiReaderHooks.kt`, kèm tắt
  source information/trace markers của Compose compiler.
- **v0.38.0-fork.5** (15/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.5`, `versionCode 127`,
  `FORK_BUILD 5`, release kèm `app-play-release.apk` (232.8 MB) + `app-foss-release.apk` (171.6 MB).
  Nội dung: rà soát, vá lỗi và tinh gọn 6 module fork cùng bộ từ điển QT:
  - `mywebnovel`: giới hạn stream tải ảnh bìa tối đa 5 MiB qua `readBoundedBytes` (chặn OOM khi `contentLength == -1`); sửa `escapeXml` duyệt theo Unicode code point giữ nguyên emoji & chữ Hán mở rộng (CJK Ext B+) cho cả đọc trực tuyến qua overlay và xuất EPUB; bỏ `!!` khi thử lại tìm kiếm; gom `matchedRelativePath` và `resolvePairState` (thêm fallback cắt mã vùng cho dịch tìm kiếm); xóa 2 hàm chết (`isSourceEnabled`, `resetSourceUrl`).
  - `myqt`: sửa mục từ điển cốt lõi `"新世界"` → `"thế giới mới"` trong `merge_qt_data.py` và đóng gói lại `qt_dict.qtgz` (fingerprint `7c2c5c6e1474`); giới hạn luồng nhập file đè 16 MiB (`readBoundedUtf8`), thay nguyên tử bằng `Files.move(REPLACE_EXISTING)`; kiểm tra header `QTDB` (magic/version/fingerprint/section bounds) và tự giải nén lại nếu file binary cache hỏng (`openOrRepairQtdb`); xóa hàm chết `clearAllOverrides`.
  - `mymoxhimt`: dọn file `.bak`/`.meta.part` mồ côi đầu `downloadMissing`, sao lưu `.meta` và ghi qua `.meta.part` khi swap, nâng WakeLock tải mô hình lên 6 giờ (`WAKE_LOCK_TIMEOUT_MS`), và sửa race condition gán `downloadJob` (`@Volatile` + `CoroutineStart.LAZY`).
  - `myupdate`, `mytextfix` & `mypretranslate`: hủy OkHttp `Call` ngay khi hủy kiểm tra cập nhật (`invokeOnCompletion`), chặn redirect xuống HTTP (`.followSslRedirects(false)`), sửa race condition `checkJob`/`downloadJob` (`@Volatile` + `CoroutineStart.LAZY`) và xóa chuỗi thừa `myupdate_auto_check_detail` ở 10 `strings.xml`; khóa `writeMutex` trong `TextFixStore.add()` tránh trùng rule khi bấm nhanh; dọn `lateinit var launched` thừa ở `PreTranslateController`.
- **v0.38.0-fork.4** (15/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.4`, `versionCode 126`,
  `FORK_BUILD 4`, release kèm `app-play-release.apk` (232.8 MB) + `app-foss-release.apk` (171.6 MB).
  Nội dung: tích hợp công cụ dịch **QT Translator (`myqt`)** thuần Kotlin/FOSS trên cả `play` và
  `foss` (<1 ms/câu, mmap từ điển `QTDB` gộp Google Drive + vBook `qt_dict.qtgz`, hỗ trợ VietPhrase /
  Hán–Việt, Cổ điển / Hiện đại, Name mở rộng, lược trợ từ `的/了/着`, song ngữ, in nghiêng lời
  thoại và nhập `.txt` đè); tách công cụ dịch hiển thị `mywebnovel` độc lập khỏi trình đọc và đặt
  `myqt` làm ưu tiên #1 cho Trung→Việt; dịch mô tả truyện từng đoạn kèm nút Xem thêm/Thu gọn;
  lấp bù các câu bị nhảy cóc trong chương (`backfillSkipped`) kèm neo `scrollY`; và bổ sung 3 chế độ
  tự kiểm tra cập nhật (`Khi mở app` [mặc định] / `Mỗi ngày` / `Tắt`) trong `myupdate`.
- **v0.38.0-fork.3** (15/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.3`, `versionCode 125`,
  `FORK_BUILD 3`, release kèm `app-play-release.apk` (221.0 MB) + `app-foss-release.apk` (159.8 MB).
  Nội dung: tách riêng công cụ dịch từ khóa tìm kiếm trong `mywebnovel` (không dùng chung mô hình dịch
  đọc sách), mặc định **Google Dịch (trực tuyến)** tự nhận diện ngôn ngữ gõ (`sl=auto`) và dịch sang
  đúng ngôn ngữ nguồn truyện, tự dự phòng sang công cụ trên máy nếu lỗi, đồng thời sửa nhận diện đầy đủ
  nguyên âm tiếng Việt có dấu cho các công cụ offline.
- **v0.38.0-fork.2** (14/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.2`, `versionCode 124`,
  `FORK_BUILD 2`, release kèm `app-play-release.apk` (221.0 MB) + `app-foss-release.apk` (159.8 MB).
  Nội dung: rà soát và gia cố toàn diện 6 module fork (`myupdate`, `mytts`, `mytextfix`, `mymoxhimt`,
  `mypretranslate`, `mywebnovel`) cùng `values-vi`: xác thực SHA-256/HTTPS và giữ APK qua bước xin quyền
  cài ở `myupdate`; chặn giá trị bất thường và tinh chỉnh bước tốc độ/TalkBack ở `mytts`; sửa mapping
  khoảng trắng/zero-width/entity, bảo toàn `WebNovelContainer` và lọc TOC cùng cấp ở `mytextfix`; sửa beam
  search, hủy ONNX theo coroutine, FGS `ACTION_CANCEL` crash trên Android 12+ và quản lý mô hình/so sánh
  ở `mymoxhimt`; đồng bộ `sessionFallbackCaches`, khóa trạng thái, bỏ qua chương web chưa tải và phục hồi
  tiến độ chuẩn ở `mypretranslate`; khóa `Mutex` build EPUB, kiểm tra magic bytes ảnh bìa, giữ trạng thái
  tìm/duyệt và tối ưu `DisplayTranslateSnapshot` ở `mywebnovel`.
- **v0.38.0-fork.1** (14/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.38.0-fork.1`, `versionCode 123`,
  `FORK_BUILD 1`, release kèm `app-play-release.apk` (220.9 MB) + `app-foss-release.apk` (159.7 MB).
  Nội dung: đồng bộ nền Liseur `v0.38.0`, thêm nguồn truyện mạng `mywebnovel` (đọc online, tải EPUB,
  tìm kiếm song song, dịch hiển thị, hỗ trợ mục lục phân trang `sudugu520`), thêm `mypretranslate`
  (dịch trước N chương cuốn chiếu mặc định `5` + dịch toàn bộ nền qua Foreground Service + giữ cache
  khi Ngừng → bật lại cùng mô hình), giữ tải mô hình MoxhiMT qua Foreground Service hỗ trợ nối tiếp
  `Range`, cập nhật trang đang dịch theo thay đổi cài đặt/mô hình, và áp quy tắc `mytextfix` đồng
  bộ mọi bề mặt đọc/dịch.
- **v0.37.0-fork.4** (13/12/2026): chữ ký `1bfa1949…4f4baa` khớp cả hai APK (đã
  `apksigner verify --print-certs` trước khi đăng); tag `v0.37.0-fork.4`, versionCode 122,
  release kèm `app-play-release.apk` (220 MB) + `app-foss-release.apk` (159 MB). Nội dung:
  chữ ký mô hình (revision + SHA-256), sửa dấu câu, bảng thuật ngữ, nút Speed test và số
  đo thật trong mô tả mô hình. Chưa cài bản release lên máy thật để smoke test (chỉ mới
  bản `.dev`) — coi mục "Đã kiểm tra" của `docs/fork/moxhimt.md`.
- **v0.37.0-fork.1** (12/2026): tag + release GitHub kèm 2 APK release ký
  bằng khóa riêng của fork (`github.com/thanhson251189/my-liseur` → Releases).
  Khóa nằm ở `Documents\liseur-fork-signing` — **mất thư mục đó là hết đường
  cập nhật**, nhớ giữ backup. Không gửi F-Droid / Google Play.
