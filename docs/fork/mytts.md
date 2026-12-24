# mytts — tốc độ đọc 0,5×–3× bước 0,1

Tính năng fork: nút tốc độ trong trình đọc to thành tiếng (và audiobook).

> **Không có công tắc bật/tắt riêng** (ngoại lệ có chủ đích với quy tắc toggle
> trong `AGENTS.md`): mytts thay trực tiếp nút/thanh tốc độ của upstream bằng
> trải nghiệm người dùng chọn; gỡ bằng cách xóa `mytts/` + 4 hook (mục Gỡ bỏ).

> **20/12/2026 — đã khôi phục sau khi dùng thử bản gốc.** Gộp upstream 20/12/2026
> bỏ tạm `mytts` để dùng thanh trượt 0,75×–3× bước 0,05 của upstream
> (`AudiobookSpeedSheet`), nhưng dùng thật trên `v0.39.0-fork.17` thấy không hợp:
> thiếu dải 0,5×–0,7×, bước 0,05 và nút/chu kỳ bản gốc không quen. Đã khôi phục
> nguyên module (`MyReadAloudSpeed.kt`, test, chuỗi `read_aloud_speed_button` ở 10
> locale) và gắn lại 4 hook lên code hợp nhất mới — xem bảng dưới. `AudiobookSpeedSheet`
> của upstream vẫn nằm trong cây nhưng không còn đường nào mở tới.

## Vấn đề với bản gốc

Upstream chỉ cho 6 mức: 0,75 / 1 / 1,25 / 1,5 / 1,75 / 2 (danh sách cứng
`ReadAloudSpeed.STEPS`, hiển thị dạng menu thả). Muốn chậm hơn 0,75× hay
nhanh hơn 2× là hết đường; muốn tinh 1,3× cũng không có.

## Cách làm của fork (module tách riêng)

Toàn bộ logic nằm trong `app/src/main/kotlin/com/chmouel/liseur/mytts/`:

- `MyReadAloudSpeed.kt` — đối tượng tốc độ của fork:
  - `STEPS = (5..30).map { it / 10f }` → 0,5×…3,0× bước 0,1 (26 mức, dựng
    từ số nguyên để mỗi giá trị đúng tuyệt đối, không lệch 1 ulp).
  - `of()` làm tròn về mức gần nhất (giá trị backup cũ/edited vẫn chạy),
    `next()` cho nút chu kỳ tốc độ trên tai nghe xoay qua các mức chuẩn
    (`0.8×, 1×, 1.2×, 1.5×, 1.8×, 2×, 2.5×`), `number()`/`commandLabel()`
    in theo locale (`0,5` ở tiếng Pháp…), `minimum()` cho ngân sách stall.
  - `MySpeedButton` — nút tốc độ có **icon Speed + số `1×`**, mở DropdownMenu
    của app; contentDescription đọc "Reading speed: 1×" và tiêu đề menu là "Reading speed".
    Bên trong là **thanh trượt** 0,5→3 bước 0,1 đủ rộng kèm nút `-`/`+`
    (chỉ ghi `setSpeed` khi nhả tay ở `onValueChangeFinished` hoặc khi đóng menu
    để kéo mượt không giật) và 4 nút nhanh 0,8× / 1× / 1,5× / 2×. Nhảy 26 dòng
    danh sách sẽ tràn màn hình nên đổi sang trượt.
- Test JVM: `app/src/test/kotlin/com/chmouel/liseur/mytts/MyReadAloudSpeedTest.kt`
  (dải, làm tròn, chu kỳ, định dạng locale).

Tốc độ áp dụng bằng `AudioTrack.playbackParams.setSpeed` — Android hỗ trợ
0,25×–4× và giữ nguyên cao độ, nên 0,5→3 chạy thật, không phải giả lập.

## Chỗ nối vào code gốc (đều đánh dấu `Fork hook`)

Code gốc `tts/ReadAloudSpeed.kt` **giữ nguyên, không dùng tới** — chỉ 4 file
khác nối lại về phía module, tổng 6 dòng đổi hướng:

| File | Nối gì |
|---|---|
| `tts/SpeechReadAloud.kt` | `speed` (nhánh đọc từ settings) và `setSpeed` dùng `MyReadAloudSpeed.of`; giữ nguyên `pendingSpeed` chống ghi đè của upstream |
| `tts/ReadAloudPlayer.kt` | thân `SpeedButton` (1 định nghĩa duy nhất, dùng chung cho `ListeningPlayer` lẫn hàng công cụ đọc to) gọi `MySpeedButton(feature, audiobook = audio != null)`, thay cả sheet/menu tốc độ của upstream |
| `tts/ReadAloudService.kt` | nút chu kỳ tốc độ: `MyReadAloudSpeed.next` (thay `nextReadAloudSpeed`); nhãn MediaSession: `commandLabel` (thay `formatSpeedCommandLabel`) |
| `tts/PcmOutput.kt` | ngân sách thời gian stall chia theo `minimum()` (0,5 thay `ReadAloudSpeed.MIN`) |

## Gỡ bỏ

