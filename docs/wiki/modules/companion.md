# Reading Companion

Trả lời hỏi đáp về nhân vật/sự kiện, tóm tắt (recap) chương và Codex quan hệ nhân vật từ các đoạn trong sách trước vị trí đang đọc.

## File chính

- [CompanionService.kt:22-40](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt#L22-L40) — interface dịch vụ companion: server người dùng kê hoặc Gemini ở bản Play, giới hạn lượng text mỗi request.
- [CompanionStore.kt:385-397](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L385-L397) — store Room riêng: recap, summary và [CodexStore] nằm trong `CompanionDatabase`, không nhập vào DB thư viện.
- [StoryController.kt:30-35](../../../app/src/main/kotlin/com/chmouel/liseur/companion/StoryController.kt#L30-L35) — controller cho tab Story (dòng nhân vật/sự kiện theo chương).
- [CompanionStore.kt:286-300](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L286-L300) — khai báo `CompanionDatabase` tách biệt với `LiseurDatabase` chính.

## Ranh giới và luồng

- Companion dùng chung tầng chat với dịch thuật: `CompanionService.chat` trả chat theo choice đã cấu hình ([CompanionService.kt:39-40](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt#L39-L40)); implementation Gemini ở [flavors.md](flavors.md), server lấy text từ catalog của publication.
- [ListeningRecap.kt:8-33](../../../app/src/main/kotlin/com/chmouel/liseur/companion/ListeningRecap.kt#L8-L33) — chọn độ dài tóm tắt chương khi nghe (`RecapSize`: ngắn/vừa/dài) và tóm tắt phần chương đã nghe.
- Store mở lazy trong `AppContainer` và chỉ dọn (sweep) sách đã rời thư viện ([AppContainer.kt:418-429](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L418-L429)).
- Xoá sách phải xoá recap/codex của sách đó và fence các handle đang mở để reply cũ không ghi lại sau khi xoá ([CompanionStore.kt:380-384](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L380-L384)).
- Recap khi nghe đọc dùng chung đường này: player tạm dừng, gửi text tới vị trí nghe hiện tại; mặt giao tiếp nằm ở module [reader.md](reader.md), phần hỏi đáp/recap ở đây.

## Quy ước riêng

- Giới hạn mỗi request (`CompanionLimits`) tuỳ model: model nhỏ trên máy nhận ít text hơn ([CompanionService.kt:9-17](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt#L9-L17)).
- Backup companion đi kèm backup cài đặt qua `CompanionBackupRepository` ở domain-data, không chép tay file DB.

## Khi nào cần đụng module này

- Sửa cách lưu/xuất recap: `exportRecaps`/`restoreRecaps` chạy trong transaction có khoá ghi
  ([CompanionStore.kt:402-427](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionStore.kt#L402-L427)).
- Sửa giới hạn gửi cho model nhỏ: `CompanionLimits` ([CompanionService.kt:9-17](../../../app/src/main/kotlin/com/chmouel/liseur/companion/CompanionService.kt#L9-L17)).
- Thêm một dịch vụ chat mới: implement `CompanionService` mới; nếu là Gemini thì đặt ở flavor play ([flavors.md](flavors.md)).
- Sửa tab Story/Codex: controller và store của Codex nằm cùng module này, không đẩy xuống `data/`.

- Sửa tóm tắt tự động theo chương: đi qua lịch recap trong module này, không đặt lịch trong reader.
- Sửa backup companion: qua đường backup ở domain-data; store chỉ xuất/nhập qua
  `exportRecaps`/`restoreRecaps` đã nêu ở trên.
- Đổi format recap: tăng hằng format đang dùng thì các bản ghi cũ tự bị coi là lỗi thời khi đọc.

- Đổi mã nguồn passage gửi đi: catalog của publication quyết định đoạn nào được đưa vào prompt.

## Module liên quan

- [reader.md](reader.md), [translate.md](translate.md), [flavors.md](flavors.md), [domain-data.md](domain-data.md)
