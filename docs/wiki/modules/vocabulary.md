# Vocabulary Builder

Lưu từ đã tra trong từ điển kèm đoạn sách xuất xứ, ôn offline theo nhịp ngắt quãng và xuất được sang Anki.

## File chính

- [VocabularyRepository.kt:26-38](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L26-L38) — repository trên Room chính của app, kèm DAO sync và callback báo thay đổi để kích hoạt đồng bộ.
- [VocabularyRepository.kt:38-60](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L38-L60) — `collect` chuẩn hoá từ, chống trùng theo (từ, ngôn ngữ) và ghi trong một transaction.
- [VocabularySchedule.kt:6-23](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L6-L23) — lịch ôn thuần: xếp hạng AGAIN/HARD/GOOD/EASY thành streak và khoảng phút tới lượt.
- [VocabularySchedule.kt:25-37](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L25-L37) — bảng khoảng cách theo streak và mốc đầu ngày theo múi giờ để gom thống kê ngày.

## Ranh giới và luồng

- Từ được thu thập từ lookup trong reader từ điển; mỗi từ giữ occurrence (sách + locator + đoạn) để bấm vào là mở lại đúng đoạn trong reader.
- Đồng bộ từ đi qua peer có hỗ trợ vocabulary: repository gọi `requestFullSync` khi router báo hỗ trợ ([AppContainer.kt:555-565](../../../app/src/main/kotlin/com/chmouel/liseur/AppContainer.kt#L555-L565)); impl phía liseur-sync nằm ở data-remote-sync ([data-remote-sync.md](data-remote-sync.md)).
- Hợp nhất từ giữa các máy dùng luật thuần `VocabularyMerge` ở domain ([VocabularyRepository.kt:3-7](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularyRepository.kt#L3-L7)), không hợp nhất trong UI.

## Quy ước riêng

- Entity/DAO của vocabulary nằm trong chính `LiseurDatabase` ([LiseurDatabase.kt:62-68](../../../app/src/main/kotlin/com/chmouel/liseur/data/db/LiseurDatabase.kt#L62-L68)) nên xoá sách/account phải xử lý cả bảng từ và bảng sync của nó.
- Lịch ôn là hàm thuần không phụ thuộc Android ngoài `java.time` ([VocabularySchedule.kt:1-10](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L1-L10)) — giữ thuần để test JVM trực tiếp.

## Khi nào cần đụng module này

- Đổi nhịp ôn tập: sửa hàm thuần `scheduleVocabulary` ([VocabularySchedule.kt:10-23](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L10-L23))
  và bảng khoảng cách ([VocabularySchedule.kt:25-34](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L25-L34)),
  không sửa rải rác trong màn hình ôn.
- Đổi cách thu thập từ: `collect` trong repository, giữ chống trùng theo từ/ngôn ngữ trong transaction.
- Thêm màn hình thống kê/ôn tập mới: nằm trong đúng thư mục `vocabulary/`, mở từ route dùng chung ở app-shell.
- Đổi luật hợp nhất giữa máy: sửa `VocabularyMerge` bên domain-data rồi mới chỉnh repository.

- Sửa xuất Anki/nhắc ôn định kỳ: việc xuất file và worker nhắc nằm trong module này; worker chỉ nhắc,
  không tự sửa lịch ôn.
- Sửa hiển thị từ đã học theo ngày: mốc đầu ngày dùng `vocabularyDayStart`
  ([VocabularySchedule.kt:36-37](../../../app/src/main/kotlin/com/chmouel/liseur/vocabulary/VocabularySchedule.kt#L36-L37)).

- Đổi từ điển đích cho từ đã lưu: giữ cùng đoạn nguồn, chỉ thay định nghĩa/bản dịch đã lưu của từ đó.

## Module liên quan

- [reader.md](reader.md), [domain-data.md](domain-data.md), [data-remote-sync.md](data-remote-sync.md)
