# Trình đọc EPUB

Mở EPUB bằng Readium, hiển thị trang, chrome đọc (thanh/khu vực điều khiển), chú thích, bookmark, từ điển inline, Focus Reading và lưu tiến độ.

## File chính

- [ReaderActivity.kt:95-125](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderActivity.kt#L95-L125) — activity đọc: giữ `EpubNavigatorFragment`, tạo ViewModel theo `OpenTarget` đã resolve.
- [ReaderActivity.kt:127-133](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderActivity.kt#L127-L133) — cùng activity tạo `CompanionViewModel` và `CodexViewModel` cho sách đang mở ([companion.md](companion.md)).
- [ReaderViewModel.kt:187](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L187) — ViewModel nhận DAO, `LocalLibraryRepository`, prefs repo, `PositionSyncCoordinator`, publisher vị trí và phát `PositionMove` cho các bước nhảy đồng bộ ([ReaderViewModel.kt:694](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L694)).
- [ReaderScreen.kt:501](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderScreen.kt#L501) — composable màn hình đọc: nhận `Publication`, locator khôi phục và `EpubPreferences` đã snapshot khi build navigator.
- [ReadingStateMerge.kt:229-246](../../../app/src/main/kotlin/com/chmouel/liseur/domain/ReadingStateMerge.kt#L229-L246) — hợp nhất trạng thái đọc nằm ở domain, reader chỉ gửi trạng thái cục bộ qua publisher.

## Ranh giới và luồng

- Vị trí đọc là Readium locator; lưu/xoá bookmark phải so locator, không so số trang làm tròn.
- Reader là nơi nối nhiều feature: companion, dịch trang ([translate.md](translate.md)), đọc to ([read-aloud.md](read-aloud.md)) và hook fork đều vào qua activity/ViewModel này.
- Hook fork được gom vào file riêng gọi một lần từ reader — ví dụ `WebNovelFeature.wrap` trả `null` ngay cho sách thường để hành vi gốc nguyên vẹn ([WebNovelFeature.kt:9-24](../../../app/src/main/kotlin/com/chmouel/liseur/mywebnovel/WebNovelFeature.kt#L9-L24)), còn sửa chữ bọc container khi mở sách ([TextFixFeature.kt:30-48](../../../app/src/main/kotlin/com/chmouel/liseur/mytextfix/TextFixFeature.kt#L30-L48)).
- **Không** gọi mạng trực tiếp trong các bước đo/length của container tùy chỉnh; xem bẫy đã ghi trong `MY_CHANGES.md`.
- Dịch tên chương trong **Chuyển đến**/**Mục lục** (`mychaptertitles`): logic ở package riêng `mychaptertitles/` (giữ đúng mã ngôn ngữ sách ngoài `{zh, ja, en, vi}` qua `sourceTagOverride` và không dịch `"und"`); hook tại [GoToSheet.kt:181-306](../../../app/src/main/kotlin/com/chmouel/liseur/reader/chrome/GoToSheet.kt#L181-L306), [ContentsScreen.kt:164-170](../../../app/src/main/kotlin/com/chmouel/liseur/reader/chrome/ContentsScreen.kt#L164-L170), `GoToQuestions.bookLanguage` ở [GoToPage.kt:38-39](../../../app/src/main/kotlin/com/chmouel/liseur/reader/progress/GoToPage.kt#L38-L39) và [ReaderViewModel.kt:2885](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderViewModel.kt#L2885).
- Thư mục con bám theo việc: `chrome/`, `annotations/`, `dictionary/`, `focus/`, `footnotes/`, `progress/` — thêm tính năng đọc mới đặt vào đúng thư mục việc đó thay vì phình `ReaderScreen.kt`.
- Trang dịch + nghe bản dịch: `shouldDetachFollow` bỏ qua emission reflow của trang dịch ngay sau `TranslatedPages.follow` rewrite (dùng `!event.localJump` theo upstream `v0.40.0`: [ReadAloudAway.kt:47-62](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReadAloudAway.kt#L47-L62)); `shouldReturnToVoiceOnWake` đưa trang về câu đang nghe khi `ON_START`/`ON_RESUME`, kể cả lúc đã dừng bằng tai nghe khi màn hình tắt ([ReadAloudAway.kt:26-39](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReadAloudAway.kt#L26-L39)).
- Song ngữ theo đoạn & chọn cặp thủ công: `bilingualLayout` gom nguyên đoạn gốc ở trên và ghép câu dịch ở dưới, tránh lặp đuôi câu vắt qua thẻ inline ([PageSwaps.kt:164-209](../../../app/src/main/kotlin/com/chmouel/liseur/reader/PageSwaps.kt#L164-L209)); menu `⋮ → Dịch` mở `PageTranslationStartSheet` qua [ReaderTranslateMenu.kt:48-66](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderTranslateMenu.kt#L48-L66).

## Quy ước riêng

- `ReaderScreen.kt` rất lớn và sát giới hạn method 64 KB của JVM: mỗi tính năng fork chỉ thêm tối thiểu một lời gọi vào đây, logic nằm ở file hook riêng (đã ghi trong `MY_CHANGES.md`).
- Thao tác vị trí phải refresh nơi đang cuộn trước khi hành động, vì locator của Readium có debounce và trễ hơn thao tác.
- Chrome theo theme trang; inset và page-turn override giữ trong helper reader hiện có, không tự chế flow trang mới.

## Khi nào cần đụng module này

- Sửa thanh điều khiển/nút bấm trong lúc đọc: thư mục `chrome/`; sửa ghi chú/bookmark: `annotations/`.
- Sửa tra từ tại chỗ: `dictionary/`; sửa chế độ một-câu-một-lần: `focus/`; sửa chú thích cuối trang: `footnotes/`.
- Sửa cách tính/hiển thị tiến độ và lưu vị trí: `progress/` cùng publisher ở `sync/` bên data-remote-sync.
- Sửa mở sách từ file ngoài app: `OpenTarget` được resolve trước khi tạo ViewModel để vị trí gắn đúng kệ
  ([ReaderActivity.kt:135-151](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderActivity.kt#L135-L151)).
- Thêm hook fork mới: tạo file hook trong hộp của feature rồi chỉ gọi một lần từ activity/ViewModel,
  giữ `ReaderScreen` nguyên trạng càng nhiều càng tốt.

- Sửa đồng bộ vị trí ngay trong lúc đọc: publisher/coordinator ở data-remote-sync, reader chỉ phát tín hiệu.

## Module liên quan

- [app-shell.md](app-shell.md), [companion.md](companion.md), [translate.md](translate.md), [read-aloud.md](read-aloud.md), [fork-features.md](fork-features.md)