Xóa hộp `mytts/` + test, rồi xóa các khối `Fork hook` trong 4 file trên
(khôi phục 6 dòng gốc theo comment ngay cạnh). Upstream `ReadAloudSpeed.kt`
vốn không bị sửa nên không cần làm gì.

## Đã kiểm tra

- Merge upstream `v0.39.0` (17/12/2026): upstream tách focus reading khỏi read
  aloud và dựng lại hàng công cụ của player; cả hai chỗ gọi `SpeedButton` nay là
  `MySpeedButton`, các chỗ nối còn lại giữ nguyên. `assemblePlayDev`,
  `lintPlayDebug` và `assembleFossDebug` pass.

- Test JVM: `testPlayDebugUnitTest --tests "com.chmouel.liseur.mytts.*"` +
  2 lớp test tốc độ gốc (vẫn đậu, chứng code gốc còn nguyên nghĩa).
- Khôi phục 20/12/2026: gắn lại 4 hook lên trình nghe hợp nhất (upstream 39 commit);
  `testPlayDebugUnitTest --tests "com.chmouel.liseur.mytts.*" --tests "com.chmouel.liseur.tts.*"`
  → BUILD SUCCESSFUL; lint + 2 bản release qua hook pre-push.
- Máy thật (Oppo Android 16, 12/2026): kéo thanh trượt đổi tốc độ tức thì,
  nút nhanh và chu kỳ tai nghe chạy đúng — người dùng xác nhận.

## Lưu ý đo được

- `of(0.94f)` = 0,9 chứ không phải 1,0: 0,94 cách 0,9 đúng bằng cách 1,0 ở
  khoảng nửa bậc, `minBy` lấy phần tử đầu (0,9). Không phải bug — chỉ là
  quy ước làm tròn khi đúng giữa hai bậc.
- Giá trị lưu trong settings là số thật (`readAloudSpeed`), nên người dùng
  bản cũ với 1,25× tự động được làm tròn xuống 1,2× — không vỡ backup.

## Bug đã phát hiện và cách sửa (12/2026)

| Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
|---|---|---|
| Kéo nhanh thanh trượt tốc độ đọc bị khựng hoặc giật lùi | Gọi `scope.launch { feature.setSpeed(...) }` ghi DataStore liên tục ở mỗi nấc `onValueChange` | Giữ state tạm `dragging` khi đang kéo và chỉ gọi `feature.setSpeed(...)` ở `onValueChangeFinished` (và khi bấm nút nhanh `1×`/`1.5×`/`2×`) (`MyReadAloudSpeed.kt`) |
| Kéo dở thanh trượt rồi bấm ra ngoài làm mất tốc độ vừa chọn; giá trị `NaN`/vô cực làm sai `of()` | Menu đóng không commit `dragging`; `of()` không kiểm tra `isFinite()` | Commit giá trị `dragging` còn dở khi `onDismissRequest`; trả `DEFAULT` nếu `!stored.isFinite()` (`MyReadAloudSpeed.kt`) |
| Bấm nút chu kỳ tai nghe phải đi qua tới 26 mức; UI thiếu bước tinh chỉnh nhanh và TalkBack chưa đọc trạng thái | `next()` xoay toàn bộ `STEPS`; chỉ có Slider; dùng `Locale.getDefault()` trong Compose | Dùng `CYCLE_STEPS` 7 mức (`0.8×..2.5×`) cho `next()`; thêm nút `-`/`+` `0.1×`, tô nổi preset đang chọn (`0.8×, 1×, 1.5×, 2×`), thêm `stateDescription` TalkBack và dùng `LocalLocale.current.platformLocale` (`MyReadAloudSpeed.kt`, `MyReadAloudSpeedTest.kt`) |

- **Cập nhật UX (18/12/2026)**: thêm icon `Speed` trước số tốc độ trên nút, nhãn trợ năng `read_aloud_speed_button` ("Reading speed: %1$s") và tiêu đề "Reading speed" trong menu; đã thêm chuỗi mới vào đủ 10 `strings.xml`.

## Bất biến cần giữ (tránh lặp lỗi)

- `MySpeedButton` giữ state tạm khi kéo (`dragging`) và chỉ gọi `feature.setSpeed(...)` ghi DataStore ở `onValueChangeFinished`, khi bấm preset/`-`/`+` hoặc khi đóng menu còn `dragging` dở để thanh trượt vừa mượt vừa không rơi mất lựa chọn.
- `MyReadAloudSpeed.of()` luôn chặn `!stored.isFinite()` trước khi làm tròn về `STEPS`, và dùng `LocalLocale.current.platformLocale` bên trong `@Composable`.

## Vá lỗi rà soát 21/12/2026 (nhóm trung bình)

- `MySpeedButton(feature, audiobook)` dùng `audiobook_speed` cho audiobook, `read_aloud_speed` cho đọc to (như upstream); `-`/`+` có `contentDescription` ("Giảm tốc độ"/"Tăng tốc độ"); 4 nút preset xếp trong `FlowRow` để tự xuống dòng ở cỡ chữ lớn; `setSpeed` là hàm đồng bộ nên gọi thẳng, bỏ `scope.launch` (kể cả `onDismissRequest`).
