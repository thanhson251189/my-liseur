# Đọc to và audiobook

Đọc to theo từng câu (TTS), dịch vụ giọng đọc, player/MediaSession chạy nền khi tắt màn hình và audiobook tải về máy nghe đồng bộ theo transcript hiệu chỉnh thời gian.

## File chính

- [SpeechService.kt:23-60](../../../app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L23-L60) — interface một dịch vụ giọng đọc: cấu hình được, voice, catalogue, quyền truy cập; flavor quyết định service nào được đưa vào.
- [ReadAloudService.kt:44-63](../../../app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudService.kt#L44-L63) — `MediaSessionService` chỉ chiếu session hiện có và tự dừng khi không còn session.
- [AudioStorage.kt:20-23](../../../app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L20-L23) — lưu trữ bản ghi audiobook đã tải và vị trí nghe trong cache `recordings`.
- [AudioStorage.kt:37-50](../../../app/src/main/kotlin/com/chmouel/liseur/audiobook/AudioStorage.kt#L37-L50) — `activeRecording` là Flow vị trí/bản ghi đang nghe, key hoá bằng SHA-256.

## Ranh giới và luồng

- Phân vai ba thư mục: `tts/` là engine/session/player, `readaloud/` là feature mặt hướng reader (bookmark lời nói, checkpoint), `audiobook/` là file/thuật toán bản ghi.
- Dịch vụ giọng gồm device TTS, server OpenAI-compatible/Gradium trong `tts/` và Gemini chỉ ở flavor play ([flavors.md](flavors.md)); android không có service thì session dừng thay vì crash ([ReadAloudService.kt:56-63](../../../app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudService.kt#L56-L63)).
- Nguồn bản ghi đi qua `RemoteRouter.audiobooksFor(kind)` ([RemoteRouter.kt:72-74](../../../app/src/main/kotlin/com/chmouel/liseur/data/remote/RemoteRouter.kt#L72-L74)) nên reader không biết server nào phát hành âm thanh.
- [EmbeddedNarration.kt:32](../../../app/src/main/kotlin/com/chmouel/liseur/audiobook/EmbeddedNarration.kt#L32) & [EmbeddedNarration.kt:160](../../../app/src/main/kotlin/com/chmouel/liseur/audiobook/EmbeddedNarration.kt#L160) — biên dịch và phát giọng đọc nhúng trong EPUB 3 (Media Overlays) qua Media3, có lưu đệm audio/lịch phát giữa các lần mở app (`AppContainer.recordings`: [AppContainer.kt:1367-1385](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L1367-L1385)).
- Tốc độ đọc fork có hook riêng trong `mytts/` ([fork-features.md](fork-features.md)), gọi từ `ReadAloudPlayer.SpeedButton` ([ReadAloudPlayer.kt:733-736](../../../app/src/main/kotlin/com/chmouel/liseur/tts/ReadAloudPlayer.kt#L733-L736)) thay cho bảng tốc độ upstream, không sửa cứng tốc độ trong engine gốc.

## Quy ước riêng

- Câu là đơn vị đọc: tokenizer giới hạn độ dài nằm trong `tts/BoundedSentenceTokenizer.kt`, không đọc cả đoạn dài một hơi.
- Vị trí nghe lưu cục bộ trên máy; bookmark lời nói đi qua danh sách bookmark và liseur-sync, tách khỏi bookmark trang ([ReaderActivity.kt:117-120](../../../app/src/main/kotlin/com/chmouel/liseur/reader/ReaderActivity.kt#L117-L120) cho thấy volume key đổi nghĩa khi đang đọc to).

## Khi nào cần đụng module này

- Thêm giọng đọc/server mới: implement `SpeechService` trong `tts/` và đăng ký qua flavor ([flavors.md](flavors.md));
  interface bắt buộc có `configured`, `voice` và `catalogue` ([SpeechService.kt:42-72](../../../app/src/main/kotlin/com/chmouel/liseur/tts/SpeechService.kt#L42-L72)).
- Sửa điều khiển phát nền/thông báo: `ReadAloudService` chỉ chiếu session, đừng phát nhạc trực tiếp trong reader.
- Sửa tải/xoá bản ghi audiobook: `audiobook/`; xoá sách phải quên file ghi theo sách ở tầng lưu trữ dùng chung.
- Sửa tốc độ giọng đọc của fork: hook `mytts/` ở [fork-features.md](fork-features.md), không đổi engine gốc.

- Sửa bookmark lời nói: nằm ở `readaloud/`, đừng ghi vào bảng bookmark trang trong DB reader.
- Sửa tua/chuyển chương khi nghe bản ghi: thuật toán khoảng nghe nằm trong `audiobook/`, player chỉ phát theo nó.

- Sửa hẹn giờ ngủ: thuộc session ở `tts/`, khi hết giờ phải dừng phát chứ không chỉ tắt màn hình reader.
- Sửa hàng đợi câu sắp đọc (prefetch): nằm trong `tts/`; không tải giọng của dịch vụ khác khi session đã chốt.
- Sửa checkpoint nghe lại sau tạm dừng: ở `readaloud/`, dùng chung với ngữ cảnh mở lại sách đang nghe.

## Module liên quan

- [reader.md](reader.md), [data-remote-sync.md](data-remote-sync.md), [flavors.md](flavors.md)
