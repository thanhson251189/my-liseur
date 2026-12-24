# Tính năng MoxhiMT — chi tiết

> **20/12/2026**: engine thuần (`MoxhiBeamSearch`, `MoxhiContext`, `MoxhiConfig`, `MoxhiPolish`, `MoxhiTextConverter`, `MoxhiGlossary`, `MoxhiModelFiles`, `MoxhiTokenizer`) và 6 test tương ứng đã chuyển sang module `:fork-core` (`docs/fork/fork-core.md`); phần còn lại (ONNX, store tải mô hình, service, Compose UI, `MoxhiModelFilesTest`, `MoxhiHtmlConversionTest`…) vẫn ở `:app`. Test engine: `./gradlew :fork-core:testDebugUnitTest --tests "com.chmouel.liseur.mymoxhimt.*"`.

Tính năng dịch Trung→Việt chạy trên máy, kèm song ngữ, nghiêng lời thoại và
đọc phồn thể bằng chữ giản thể. Quy tắc chung của fork và bảng chỗ nối vào
code gốc nằm ở [`MY_CHANGES.md`](../../MY_CHANGES.md).

## Tổng quan: MoxhiMT chạy như thế nào

Có 3 mảnh, tất cả nằm trong thư mục riêng `app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/`:

```
Sách tiếng Trung mở ra
  └─ MoxhiScriptConversion: sách thật sự là phồn thể? → hiện chữ giản thể
        │
        ├─ Đọc sách: trang hiện chữ giản thể (file gốc không đổi)
        └─ Dịch: câu tiếng Trung (giản thể) ──► cắt chữ (tokenizer)
                                              ──► chạy mô hình ONNX (beam search)
                                              ──► ghép chữ thành câu tiếng Việt
Mô hình được tải về từ repo Hugging Face của tác giả khi người dùng bấm tải.
```

## 1. Tải và cập nhật mô hình

File: `MoxhiModelFiles.kt` (khai báo) và `MoxhiModelStore.kt` (tải về).

- Có **bốn bộ mô hình chọn được** (12/2026): `MOXHI60` = bản xuất ONNX
  int8 của `DanVP/MoxhiMT-60` (~87 MB, repo `yennguyen45/moxhimt-60-web`,
  mặc định), `MOXHI30` = bản FP32 gốc `DanVP/MoxhiMT-30-onnx` (~234 MB),
  `HACHIMI30` = bản int8 của `ngocdang83/HachimiMT-30-zh-vi` (~57 MB, repo
  `DanVP/HachimiMT-30-zh-vi-onnx`, nhỏ nhanh nhất), `HACHIMI60` = bản fp16
  của `ngocdang83/HachimiMT-60-QT` (~150 MB, repo `DungxND/HachimiMT-60-QT-ONNX`,
  mô hình cộng đồng ưa chuộng nhất, dịch theo đoạn; KHÔNG dùng thư mục q8 —
  decoder q8 hỏng, xem mục 8).
  Công tắc chọn là danh sách thả ở Cài đặt › hàng MoxhiMT
  (`MoxhiPreferences.modelChoice`, mặc định MOXHI60); mỗi bộ tải về thư mục
  riêng (`model-60`, `model-30`, `model-hachimi30`, `model-hachimi60`) nên
  cài nhiều bộ thì đổi qua lại tức thì, không tải lại.
- Bộ tokenizer 24k của HachimiMT-60-QT **trùng từng byte** với MoxhiMT-60
  (đã đối SHA của file `source.spm`/`target.spm` giữa hai repo), còn repo
  QT không kèm `tokenizer.json` — nên danh sách file của HACHIMI60 lấy
  `tokenizer.json` từ repo moxhimt-60-web, bốn file còn lại từ `fp16/` của
  repo mình, gồm cả `trim_meta.json`.
- Mỗi bộ 4–5 file, lấy ở **commit đã chốt** (`MoxhiModelSet.revision`) chứ không
  theo nhánh `main`: `config.json`, `tokenizer.json`, hai đồ thị ONNX, và riêng
  HACHIMI60 thêm `trim_meta.json` (bảng ánh xạ từ vựng cắt) — tên file khác nhau
  giữa các bộ nên code gọi theo VAI TRÒ (`encoderOf`/`decoderOf`), không gọi tên
  chữ. Mỗi file còn mang `sha256` + `size` của bản đã kiểm (12/2026):

  | Bộ | Repo | Commit chốt |
  |---|---|---|
  | MOXHI60 | `yennguyen45/moxhimt-60-web` | `907cfd51a52aaaac6323fa8bd749aeb00020c2f3` |
  | MOXHI30 | `DanVP/MoxhiMT-30-onnx` | `d075b5cf2fbde5a458577bcb7eb16878456374ba` |
  | HACHIMI30 | `DanVP/HachimiMT-30-zh-vi-onnx` | `119842e40220585a54f943ca494ddfc89edf0df5` |
  | HACHIMI60 | `DungxND/HachimiMT-60-QT-ONNX` | `aeffd97762af7268082d88b58995929b7375d08d` |

  SHA của đồ thị ONNX lấy từ `lfs.oid` mà Hugging Face báo về cho file; SHA của
  `config.json`/`tokenizer.json`/`trim_meta.json` (file git thường) thì tự tải về
  và tính. Đã đối chiếu: cả 17 file `.meta` trên máy thật khớp bảng này từng chữ,
  nên người dùng cũ **không phải tải lại** sau khi nâng cấp app.
- Nơi lưu: `noBackupFilesDir/mymoxhimt/<model-60|model-30|model-hachimi30|model-hachimi60>/`
  (không vào sao lưu). Mỗi file tải xong có 1 file `.meta` ghi kích thước và
  SHA-256 lúc tải (bản app cũ còn ghi `etag` — parser bỏ qua dòng lạ nên đọc
  được cả record cũ). Hai dọn đường mòn một lần lúc mở app: thư mục `fp32` cũ bị
  xóa, thư mục `model` cũ (bản 60 đơn bộ) được đổi tên thành `model-60`.
- Cách tải (quan trọng nhất là không bao giờ làm hỏng bản cũ):
  1. Tải từng file vào thư mục tạm `staging/` trước, ghi SHA-256 trong lúc tải.
  2. File nào tải thiếu (lệch kích thước khai báo) thì báo lỗi, dừng ngay.
  3. **Digest phải khớp chữ ký đã chốt**: lệch thì xóa file tạm và tải lại một
     lần nữa (CDN hỏng ăn nhiều khả hơn repo đổi); vẫn lệch thì báo
     `MoxhiChecksumMismatch` — bytes chưa kiểm chứng không bao giờ vào tới thư mục
     mô hình, và UI nói rõ "không đúng mô hình app được dựng cho" chứ không phải
     "kiểm tra mạng".
  4. Chỉ khi **đủ mọi file** nguyên vẹn và khớp mới thay bản cũ (backup cả file
     chính lẫn `.meta` sang `.bak`/`.meta.bak`, ghi `.meta` qua `.meta.part` rồi
     xóa backup sau khi swap xong hết; đầu `downloadMissing` tự dọn `.bak` và
     `.meta.part` mồ côi nếu lần trước process chết giữa chừng). Đang tải dở mà
     mất mạng/hủy thì bản cũ vẫn dùng được. WakeLock của `MoxhiDownloadService`
     đặt ở mức 6 giờ (`WAKE_LOCK_TIMEOUT_MS`), khớp giới hạn `dataSync` Android 15.
- Cách biết repo có mô hình mới: `MoxhiUpdates.drifted` hỏi danh sách file của
  nhánh `main` (`GET /api/models/<repo>/tree/main?recursive=true`, vài KB), so
  `lfs.oid` với SHA đã chốt (file LFS) hoặc `size` (file git thường). Khác thì báo
  "repo có bản mới" — app **không tự tải bản đó**: commit mới phải chạy lại câu mẫu
  của tác giả (`hack/reproducer/moxhi60check`) rồi mới được chốt vào code, và tới
  tay người đọc qua bản cập nhật app. Lý do đổi sang GET: `HEAD /resolve/…` của
  Hugging Face trả 404, nên cách cũ (HEAD từng file, so etag) chưa bao giờ thật sự
  báo được gì.
- Link `/resolve/` của Hugging Face trả về chuyển hướng sang CDN nên bộ tải
  phải đi theo chuyển hướng, và không gửi kèm khóa bí mật nào (không cần khóa).

## 2. Cắt chữ (tokenizer)

File: `MoxhiTokenizer.kt`. Mô hình không đọc chữ trực tiếp, nó đọc dãy mã số.
Phần này dịch hai chiều: chữ Trung → mã số, và mã số → chữ Việt.

Đi từ chữ sang mã số, làm đúng thứ tự của file `tokenizer.json` gốc:

1. **Chuẩn hoá NFKC**: dấu câu toàn khổ trong truyện Trung (như `，`) thành
   dạng nửa khổ (`,`) giống bản gốc của tác giả.
2. **Chia theo khoảng trắng**, rồi thêm ký hiệu `▁` vào đầu mỗi đoạn chữ
   (quy ước SentencePiece: `▁` nghĩa là "chữ bắt đầu ở đây").
3. **Gộp BPE**: bắt đầu từ từng chữ một, lặp đi lặp lại việc gộp cặp chữ
   kề nhau theo bảng `merges` (22.585 cặp, gộp từ hạng thấp nhất trước)
   cho tới khi không gộp thêm được nữa.
4. **Chữ lạ ngoài từ vựng**: tách thành từng byte UTF-8, ký hiệu `<0xE7>`...
   (byte-fallback) — nhờ vậy ký tự hiếm không bị mất thành dấu ``.
   Nếu tắt byte-fallback thì thành `<unk>`.
5. Thêm mã kết thúc `</s>` ở cuối câu (đúng như post-processor của file gốc,
   file này không thêm mã bắt đầu).

Đi từ mã số về chữ: dừng ở `</s>`, bỏ qua `<pad>`/`<s>`, `<unk>` thành ``,
các byte lẻ ghép lại rồi giải mã UTF-8, ký hiệu `▁` đổi thành khoảng trắng,
bỏ đúng 1 khoảng trắng đầu câu.

Đã đối chiếu với tokenizer tham chiếu của tác giả trên file thật:
mã số khớp 100% ở 4 câu mẫu (gồm câu lẫn tiếng Anh).

## 3. Chạy mô hình ONNX — dịch theo câu

File: `MoxhiConfig.kt` (đọc số liệu trong `config.json`),
`MoxhiOnnxTranslator.kt` (chạy mô hình), `MoxhiBeamSearch.kt` (mục 4).

Quyết định **dịch theo câu**, không dịch theo đoạn, vì:

- Mô hình được học từ các cặp câu Trung–Việt ngắn.
- Mô hình chỉ "nhìn" được tối đa 512 vị trí một lần; đoạn dài sẽ bị sót.
- App gốc cũng chia sẵn theo câu khi dịch trang, và lưu cache theo câu
  nên câu nào lỗi dịch lại câu đó.
- Nhược điểm đã chấp nhận: mất mạch nối giữa các câu (ví dụ đại từ dễ đoán sai).

Luồng chạy một câu:

1. Cắt câu thành mã số (mục 2). Câu dài quá 512 mã số bị cắt còn 511 + mã kết thúc.
2. Chạy **encoder một lần duy nhất** cho cả câu, được kết quả "đã hiểu câu"
   (`last_hidden_state`) dùng chung cho mọi bước sau.
3. Chạy **decoder** từng bước để đoán từng mã số tiếng Việt kế tiếp.
   Mỗi bước cho đủ **toàn bộ tiền tố đã đoán từ đầu** (tính lại từ đầu),
   không dùng bộ nhớ đệm (cache) của mô hình. Lý do thực tế: với bản xuất
   FP32 cũ đã thử trên máy tính — nhánh cache của nó cho kết quả
   sai/liên tục lặp (đầu ra encoder-KV có hình dạng hỏng `0×8×1×56`), còn
   nhánh tính lại cho đúng câu mẫu của tác giả. Với các bản hiện tại
   app tự nhận kiểu đồ thị theo tên đầu vào thật của graph (kiểm bằng
   `hack/reproducer/moxhi60check` trên PC):
   - kiểu **merged** (MoxhiMT-30/60, HachimiMT-30): một graph decoder có
     cờ `use_cache_branch` + các đầu vào `past_key_values.*` — cấp rỗng
     cho lấp chỗ, nhánh off bỏ qua;
   - kiểu **split** (HachimiMT-60-QT): graph `decoder_model.onnx` nhận
     `decoder_input_ids` + ảnh encoder, không có cache; đồ thị này chỉ
     phát ra **5.951 cột logit** đã cắt từ 24.000 — mọi điểm số làm việc
     trên chỉ số cột, mã số thật tra lại qua bảng `keep_ids` của
     `trim_meta.json` (đã xác nhận eos nằm trong bảng, vị trí 2).
   Các đầu vào *past* rỗng
   chỉ để lấp chỗ mà đồ thị merged bắt buộc có, nhánh này bỏ qua giá trị đó.
   Đổi tên đầu vào đều lấy từ tên thật trong file mô hình (kiểm tra lúc chạy thử).
4. Dịch chạy tuần tự, một câu một lúc, trên luồng nền — không chạy song song
   hai lần cùng lúc để khỏi ngốn RAM.
5. Khi bật công tắc **"Translate with the text before"**
   (`MoxhiPreferences.contextWindow`, mặc định **TẮT**), câu trước được nối vào
   đầu nguồn để mô hình đoán đúng chủ ngữ bị tỉnh lược trong chữ Hán:
   - App gốc đã gom sẵn cửa sổ câu trước: `TranslationService.usesContext` →
     `SentenceRequests.context` → `TranslationContext.window`. MoxhiMT chỉ cần trả
     `usesContext = true` là nhận được chuỗi đó, **không phải sửa code gốc**.
   - `MoxhiOnnxTranslator.jointSource` giữ lại **vài câu cuối vừa chỗ 512 vị trí**
     (trừ phần câu đang dịch và `MoxhiContext.RESERVE` = 8 mã số). Cắt từ ĐẦU cửa sổ,
     không cắt từ đuôi: `boundToPositions` giữ N mã số đầu tiên, nối mù là câu cần
     dịch bị chặt mất đuôi.
   - Câu trả lời được tách lại bằng `MoxhiContext.sentences` và chỉ lấy **phần cuối**
     khi số phần khớp đúng số câu đã gửi. Lệch số là mô hình gộp hoặc nuốt câu →
     **chạy lại riêng câu cần dịch** (thà dịch thiếu mạch còn hơn hiện chữ của câu khác).
   - Bật công tắc đổi luôn định danh cache (`-ctx1` trong
     `MoxhiTranslationService.model`) và `ReaderScreen` chạy lại dịch trang, nên
     không bao giờ thấy lẫn bản dịch có mạch và không mạch.
   - Giá phải trả: một câu có thể tốn hai lượt chạy khi tách hỏng. Logcat tag
     **`moxhi-run`** ghi mỗi câu một dòng (`set=… ms=… src=… ctx=… joint=… rssKb=…`),
     nên tỷ lệ tách hỏng và tốc độ từng bộ đo được ngay, không cần nối gì thêm.
   - **Đo trên máy thật (12/2026): mặc định vẫn TẮT.** Nút "Speed test" chạy danh sách
     cố định qua cả bốn bộ trên Samsung SM-G991B (Exynos 2100, Android 15, bản dev
     0.37.0-dev), trung vị thời gian một câu:

     | Bộ | Một mình (lần 1 / lần 2) | Kèm ngữ cảnh (lần 1 / lần 2) | Câu từ chối tách |
     |---|---|---|---|
     | MoxhiMT-60 | 1,97 / 2,00 s | 4,70 / 4,75 s | 7/16 |
     | MoxhiMT-30 FP32 | 4,38 / 4,25 s | 7,09 / 7,18 s | 11/16 |
     | HachimiMT-30 | 3,20 / 3,23 s | 5,00 / 5,01 s | 9/16 |
     | HachimiMT-60-QT | 2,81 / 2,91 s | 4,49 / 4,56 s | 12/16 |

     Hai lần chạy cách nhau 13 phút trên cùng máy, lệch ~3% — đủ ổn để bốn dòng mô tả
     trong app ghi một con số tròn. (Lần đo trước đó ra số nhỏ hơn hẳn vì danh sách khi ấy
     mới có 12 câu ngắn; bốn câu dài thêm vào sau này kéo trung vị lên, nên số cũ **không**
     so được với số mới — đổi danh sách câu là đổi luôn thước.)

     Phép thử quyết định là câu cố tình tỉnh lược chủ ngữ ("沉吟片刻，缓缓开口说道…"
     đứng sau "叶尘闻言，眉头微微皱起。"): chạy **một mình** ra "Trầm ngâm giây lát,
     chậm rãi mở lời: …" (đúng, chỉ thiếu chủ ngữ); chạy **kèm câu trước** thì mô hình
     gộp hai câu và phần đuôi cắt giữa lời trích dẫn. Luật nhận mới (mục dưới) từ chối
     cái đuôi ấy và dịch lại một mình, nên kết quả cuối cùng vẫn là bản không ngữ cảnh
     nhưng tốn thêm ~2 giây. Trên họ Marian 60M này, ngữ cảnh **không** sửa được đại từ;
     nó chỉ làm trang dịch chậm gấp đôi và phí thêm ~1/3 số câu. Muốn thử thì bật, đọc
     kết quả trên máy của mình rồi tắt.
   - **Luật nhận đuôi (`MoxhiContext.tail`, 12/2026)**: số phần phải khớp số câu đã gửi,
     phần đuôi phải có chữ, và phải **kết thúc bằng dấu chấm câu** (kể cả dấu đóng ngoặc).
     Hai điều sau sinh ra từ chính phép thử trên máy: đuôi "“" trơ trọi và đuôi
     "…mở lời: “Chuyện" là hai bản dịch hỏng lọt qua luật cũ.
   - **Đồ thị merged không đánh giá được trên PC.** `ContextProbe.java`
     (`hack/reproducer/moxhi60check/`) nạp đúng hai đồ thị merged bằng ONNX Runtime
     desktop 1.32.0 — int8 MoxhiMT-60 cho ra toàn dấu gạch, FP32 MoxhiMT-30 cho câu lặp —
     trong khi **cùng file đó** chạy trên điện thoại trả đúng câu mẫu của tác giả ("Hắn
     ngẩng đầu lên, nhìn thấy Kiếm Trủng dưới ánh trăng."). Mọi kết luận về cách đồ thị
     merged lượng tử hóa vì thế chỉ lấy từ máy thật.

## 4. Beam search: cách chọn câu dịch hay nhất

File: `MoxhiBeamSearch.kt`, dùng trong `MoxhiOnnxTranslator.kt`.

Cách cũ (greedy) chỉ giữ 1 ứng viên: mỗi bước chọn đúng chữ có điểm cao nhất
rồi đi tiếp — sai một chữ đầu là cả câu trôi theo, và dễ lặp nguyên cụm.

Beam search giữ **4 ứng viên** cùng lúc, đúng như hướng dẫn của tác giả
(`num_beams=4`):

1. Bắt đầu với 1 ứng viên rỗng, điểm 0.
2. Mỗi bước: chạy decoder cho từng ứng viên đang sống, đổi điểm thô của
   24.000 mã số thành log-probability bằng log-softmax ổn định số học
   (trừ giá trị lớn nhất trước khi tính lũy thừa), lấy **4 mã số tốt nhất**
   của mỗi ứng viên để nối thêm vào.
3. Cộng dồn log-probability thành điểm của ứng viên. Ứng viên nào nối
   thêm mã kết thúc `</s>` thì "về đích", không nối thêm nữa.
4. Chỉ giữ 4 ứng viên sống có điểm cao nhất cho bước sau.
5. Dừng khi đã có đủ số ứng viên về đích bằng `MoxhiModelSet.beamWidth` (4
   cho mọi bộ hiện có), hết ứng viên sống, hoặc đủ 128 mã số mới. Lưu ý
   sống còn với đồ thị cắt từ vựng (HachimiMT-60-QT): số beam đang giữ là
   **chỉ số cột** của logit cắt; khi ghép lại thành câu gửi vào decoder
   phải đổi qua `keepIds` về mã thật — bảng nhúng đầu vào vẫn dùng từ vựng
   24k đầy đủ. Quên bước này cho ra tiếng Việt "trôi nhưng sai" đúng như
   README của bản xuất cảnh báo.
6. Chọn ứng viên về đích (hoặc ứng viên sống nếu chưa có ai về đích) có
   điểm **chuẩn hoá theo độ dài** cao nhất: điểm chia độ dài^0.6.

Đánh đổi: chậm hơn greedy vài lần (2 file mô hình chạy lại từ đầu cho từng
ứng viên từng bước), đổi lại ít lặp câu và đúng nghĩa hơn. Từ 12/2026 app
dùng bản lượng tử int8 của MoxhiMT-60 (~87 MB tổng), nhẹ hơn và nhanh hơn
bản FP32 của MoxhiMT-30 (~234 MB) mà mô hình lại to mới hơn.

Định danh cache: `MoxhiTranslationService.model()` trả dấu vân SHA-256 của
file encoder thuộc **bộ đang chọn**, kèm nhãn bộ (`MOXHI60`/`MOXHI30`/
`HACHIMI30`/`HACHIMI60`), số beam (`-beam4`) và nhãn thế hệ giải mã
(`-gN`, chỉ ghi khi N > 1 — cả bốn bộ lên `-g2`, riêng `HACHIMI60` `-g3`:
bump 12/2026 vì câu trả lời giờ qua `MoxhiPolish` sửa dấu câu, bản cache cũ mang
dấu câu hỏng không được quay lại). Ngoài ra `-ctx1` khi bật cửa sổ ngữ cảnh và
`-gl{revision}` mỗi lần người đọc thêm/xóa thuật ngữ (`MoxhiPreferences.termsRevision`).
Đổi
bộ, đổi mô hình trong repo, hay đổi cách giải mã đều đổi định danh — bản
dịch cache cũ (kể cả bản dịch sai thời bug) không bị lấy lại nhầm.

An toàn khi chạy (12/2026): mọi suy luận qua `inference` Mutex của service —
một phiên mô hình chạy mỗi lúc, và phiên cũ **chỉ bị đóng khi đang cầm
lock**, không bao giờ rút database session khỏi câu đang dịch (đóng phiên
giữa lúc là use-after-free trong libonnxruntime, app chết không có stack
Java). `MoxhiOnnxTranslator.close()` cũng khóa theo instance để chờ câu đang
chạy xong. Mọi lỗi bật ra từ mô hình (ONNX, tokenizer, config, file hỏng,
OOM Java) đổi sang `TranslationError.Failed` qua `moxhiFailure()` — khung
dịch và trang chỉ biết mỗi `TranslationError`, để lọt lỗi thô là văng app.

## 5. Nối vào app thành cách dịch MoxhiMT

File: `MoxhiTranslationService.kt`, `MoxhiSettingsRows.kt`, `MoxhiPreferences.kt`.

- Xuất hiện trong danh sách chọn cách dịch sẵn có của app, tên **MoxhiMT**,
  ở cả hai bản `foss` và `play`. Chỉ dịch Trung giản thể → tiếng Việt.
- Chưa tải mô hình: báo "cần tải" và hiện nút tải (cả ở cài đặt lẫn trong
  khung dịch câu). Đã tải: dịch ngay trên máy, không gửi chữ đi đâu.
- Lỗi được đổi sang kiểu lỗi chung của app để khung dịch hiện thông báo
  quen thuộc: chưa tải (`NotDownloaded`), cặp ngôn ngữ không hỗ trợ
  (`Unsupported`), rỗng (`Empty`), mô hình trục trặc (`Failed` — chỉ ghi
  tên loại lỗi, không bao giờ ghi nội dung câu).
- Hàng cài đặt của MoxhiMT gồm: hàng chọn mô hình (**nút thả** danh sách —
  4 tên không xếp nổi thành hàng nút song song, nhất là sau khi dịch), kèm
  dòng mô tả bộ đang chọn (dung lượng, đặc điểm), trạng thái tải, nút
  tải/xóa, tiến độ theo MB, nút kiểm tra cập nhật, nút **Speed test** (đo ms/câu và MB
  trên chính máy này, số liệu cho bảng mô tả ở mục 3), mục **Terms to keep consistent**
  (bảng thuật ngữ của người đọc, xem cuối mục 5), và 4 công tắc ở mục 6–7 cùng
  **cửa sổ ngữ cảnh** (mục 3.5, mặc định tắt).
  Dòng cuối ghi công: DanVP (MoxhiMT, Apache-2.0), ngocdang83 (HachimiMT,
  CC-BY-4.0), yennguyen45 + DungxND (các bản xuất ONNX). Mỗi bộ mô hình tải
  vào thư mục riêng (`model-60`, `model-30`, `model-hachimi30`,
  `model-hachimi60`) nên cài nhiều bộ rồi đổi qua lại không phải tải lại;
  dọn đường mòn: thư mục `fp32` cũ bị xóa, thư mục `model` cũ đổi tên thành
  `model-60` (một lần, lúc mở app).
- **Đổi bộ mô hình (12/2026)**: chọn bộ khác mở hộp thoại xác nhận; bấm
  Switch thì `switchModel()` đổi `modelChoice`, đóng phiên đang giữ, và dọn
  cache câu dịch bằng `SavedTranslations.clear()`. Ngoại lệ: khi máy chưa
  tải bộ mô hình nào (`downloadedSizes` rỗng) thì chọn là đổi ngay, không
  mở hộp thoại (không có gì để dịch/mất cục bộ), nhưng vẫn đi qua đúng
  `switchModel()` nên cache câu dịch vẫn được xóa. Lý do xóa rộng hơn một bộ:
  mỗi câu lưu theo SHA-256 của định danh đã dịch nó, **không thể lần ngược**
  row nào của bộ nào trong shared cache — nên đổi bộ là xóa toàn bộ cache câu
  (không đụng bản dịch cả cuốn đã "kept"). Định danh đã tự đổi theo bộ nên
  cache cũ vốn không được dùng lại; xóa là để giải phóng và để người đọc
  không thấy chữ của mô hình cũ sống lại khi quay về bộ cũ. ReaderScreen
  (Fork hook) cũng theo dõi `modelChoice`: đang dịch trang thì chạy lại ngay,
  trang hiện ra bản dịch của bộ mới thay vì giữ swap cũ.
- **So sánh mô hình (12/2026)**: bôi đen câu/đoạn → khung dịch → nút "Compare
  models" (chỉ hiện khi có ≥2 bộ đã tải). `MoxhiCompare.kt` mở hộp thoại gửi
  cùng đoạn cho `downloadedSets()` qua `translateWith(set, passage)` — bộ nào
  đang chọn thì dùng phiên đang giữ, bộ khác mở phiên tạm rồi đóng ngay; tất
  cả đi qua `inference` nên không bao giờ hai phiên chạy song song. Kết quả
  hiển thị từng bộ (tên + chữ "In use" cho bộ đang chạy + bản dịch nghiêng
  thoại + nút chép), lỗi thì ghi một dòng, không văng gì thêm.

### Sửa dấu câu sau dịch (`MoxhiPolish.kt`, 12/2026)

Đo trên máy thật (bốn bộ × mười sáu câu, xem mục 3) cho thấy mô hình dịch câu dài
**đúng và không lặp**, nhưng khoảng **một câu trên năm** về với dấu câu hỏng. Ba dạng,
sửa hết bằng luật cơ học, không thêm/bớt/chữ nào:

| Hỏng | Ví dụ mô hình trả ra | Sửa thành |
|---|---|---|
| Ngoặc thẳng `"…"` (sách dùng `“…”`) | `nói: "Việc này cần bàn."` | `nói: “Việc này cần bàn.”` |
| Thiếu dấu kết thúc | `…gió cũng không dám thổi nữa` | `…gió cũng không dám thổi nữa.` |
| Mở ngoặc rồi quên nói gì | `…chậm rãi mở lời: “` | `…chậm rãi mở lời:` |

- Dấu thêm vào **lấy theo câu gốc tiếng Trung**: gốc kết `？` thì thêm `?`, `！` thì
  `!`, `。` thì `.`; gốc không có dấu kết thì **không thêm** (đừng bịa dấu chấm cho một
  dòng bỏ lửng). Dấu đặt **bên trong** ngoặc đóng: `Nói: “X.”`.
- Câu cụt giữa thì vẫn để nguyên chỗ cụt: đó là giới hạn của mô hình, app không được
  viết thêm chữ vào.
- Gọi ở `MoxhiTranslationService.translate()` **và** `translateWith()` (khung So sánh
  mô hình + Speed test cũng thấy bản đã sửa). Vì câu lưu cache đổi hình thức nên cả bốn
  bộ bump `gen` — xem mục 4.
- Đo lại trên máy sau khi sửa: **0/64** câu còn ngoặc thẳng hoặc thiếu dấu kết thúc.
  Mỗi lần sửa, app ghi một dòng `moxhi-polish: repaired` (chỉ đếm, **không** ghi chữ của
  sách) nên tỷ lệ này kiểm tra lại được bất cứ lúc nào bằng `make dev-logcat`.
- Ăn theo: `MoxhiDialogueText` tìm cặp ngoặc `“…”` để in nghiêng lời thoại — ngoặc thẳng
  và ngoặc hở chính là lý do vài câu thoại không được nghiêng. Sửa dấu câu làm tính năng
  nghiêng chạy đúng thường hơn.

### Bảng thuật ngữ của người đọc (`MoxhiGlossary.kt`, 12/2026)

Mô hình 60M dịch từng câu độc lập, nên một nhân vật trang 10 là "Diệp Trần" mà trang
300 lại là "trần Diệp", và một thuật ngữ như 剑冢 khi thì ra âm Hán Việt khi thì ra
nghĩa đen. Không cách nào bảo mô hình điều đó, nên app giữ bảng từ điển riêng của
người đọc và vá sau khi dịch.

- **Mỗi mục ba chữ**: `source` (từ trong sách), `found` (dạng mô hình hay viết ra),
  `wanted` (dạng người đọc muốn). `found` **không do app đoán**: khi thêm từ, app hỏi
  chính mô hình một lượt (`learnTerm` → `translateWith(selected, word)`) và ghi lại câu
  trả lời. Vì thế lệnh swap nhắm vào chữ mô hình thật sự viết, không phải chữ app tưởng.
- **Hai dạng bị thay, không phải một** — đây là bài học từ máy thật (12/2026): từ
  "iPhone" hỏi riêng thì mô hình trả `iPhonee`, nhưng nhúng trong câu thì nó viết
  nguyên `iPhone`. Chỉ tin `found` thì luật không bắn (đo được: 0 lần áp dụng). Nên
  `apply` swap cả `found` **lẫn** `source`, dài hơn xét trước.
- **Điều kiện an toàn**: chỉ áp dụng cho câu mà **bản gốc có chứa** `source`; bản dịch
  không có từ đó thì không đụng gì cả. Quét một lượt từ trái sang, thay xong không đọc
  lại vùng đã thay, nên thuật ngữ này không thể phá text do thuật ngữ khác vừa sinh.
- `found` ngắn hơn 2 ký tự bị bỏ (một âm tiết rất dễ là chữ thường tình cờ trùng);
  `source` thì luôn được xét, vì chữ Hán còn sót trong bản tiếng Việt nghĩa là mô hình
  chưa dịch nổi từ đó — vá lại là đúng.
- **Đổi danh mục là đổi cache**: `model()` gắn thêm `-gl{revision}`, bộ đếm tăng mỗi lần
  thêm/xóa; câu lưu trước khi có thuật ngữ đã được trả lời *không có* thuật ngữ nên phải
  dịch lại. `ReaderScreen` (fork hook) cũng theo dõi `termsRevision` để dịch lại trang
  đang đọc ngay.
- Lưu trong `SharedPreferences` "mymoxhimt" key `terms` (mảng JSON), **không** đi vào sao
  lưu/đồng bộ settings — đây là dữ liệu của fork, bản gốc không cần biết.
- Chưa làm (và nên làm sau): tự phát hiện tên riêng từ sách rồi gợi ý, áp theo từng
  quyển thay vì toàn cục, và cho phép nhập danh sách từ file.

## 6. Hiện thị song ngữ và in nghiêng hội thoại

- **Song ngữ trong khung dịch**: khung dịch của app gốc vốn đã hiện câu gốc ở
  trên (nhỏ, nghiêng, mờ), bản dịch ở dưới. Yêu cầu chốt: khung dịch **luôn
  luôn** song ngữ ở chế độ này, bất kể công tắc — công tắc "Show the original
  sentence" của fork (mặc định bật) chỉ điều khiển dịch cả trang (mục dưới).
- **In nghiêng hội thoại trong khung dịch**: `MoxhiDialogueText.kt` tìm các
  khoảng chữ nằm trong cặp ngoặc `"..."`, “...”, 「...」, 『...』 (kể cả dấu
  ngoặc). Ngoặc không có cặp đóng thì bỏ qua, không in nghiêng cả câu.
  Khung dịch giữ đúng phông Literata của giao diện và chỉ truyền face thường
  (`fonts/Literata.ttf`, không kèm face nghiêng) qua helper
  `moxhiDialogueItalicFamily()`; `SpanStyle(fontStyle = Italic, fontFamily = …)`
  để Android tự tổng hợp nét nghiêng từ chính glyph Literata (21/12/2026, thay
  cho `Inter-Italic` trước đây — không đổi sang font khác). Lý do không dùng
  `Literata-Italic.ttf`: chỉ nghiêng -2° (gần như thẳng) và thiếu chữ `ủ`.
  `MoxhiCompare` dùng phông hiện tại của dòng (không truyền family) khi bật
  công tắc, và khi tắt thì không in nghiêng nữa (trước đây luôn tô Italic).
  Nút chép kết quả vẫn chép chữ thuần, không kèm định dạng.
- **Thoại trên trang dịch — nghiêng thật bằng phần tử DOM (mặc định tắt)**:
  cờ `italic` đi kèm swap (chỉ MoxhiMT khi công tắc *"Italicize dialogue on
  translated pages"* bật — đọc từ `MoxhiPreferences.italicDialogue`, mặc định
  **false**), xuống JS qua `sync()`. Sau mỗi đợt áp swap, `italiciseDialogue()`
  quét cặp ngoặc trong phần dịch (chỉ phần sau `\n` nếu song ngữ) rồi bọc từng
  khoảng bằng span nghiêng. **Công thức nghiêng chọn theo phông đang đọc**
  (`italicStyleFor`): mặc định chỉ đặt `font-style: italic !important` — đoạn
  thoại **theo đúng phông người dùng chọn** (phông có mặt nghiêng thật thì dùng,
  không có thì trình duyệt tự xiên). Hai phông bundled có mặt nghiêng không dùng
  được cho tiếng Việt (`Literata` nghiêng chỉ -2°, nhìn như thẳng; `Atkinson
  Hyperlegible` mặt nghiêng thiếu dấu Việt): từ 21/12/2026 đoạn thoại dùng alias
  chỉ có face thường của chính phông đó (`LiseurLiterataSlant`,
  `LiseurAtkinsonSlant`, khai trong `ReaderPreferencesMapper.kt`) với
  `font-style: italic !important` để WebView tự tổng hợp nét nghiêng từ chính
  font đó — **không còn rơi về `font-family: Inter`**. Font người dùng thêm chỉ
  có một face nên trang cũng tự tổng hợp nghiêng hoặc dùng italic sẵn có của nó.
  `italiciseDialogue()` chạy lại công thức cho span cũ ở mỗi đợt
  sync; đổi phông đọc làm trang dựng lại → sync lại → thoại đổi theo phông mới.
  Những cách đã thử và bỏ: CSS Highlight (`::highlight()`) bị chuẩn trình duyệt
  **cấm font-style** nên chỉ tô được màu/gạch chân/đổ bóng — từng đổi sang gạch
  đứt nét rồi gỡ theo quyết định của fork; khai `font-style: oblique 12deg` nội
  tuyến thì WebView bỏ qua góc nghiêng (đo qua Chrome DevTools Protocol: vẫn vẽ
  `Literata-Regular`); `italic` không `!important` thì bị luật phông của Readium
  đè. Bọc xong lưu bản gốc text node vào `wrapped` (bản gốc rời DOM tạm, giữ
  nguyên để câu tới sau cùng đoạn vẫn tìm và sửa được): mỗi lượt `sync` mở bọc
  trước khi áp swap mới rồi bọc lại, và `shownRange`/`locate`/`selectionIntersectsAppliedSwap`
  ánh xạ qua các mảnh đã bọc để tô sáng đọc to và chọn chữ giữ nguyên vị trí.
  `restore()` mở bọc lại nguyên node gốc rồi mới trả chữ gốc. Bật/tắt công tắc
  làm dịch trang chạy lại ngay (`ReaderScreen` hook).
- **Song ngữ cả trang (mức 1)**: khi dịch toàn trang bằng MoxhiMT và công
  tắc song ngữ bật, mỗi câu trong trang hiện câu gốc rồi xuống dòng tới
  bản dịch, vẫn là chữ thường trong cùng đoạn văn nên việc khôi phục
  trang gốc, tô sáng đọc to và chọn chữ không bị phá. Cách làm:
  `SentenceTranslator` có thêm cờ `bilingual` (mặc định false, chỉ
  MoxhiMT trả true khi công tắc bật — đọc trực tiếp từ prefs của fork
  trong `ServiceTranslate.openPage`); chỗ tạo `PageSwap` ghép
  `"câu gốc\ncâu dịch"` thành phần thay thế và gắn cờ; phía JS trong
  `PageSwaps`, đoạn văn chứa câu song ngữ được đặt `white-space: pre-wrap`
  để dấu xuống dòng hiện đúng, và được trả lại style cũ khi khôi phục
  trang. Phần dịch lưu cache vẫn là bản dịch thuần (chỉ ghép lúc hiển thị)
  nên tắt công tắc là hiện bản dịch thường ngay.
  Đã kiểm tra trên điện thoại thật: câu Trung ở trên, tiếng Việt ở dưới
  ngay trong trang và mạch lạc.
- **Sửa sau kiểm tra thật (3 điểm)**: (1) thụt đầu dòng thống nhất khi
  song ngữ: bỏ dấu trống đầu câu ở cả hai bên (`trimStart`), phía JS
  (`PageSwaps`) đặt `white-space: pre-wrap; text-indent: 2em` cho đoạn văn
  song ngữ (trừ `H1..H6`/đoạn căn giữa) — câu gốc thụt theo CSS, còn dòng
  dịch chèn hai dấu cách toàn khổ `　　` khi là câu mở đầu đoạn. Nhận diện
  "mở đầu đoạn" dùng `PageSentence.follows(câu trước)` (cùng phần tử và văn
  bản trước nối tiếp câu trước), không chỉ so selector/href — cách cũ hụt ở
  đoạn có selector null khiến thụt không đều; khi lượt dịch bắt đầu giữa
  đoạn (chưa có câu trước trong lượt, nhưng `sentence.before` không rỗng)
  thì không thụt thêm (24/12/2026);
  (2) đổi công tắc song ngữ/nghiêng thoại/mô hình/thuật ngữ/ngữ cảnh hoặc cài đặt dịch
  gốc (provider/model/ngôn ngữ đích/xóa cache) thì `ReaderScreen` đợi người dùng đóng
  màn hình `TranslationSettingsScreen` (`TranslationSettingsTracker`) để khỏi làm rụng
  hộp thoại đang mở rồi mới khôi phục trang và chạy lại `changeTranslation`; cặp ngôn ngữ
  lấy từ lượt dịch đang chạy (hoặc lượt đang khôi phục) trước khi rơi về `pageTranslationModes.saved()`
  nên truyện web chưa thêm vào kệ (`books`) cũng cập nhật ngay trên trang;
  (3) mọi instance `MoxhiPreferences` dùng chung một `StateFlow` cho mỗi
  công tắc (trước đây mỗi instance có flow riêng nên khung dịch/cài đặt có
  thể lệch nhau) — khung dịch nay ẩn/hiện câu gốc đúng theo công tắc,
  đã kiểm tra trên máy: tắt thì khung chỉ hiện bản dịch.
- **Đợt `v0.39.0-fork.6` (17/12/2026)**: đồng bộ upstream `v0.39.0`; hai khối
  wiring của `ReaderScreen` (snapshot cài đặt dịch trực tiếp và hiệu ứng dịch lại
  trang) được tách sang `MoxhiReaderHooks.kt` (`rememberLatestTranslationSettings`,
  `MoxhiRetranslatePageEffect`) vì hàm `ReaderScreen` vượt giới hạn 64 KB method
  của JVM. Cùng logic, cùng key.

## 7. Đọc sách Trung phồn thể bằng chữ giản thể (mặc định bật)

File: `MoxhiTextConverter.kt`, `MoxhiSimplifiedContainer.kt`,
bảng `app/src/main/assets/mymoxhimt/trad_simp.txt`,
công tắc ở `MoxhiPreferences.kt` + hàng cài đặt MoxhiMT.

Ý tưởng: quyết định **một lần khi mở sách**, sửa chữ ngay tại "tủ chứa sách"
mà app dùng để đọc, không sửa file sách. Vì mọi phần đọc, tìm kiếm, đọc to
và dịch đều lấy chữ từ cùng một tủ này, phần dịch không phải sửa gì thêm
nhưng tự nhiên nhận được chữ giản thể.

Nhận diện sách phồn thể (`MoxhiScriptDetect`), theo thứ tự:

1. Sách khai `zh-Hant`, `zh-TW`, `zh-HK`, `zh-MO` → phồn thể, chuyển ngay.
2. Sách không khai tiếng Trung (ví dụ tiếng Nhật) → không bao giờ chuyển.
3. Mọi sách Trung còn lại (kể cả khai `zh-CN`/`zh-Hans`): đọc thử chữ thật,
   gộp tối đa 8 file HTML đầu trong sách, lấy 6000 ký tự đầu, đếm chữ chỉ có
   ở dạng phồn thể. Từ 4 chữ trở lên → chuyển; dưới 4 → không chuyển.
   Sách giản thể thật chứa gần như không có chữ phồn-thể-riêng nên không
   bị đụng, còn sách tải trên mạng hay khai giản thể nhưng in phồn thể
   vẫn nhận ra. Mỗi lần mở sách ghi 1 dòng nhật ký `moxhi-script`:
   khai báo, số chữ phồn thể trong mẫu, quyết định.

Bài học đã trả giá: bản đầu tin theo khai báo `zh-Hans/CN` và chỉ đọc mẫu
1 file đầu (trang bìa, rất ít chữ) nên một cuốn sách khai `zh` in phồn thể
bị bỏ qua. Kiểm tra trên điện thoại thật: sách khai `[zh]`, mẫu 1116 chữ
phồn thể — sau khi sửa, trang hiện giản thể và dịch đúng.

Chuyển đổi (`MoxhiTextConverter.convertHtml`):

- Quét văn bản thô theo ký tự, **không dựng lại trang bằng bộ phân tích HTML**:
  chỉ đổi chữ ở phần văn bản; thẻ, thuộc tính, comment, CDATA và khối
  `<script>`/`<style>` sao chép nguyên vẹn từng dấu. Nhờ vậy cấu trúc
  trang không thể bị làm hỏng, và đổi 1 chữ thành đúng 1 chữ nên độ dài
  trang không đổi — vị trí đọc, bookmark, highlight giữ nguyên.
- Chỉ đổi theo từng chữ (bảng 4148 mục lấy từ OpenCC TSCharacters,
  Apache-2.0, ứng viên đầu tiên mỗi chữ; chữ nào giản/phồn giống nhau
  thì không có trong bảng). Đánh đổi: cụm từ đặc biệt có thể chưa chuẩn
  bằng đổi theo cụm từ, nhưng bảng cụm từ rất nặng và chậm — để sau này.
- Chỉ áp dụng ở thời điểm mở sách: bật/tắt công tắc phải mở lại sách.
  Công tắc mặc định **bật**.

## 8. Đã kiểm tra

- Chạy thử thuật toán trên máy tính với 2 file FP32 thật trước khi viết code
  Android: cách vẽ ở mục 3 cho đúng câu mẫu của tác giả
  ("他抬起头，看见月光下的剑冢。" → "Hắn ngẩng đầu lên, nhìn thấy Kiếm Trủng dưới ánh trăng."),
  còn cách dùng cache cho rác — bằng chứng ghi ở mục 3.
- Tokenizer đối chiếu file thật: mã số khớp 100% với tokenizer tham chiếu
  trên 4 câu mẫu.
- Đổi sang MoxhiMT-60 int8 (12/2026) — đã kiểm trên PC trước khi sửa code:
  `hack/reproducer/moxhi60check/Moxhi60Check.java` mở hai file ONNX thật bằng
  đúng ONNX Runtime 1.32.0 bản desktop — tên/kiểu toàn bộ đầu vào encoder,
  decoder (`past_key_values.*` FLOAT, `use_cache_branch` BOOL…), output
  (`logits` đứng đầu) và tokenizer.json (BPE, vocab 24000, 22585 merges,
  byte-fallback) khớp 100% với code app. Đã xác nhận trên máy thật:
  MoxhiMT-60 và MoxhiMT-30 dịch tốt, đổi qua lại tức thì.
- Thêm HachimiMT-60-QT (12/2026): hai lỗi chồng lên nhau —
  (1) bản q8 hỏng thật: decoder trả `</s>` ngay bước 0 (đo trên PC bằng
  `hack/reproducer/moxhi60check/Moxhi60Run.java` với câu mẫu của tác giả);
  chuyển sang graph fp16 (engine học đọc tensor FLOAT16: shortBuffer +
  halfToFloat, cache rỗng tạo theo dtype graph khai).
  (2) lỗi của chính app: vòng beam ghép câu gửi decoder bằng **chỉ số cột**
  của logit cắt thay vì mã token thật — bảng keep_ids chỉ ánh xạ phía ĐẦU
  RA, bảng nhúng đầu vào vẫn dùng từ vựng 24k đầy đủ. Hệ quả đúng như README
  bản xuất cảnh báo: "tiếng Việt trôi chảy nhưng sai chữ". Sửa: prefix gửi
  decoder map qua keepIds (`MoxhiOnnxTranslator`); sau đó beam-4 ra chính
  xác câu mẫu trên PC. Lưu ý khi chạy công cụ Java: phải
  `javac -encoding UTF-8` + `-Dfile.encoding=UTF-8`, không thì câu tiếng
  Trung trong mã nguồn hỏng và mọi kết luận sai.
- Thêm HachimiMT-30 (12/2026): `DanVP/HachimiMT-30-zh-vi-onnx`, đồ thị merged
  cùng khuôn Moxhi — đã xác nhận dịch đúng trên máy thật.
- Test tự động của riêng fork đạt trên cả `play` và `foss`
  (`testPlayDebugUnitTest` / `testFossDebugUnitTest` với filter `mymoxhimt`):
  tải file, cắt chữ, chạy mô hình (logic thuần), beam search,
  nhận diện/chuyển đổi phồn thể, in nghiêng hội thoại.
- Kiểm tra trên điện thoại thật qua USB debug (chỉ cài bản `.dev`):
  chuyển phồn→giản hoạt động (mục 7), dịch trang bằng beam cho tiếng Việt
  mạch lạc; khung dịch nghiêng bằng chính phông Literata (nghiêng tổng hợp,
  mục 6); thoại trên trang nghiêng thật qua span DOM + alias `Liseur*Slant`
  cho Literata/Atkinson, không đổi sang Inter (mục 6) — đã xác
  nhận bật/tắt và đổi phông trên máy. Mỗi lần sửa JS của `PageSwaps`:
  trích chuỗi ra file rồi soi cú pháp bằng `node --check`.
- Test cũ hỏng sẵn trên máy Windows này (đã chạy lại trên code gốc sạch và
  hỏng y hệt, không liên quan thay đổi): 6 test nâng cấp database trong
  nhóm `translate` và 1 test `HeadingTableOfContentsOpeningTest`.
- **ANR "văng khỏi sách về thư viện" khi dịch (12/2026)**: logcat máy thật
  (SM-G991B) ghi `Input dispatching timed out` trong `ReaderActivity` +
  dropbox force-finish, main thread kẹt ở `ChapterMap.of` — `of()` quét lại
  cả reading order cho từng mục mục lục, O(chapter²) với truyện vài nghìn
  chương. Đã sửa thành tra map một lượt (kèm test hồi quy 12.000 chương
  trong `ChapterMapTest`). Đây là lỗi code gốc (`companion/ChapterMap.kt`),
  ghi vào bảng chỗ nối của MY_CHANGES.md.
- **Chữ ký mô hình (12/2026)**: 17 file `.meta` trên máy thật (SM-G991B, cả bốn
  bộ đã tải) đối từng chữ với bảng chốt trong `MoxhiModelFiles` — khớp hết, nên
  nâng cấp app không buộc ai tải lại. URL theo commit (`/resolve/<40 ký tự>/`) đã
  gọi thật và trả đúng kích thước đã ghi. Cũng đo ra `HEAD /resolve/…` của
  Hugging Face trả **404**: cách "Check for updates" cũ vì thế chưa từng báo được
  gì, nay chuyển sang `GET /api/models/<repo>/tree/main`.
- **Bảng thuật ngữ (12/2026)**: thêm mục iPhone qua Cài đặt trên máy thật — hàng hiển thị
  "smartphone ← iPhone" kèm "The model writes: iPhonee" (một lượt mô hình chạy để học dạng
  của nó). Chạy Speed test: lần đầu **0** câu áp dụng vì trong câu mô hình viết nguyên
  "iPhone" chứ không phải "iPhonee"; sau khi cho swap cả dạng gốc, log báo **2** lần áp
  dụng và câu trả lời ghi "Hắn lấy ra smartphone chụp một tấm ảnh…". Thuật ngữ thử nghiệm
  đã xóa khỏi máy sau khi đo.
- **Sửa dấu câu (12/2026)**: chạy Speed test với danh sách 16 câu (bốn bộ × 16 câu ×
  hai lượt = 128 lần chạy), `moxhi-polish` báo **27 lần sửa** — khoảng một câu trên năm.
  Chạy lại luật sửa lên chính 64 câu trả lời đã log: **0/64** còn ngoặc thẳng `"` hoặc
  thiếu dấu kết thúc. Số này đếm lại được bằng `make dev-logcat` sau này.
- **Đo tốc độ trên máy thật (12/2026)**: chạy nút Speed test trên SM-G991B với cả bốn
  bộ đã tải, hai lần — số ở mục 3; bảng `MoxhiBenchmark.MEASURED` giữ số của lần chạy
  mát hơn và test `every set carries its measured speed` bắt buộc bộ mới cũng phải có
  số. Lưu ý: số đo cũ đo trước khi sửa `withModelSession` (trước đó 3 bộ không đang
  chọn bị nạp lại file ONNX ở mỗi câu nên bị chậm hơn thực tế); nay Speed test giữ
  1 phiên cho mỗi bộ trong suốt 17 câu và giữ tiến độ/kết quả qua xoay màn hình.
  Cần chạy lại Speed test trên máy thật để cập nhật `MEASURED` nếu muốn số mới chuẩn xác.
- **Vá chuỗi bug 12/2026**: xem chi tiết lỗi, nguyên nhân và cách sửa ở mục **Bug đã phát hiện và cách sửa** bên dưới.
- **Crash bản release khi chạy mô hình (12/2026)**: R8 full mode cắt các
  constructor/method của `ai.onnxruntime` mà chỉ native JNI gọi tới (AAR chỉ
  keep telemetry), bản dev/debug không minify nên không thấy. Đã thêm
  `-keep class ai.onnxruntime.** { *; }` vào `app/proguard-rules.pro`.

## 9. Giới hạn đã biết và hướng nâng cấp

### Nguyên lý chọn mô hình (đúc kết 12/2026, áp dụng khi thêm bộ mới)

- Chỉ nhận mô hình **ONNX dạng Marian seq2seq cỡ ≤ ~60M tham số** chạy được
  bằng ONNX Runtime Android đã có trong app — không thêm thư viện nặng
  (llama-bro/BGGUF đã thử và bỏ: Android cấm chạy nhị phân tự tải, GGUF lại
  chậm ~6 chữ/giây cỡ 1.8B).
- Ưu tiên **có bản xuất ONNX sẵn + tokenizer khớp khuôn** `tokenizer.json`
  (BPE + byte-fallback) mà `MoxhiTokenizer.kt` đọc được; nếu nhà xuất không
  kèm `tokenizer.json` thì phải chứng minh dùng chung được bảng của bộ khác
  (đối SHA file spm) như HACHIMI60 đã làm.
- Loại mô hình có `max_position_embeddings` nhỏ (Hirashiba 128: cắt cụt câu
  dài) và mô hình đa ngữ quá khổ (NLLB-600M: ~600 MB, văn phong web-novel
  kém hẳn mô hình chuyên).
- **Bao giờ cũng chạy `Moxhi60Run.java` với câu mẫu của tác giả trước khi
  nối code** — hai bài học đắt: graph q8 có thể hỏng tĩnh (đo được trên PC),
  và đồ thị cắt từ vựng bắt buộc map keep_ids chiều ra lẫn chiều vào.
- Giấy phép: ưu tiên Apache/MIT/CC-BY; mô hình CC-BY-NC chỉ dùng cá nhân —
  ghi credit đúng tác giả cả mô hình lẫn bản xuất.
- **Chốt bản trước khi chạy (12/2026)**: bộ mới chỉ được nối khi mỗi file có
  `revision` (commit HEAD của repo lúc đó) + `sha256` + `size` ghi thẳng vào
  `MoxhiModelFiles.filesFor`, và test `each set is direct repo links` bắt buộc
  đủ cả ba. App không bao giờ lấy bytes chưa chốt: repo đổi là thành báo
  "có mô hình mới", không thành mô hình mới trên máy người đọc.

### Giới hạn còn lại

- File mô hình int8 chỉ ~87 MB (đã đổi từ FP32 ~234 MB sang bản lượng tử
  của MoxhiMT-60, 12/2026).
- Bản xuất ONNX int8 do người dùng cộng đồng (yennguyen45) duy trì, không
  phải chính chủ DanVP. Chữ ký đã chốt nên repo có bị sửa cũng **không** đổi
  được mô hình trên máy người đọc; vẫn còn hai việc khi repo đổi/biến mất:
  hết đường lấy lại file (cần tự xuất hoặc tìm bản khác — kiểm chữ ký đồ thị
  bằng `hack/reproducer/moxhi60check`) và bản mới phải chờ bản cập nhật app.
- File hỏng do bit-rot trên bộ nhớ điện thoại chỉ lộ ra khi ONNX chịu nạp
  hoặc khi bấm tải lại: `.meta` được tin theo, app không tự băm lại ~87 MB.
- Mô hình 60M trần vẫn có giới hạn: câu dài có thể lặp/trôi nghĩa, tên riêng
  và từ hiếm hay sai; dịch theo câu nên mất mạch nối (đại từ dễ đoán sai).
- **Mạch giữa các câu chưa cải thiện được bằng cửa sổ ngữ cảnh** (đo 12/2026,
  mục 3.5): họ Marian này không nhận câu trước làm ngữ cảnh — bật công tắc chỉ
  thêm ~2 giây/câu. Hướng đáng thử tiếp thay nó là bảng thuật ngữ tên riêng
  (glossary) giữ nhất quán giữa các câu, không phải nối câu vào đồ thị.
- Chuyển phồn thể mới đổi theo từng chữ, chưa đổi theo cụm từ.
- Giấy phép: mô hình gốc Apache-2.0 (giữ NOTICE của tác giả khi phân phối),
  bản xuất ONNX CC-BY-4.0 — thoáng hơn hẳn CC BY-NC trước đây.
- Nghiêng thoại trên trang mặc định **tắt**. Nếu thấy nó phá chọn chữ /
  tô sáng đọc to / khôi phục trang ở đâu, tắt công tắc là về nguyên trạng.
- Khung dịch và trang đều chưa xử lý **lời thoại trải nhiều câu** (ngoặc mở
  ở câu trước, ngoặc đóng ở câu sau): mỗi câu được quét độc lập nên cặp
  không trọn trong một câu sẽ không được tô.

### Bug đã phát hiện và cách sửa (12/2026)

| Bug / biểu hiện | Nguyên nhân | Cách đã sửa & file liên quan |
|---|---|---|
| In nghiêng lời thoại làm các câu sau trong cùng đoạn không được dịch & lệch tô sáng đọc to | `italiciseDialogue()` cắt text node bằng `surroundContents` rồi đóng băng (`frozen`) nên câu đến sau bị bỏ qua và `locate`/`shownRange` lệch | Thay `frozen` bằng `wrapped`/`wrapOwner`, mở bọc trước `apply` trong `sync()` rồi bọc lại sau cùng, ánh xạ vị trí qua `resolvePos` và giữ guard `typeof` cho test Rhino (`PageSwaps.kt`) |
| Speed test đo sai 3 bộ không đang chọn (cộng dồn thời gian nạp đĩa vào từng câu) và câu đầu tính nhầm `misplits` | `translateWith` chỉ giữ session cho bộ đang chọn, 3 bộ kia đọc lại cả file ONNX từ đĩa ở mỗi câu (35 lần/bộ) | Thêm `withModelSession` mở 1 session/bộ suốt lượt đo; chỉ tăng `misplits` khi có câu trước (`at > 0`) (`MoxhiBenchmark.kt`, `MoxhiTranslationService.kt`) |
| Xoay màn hình khi chạy Speed test bị mất kết quả và chạy lại từ đầu | State tiến độ/kết quả nằm trong `LaunchedEffect` của dialog | Chuyển state và job sang `benchmarkState` trên `MoxhiTranslationService`, giữ mở dialog bằng `rememberSaveable`, thêm cuộn dọc (`MoxhiBenchmark.kt`, `MoxhiTranslationService.kt`, `MoxhiSettingsRows.kt`) |
| Bật cửa sổ ngữ cảnh khiến mọi câu hỏi tiếng Việt bị dịch lại 2 lần | `TERMINATORS` gõ lặp `？` fullwidth và thiếu `?` ASCII | Đổi thành `"。！？.!?…"` kèm unit test (`MoxhiContext.kt`, `MoxhiContextTest.kt`) |
| Sửa dấu câu làm mất ngoặc đóng khi lẫn ngoặc cong + thẳng, và nhặt dấu giữa câu (như `1.5`) gắn ra cuối tiêu đề | `curlyQuotes` chỉ cập nhật cờ mở/đóng ở `"`, còn `ending()` quét ngược cả câu gốc (`lastOrNull`) | Theo dõi cả `“`/`”` trong `curlyQuotes`; `ending()` chỉ xét ký tự cuối thực sự của câu gốc sau khi bỏ ngoặc đóng cuối (`MoxhiPolish.kt`, `MoxhiPolishTest.kt`) |
| Bảng thuật ngữ thay nhầm vào ruột chữ tiếng Việt, lưu "chết" khi chưa tải mô hình, bấm Hủy vẫn tự thêm, bỏ sót khi `found == wanted` | `regionMatches` không kiểm tra ranh giới từ, `usable` bỏ qua `source` khi `found == wanted`, `learnTerm` nuốt lỗi, nút Hủy không hủy coroutine, `addTerm` không khử trùng `source` | Thêm kiểm tra ranh giới từ Latin/Việt (`matchesBoundary`), cho `usable` nhận `source != wanted`, khóa thêm thuật ngữ khi `!downloaded`, hủy `learnJob` khi bấm Hủy, thay thế mục cũ cùng `source` (`MoxhiGlossary.kt`, `MoxhiPreferences.kt`, `MoxhiTranslationService.kt`, `MoxhiSettingsRows.kt`, `MoxhiGlossaryTest.kt`) |
| Rò rỉ native memory khi mở/chạy lỗi hoặc dùng `decoder_attention_mask`; sai giải mã `BFLOAT16` | `decoder_attention_mask` không được `.close()`, lỗi tạo tensor/decoder làm sót `sourceTensor`/`encoder`/`options`, và `BFLOAT16` dùng nhầm `halfToFloat` | Đóng đầy đủ tensor/session trong `finally`/`catch` và tách `bfloatToFloat` (`MoxhiOnnxTranslator.kt`, `MoxhiOnnxTranslatorTest.kt`) |
| Cài đặt MoxhiMT: mất mạng kiểm tra cập nhật im lìm / dễ sập nếu server trả HTML, dính lỗi tải sang bộ khác, xóa không hỏi xác nhận | `repoDrift` trả `null` bị bỏ qua ở UI và chỉ bắt `IOException`, `MoxhiDownloadControls` không reset theo `set` và không hủy OkHttp `Call` ngay, nút xóa chạy thẳng | Thêm 5 trạng thái kiểm tra cập nhật + chuỗi `moxhi_update_check_failed` (10 ngôn ngữ), bắt `Exception` trong `repoDrift`, hủy OkHttp `Call` theo `Job`, tính tiến độ theo tổng byte thiếu, bọc `key(set)` & ẩn nút tải khi đã tải, thêm hộp thoại xác nhận xóa (`MoxhiSettingsRows.kt`, `MoxhiModelStore.kt`, `MoxhiTranslationService.kt`) |
| Tải mô hình bị lỗi khi chuyển sang dùng app khác | Lượt tải chạy trong `rememberCoroutineScope()` của Compose nên bị hủy khi rời màn/app hoặc bị ColorOS bóp nền, cộng với `staging/` bị xóa sạch mỗi lần lỗi | Chuyển job tải & `downloadState` sang `MoxhiTranslationService` kèm Foreground Service `MoxhiDownloadService` (`dataSync`), và giữ file tải dở trong `staging/` để tải tiếp qua HTTP `Range` (`MoxhiDownloadService.kt`, `MoxhiModelStore.kt`, `MoxhiTranslationService.kt`, `MoxhiSettingsRows.kt`, `AndroidManifest.xml`) |
| Dịch cả cuốn không tự chuyển Phồn thể → Giản thể | Chỉ nối `MoxhiScriptConversion` ở `ReaderViewModel`, quên nối ở `WholeBookPublication` | Gọi `scriptConversion.wrapIfTraditional` trước `textFix.wrap` (`WholeBookPublication.kt`) |
| Beam search hay bỏ qua nhánh `live` tốt nhất; giải mã ONNX không dừng khi hủy trang; `Debug.getPss()` chạy cả bản release | `best()` chỉ xét `finished` hoặc xếp sai điểm; vòng giải mã thiếu `isCancelled`; thiếu `BuildConfig.DEBUG` | Chọn `MoxhiBeamSearch.best(finished.ifEmpty { live })` cho cả 4 mô hình, truyền `isCancelled` vào decode step, chặn `Debug.getPss()` sau `BuildConfig.DEBUG`, bỏ double `tokenizer.encode` ở `jointSource` (`MoxhiOnnxTranslator.kt`, `MoxhiBeamSearchTest.kt`) |
| Dấu `」`/`』`, cụm kết câu `?!`, số thập phân `1.5` bị tách/ghép sai trong ngữ cảnh & sửa dấu câu | Bộ tách/dấu kết thúc thiếu `」`/`』`, không gom terminator liên tiếp, tách nhầm `.` giữa chữ số | Hỗ trợ `」`/`』`, gom cụm dấu kết thúc + ngoặc đóng liên tiếp, tránh ngắt `.` ở số thập phân như `1.5` (`MoxhiContext.kt`, `MoxhiPolish.kt`) |
| `PageSwaps`: tiêu đề `H1..H6`/căn giữa bị thụt đầu dòng `2em`; bật nghiêng thoại làm mất vệt sáng đọc to; khung dịch bỏ qua công tắc nghiêng | `PageSwaps.kt` áp `textIndent = "2em"` cho mọi block dịch; `italiciseDialogue()` thay node làm mất `mark()`; `TranslationSheet` không đọc `italicDialogue` | Chặn `textIndent` cho `H1..H6`/căn giữa và tô lại `activeSpoken` bằng `mark()` sau `italiciseDialogue()`; truyền `italicDialogue` vào `TranslationSheet` (`PageSwaps.kt`, `TranslationSheet.kt`) |
| Hủy tải mô hình trên Android 12+ gây crash `ForegroundServiceStartNotAllowedException`; I/O dọn thư mục cũ chặn Main thread; xóa nhầm cache khi xóa mô hình khác | `MoxhiDownloadService` gọi `promote()` khi nhận `ACTION_CANCEL`; `MoxhiModelStore.init` chạy xóa thư mục cũ đồng bộ; `deleteModel` chỉ xóa bộ đang chọn hoặc ép xóa cache | Track `inForeground` để `ACTION_CANCEL` không gọi `promote()`, hiện `downloaded / total MB (percent%)`; chuyển `migrateLegacyFolders()` ra background, thêm `ensureActive()` trong `sha256Of` & backup/rollback khi swap; `deleteModel(set)` xóa từng mô hình không cần chuyển bộ hay xóa cache (`MoxhiDownloadService.kt`, `MoxhiModelStore.kt`, `MoxhiTranslationService.kt`, `MoxhiSettingsRows.kt`) |
| UX Cài đặt & So sánh còn thiếu: So sánh mất kết quả khi xoay, thiếu nút Dùng & trạng thái Đang chờ; thiếu 42 chuỗi tiếng Việt `values-vi` | Kết quả So sánh giữ ở local state; Dialog tải không tách Ẩn/Hủy và nhấp nháy khi `initial = null`; bỏ sót chuỗi MoxhiMT ở `values-vi` | Thêm `compareCacheFor` kèm nút `"Dùng"` và `"Đang chờ…"`; tách `"Ẩn"` vs `"Hủy tải"`, dropdown hiện MB đã tải + nút xóa trực tiếp, bỏ qua dialog xóa cache khi chưa tải mô hình nào, credit riêng cho HachimiMT-30/60, `keepScreenOn` & `dismissOnClickOutside = !isRunning` ở Benchmark, `SwitchRow` đồng nhất, `rememberSaveable` & Main-thread state cho Thêm thuật ngữ, dịch đủ 42 chuỗi `moxhi_*` + 11 chuỗi mới cho `values-vi` và 10 ngôn ngữ (`MoxhiCompare.kt`, `MoxhiBenchmark.kt`, `MoxhiSettingsRows.kt`, `MoxhiSimplifiedContainer.kt`, `values*/strings.xml`) |
| Rác `.bak` mồ côi khi chết giữa swap; wake lock tải 30 phút quá ngắn trên mạng chậm; race gán `downloadJob` (`v0.38.0-fork.5`) | `downloadMissing` không dọn `.bak` cũ và không backup `.meta`; `acquire(30m)` ngắn hơn tải 87–234 MB; `startDownload` gán `downloadJob` sau khi launch trên `Dispatchers.IO` | Dọn `*.bak`/`*.meta.part` đầu `downloadMissing`, backup/rollback cả `.meta` + ghi qua `.meta.part`; nâng `WAKE_LOCK_TIMEOUT_MS = 6h`; dùng `@Volatile` + `CoroutineStart.LAZY` trước `start()` (`MoxhiModelStore.kt`, `MoxhiDownloadService.kt`, `MoxhiTranslationService.kt`, `MoxhiModelStoreTest.kt`) |

### Cập nhật UX (18/12/2026)

- Xóa mô hình nay hỏi xác nhận kèm tên + dung lượng MB và nói rõ phải tải lại mới dịch tiếp được (`moxhi_delete_confirm_with_size`).
- Xóa thuật ngữ hỏi xác nhận trước khi xóa (`moxhi_term_delete_title`/`moxhi_term_delete_body`); khi chưa tải mô hình có gợi ý lý do không thêm được thuật ngữ; hộp thoại thêm thuật ngữ chú thích rõ mô hình sẽ được hỏi một lần cách viết từ.
- Nút tải mô hình ghi rõ dung lượng ước tính (`moxhi_download_size`, lấy từ tổng byte các file đã pin); nút ẩn khi đang tải đổi thành "Ẩn, vẫn tải tiếp" ở 10 ngôn ngữ.
- `MoxhiCompareAction`: khi chưa có 2 mô hình tải sẵn, nút So sánh hiện mờ kèm gợi ý tải thêm mô hình thứ hai (`moxhi_compare_needs_two`) và theo dõi `diskRevision` để tự cập nhật; `MoxhiSettingsRows` thêm chú thích dưới nút Đo tốc độ (`moxhi_benchmark_detail`).
- Đã thêm các chuỗi mới vào đủ 10 `strings.xml`.

### Bất biến cần giữ (tránh lặp lỗi)

- `PageSwaps.kt`: không đóng băng (`frozen`) node đang nhận swap theo từng câu — phải mở bọc trước `apply` rồi bọc lại, không áp `textIndent = "2em"` lên `H1..H6`/đoạn căn giữa, áp lại `mark()` cho `activeSpoken` sau `italiciseDialogue()`, và giữ guard `typeof` để `PageSwapsTest` không lỗi.
- Đo tốc độ (`MoxhiBenchmark`): luôn chạy qua `withModelSession` (mở 1 session/bộ cho cả lượt đo), bỏ qua tính joint timing ở `at == 0` (`prev == null`), bật `keepScreenOn` và chặn `dismissOnClickOutside` khi đang chạy.
- `MoxhiContext.TERMINATORS`: phải có cả `?` ASCII lẫn `？` fullwidth, hỗ trợ `」`/`』`, gom cụm dấu kết thúc và không tách `.` giữa chữ số.
- `MoxhiPolish`: đổi ngoặc thẳng phải theo dõi cả ngoặc cong `“`/`”` đã có; thêm dấu kết câu chỉ nhìn ký tự cuối thực sự của câu gốc (sau khi bỏ ngoặc đóng cuối).
- `MoxhiGlossary`: luôn kiểm tra ranh giới từ cho chữ Latin/Việt; không cho thêm thuật ngữ khi mô hình chưa tải, `learnTerm` bỏ qua bước áp glossary để đọc đúng bản dịch thô của mô hình.
- `MoxhiOnnxTranslator`: mọi `OnnxTensor` (kể cả `decoder_attention_mask`) và `OrtSession` phải đóng trong `finally`/`catch`; chọn `MoxhiBeamSearch.best(finished.ifEmpty { live })`, kiểm tra `isCancelled()` ở mỗi bước giải mã, và luôn bọc `Debug.getPss()` trong `BuildConfig.DEBUG`.
- `WholeBookPublication.kt` & `MoxhiSimplifiedContainer`: giữ `scriptConversion.wrapIfTraditional` (nhận `webNovelContainer`) trước `textFix.wrap`, lọc sạch `<head>`/`<script>`/`<style>` trước khi dò Phồn/Giản và bọc ngay sách `WebNovelContainer` tiếng Trung chưa cache.
- `MoxhiSettingsRows` / `MoxhiModelStore` / `MoxhiDownloadService`: không làm I/O trong `init` của `MoxhiModelStore`, dọn `.bak`/`.meta.part` mồ côi đầu `downloadMissing` và backup cả `.meta` khi swap, giữ `WAKE_LOCK_TIMEOUT_MS = 6h`, dùng `CoroutineStart.LAZY` với `@Volatile downloadJob`, kiểm tra `inForeground` trước `promote()` trong `MoxhiDownloadService`, tách `Ẩn, vẫn tải tiếp` vs `Cancel download`, xóa độc lập từng mô hình không chạm cache khi không phải mô hình đang dùng, và hỏi xác nhận đổi/xóa mô hình (trừ đổi khi chưa tải bộ nào) & xóa thuật ngữ.

## Cách gỡ bỏ

Xóa `app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/`, test
`app/src/test/.../mymoxhimt/`, phần thuần `fork-core/.../mymoxhimt/`, asset
`app/src/main/assets/mymoxhimt/trad_simp.txt`, các chuỗi `moxhi_*` ở 11 file
`strings.xml`, và gỡ các khối `Fork hook` ghi trong bảng chỗ nối của
`MY_CHANGES.md` (dòng `moxhimt`/`onnxruntime`/`MoxhiDownloadService`).

## 10. Kiểm tra sau khi kéo code gốc

1. Rà bảng chỗ nối trong `MY_CHANGES.md` — thấy listing file `mymoxhimt/`
   ở dưới là đủ biết phần nào xóa nguyên thư mục là sạch.
2. Chạy test `mymoxhimt` trên cả `play` và `foss`.
3. Build bản dev (`assemblePlayDev`), cài đè bản `.dev` trên máy
   (`adb install -r`, dữ liệu và mô hình đã tải được giữ nguyên).
   **Không** cài bản debug thường đè lên app thật — sẽ mất thư viện.
4. Mở thử một cuốn sách Trung phồn thể và một cuốn giản thể, kiểm tra
   nhật ký `moxhi-script` nếu chữ không chuyển.

File mới hoàn toàn của tính năng này (xóa thư mục là gỡ hết):
`app/src/main/kotlin/com/chmouel/liseur/mymoxhimt/` gồm `MoxhiModelFiles`,
`MoxhiModelStore`, `MoxhiDownloadService`, `MoxhiTokenizer`, `MoxhiConfig`, `MoxhiOnnxTranslator`,
`MoxhiBeamSearch`, `MoxhiContext`, `MoxhiPolish`, `MoxhiGlossary`, `MoxhiBenchmark`,
`MoxhiTranslationService`, `MoxhiSettingsRows`,
`MoxhiPreferences`, `MoxhiDialogueText`, `MoxhiCompare.kt`,
`MoxhiTextConverter`, `MoxhiSimplifiedContainer`, `PageTranslationRefresh`; thư mục test
`app/src/test/.../mymoxhimt/`; và `app/src/main/assets/mymoxhimt/trad_simp.txt`.

## Sửa lỗi rà soát 18/12/2026

- Hủy tải rồi tải lại ngay không còn bị lệnh dọn `staging` cũ xóa nhầm: dùng `cleanupJob` chờ job cũ kết thúc trước khi dọn và trước khi job mới ghi file; `deleteModel` chờ dọn xong mới xóa (`MoxhiTranslationService.kt`).
- Chuyển HTML phồn thể → giản thể giữ đúng mã hóa khai báo (UTF-16/GBK...) và mã hóa lại theo charset gốc thay vì ép UTF-8 làm lỗi chữ/lệch vị trí (`MoxhiSimplifiedContainer.kt`).
- Kiểm tra cập nhật mô hình hủy OkHttp khi bị hủy; trạng thái UI kiểm tra cập nhật gán trên main thread (`MoxhiModelStore.kt`, `MoxhiSettingsRows.kt`).
- Swap file mô hình báo lỗi nếu không tạo được bản backup thay vì ghi đè mất bản cũ (`MoxhiModelStore.kt`).
- `MoxhiRetranslatePageEffect` theo dõi cả `restoringPageTranslation` (`MoxhiReaderHooks.kt`).
- Đã kiểm tra: `testPlayDebugUnitTest --tests "com.chmouel.liseur.mymoxhimt.*"` pass (thêm test giữ charset khi chuyển HTML).

## Vá lỗi rà soát 21/12/2026

- **Charset**: `encodeHtmlBytes` trả lại đúng charset gốc khi `newEncoder().canEncode` đồng ý; nếu không (Big5 sau giản thể hóa, chữ Việt chèn vào trang GBK/ISO-8859-1) thì ghi UTF-8 và đổi khai báo `encoding`/`charset` ở đầu file thay vì để thành `?`.
- **Sách phồn thể**: `SOURCE = "zh"` (thay `"zh-Hans"`) để `TranslationLanguages.same` nhận `zh-Hant`/`zh-TW`/`zh-HK` — nội dung đã được `MoxhiSimplifiedContainer` giản thể hóa khi đọc.
- **Khóa mô hình**: `switchModel` giữ `inference.withLock` qua cả `savedTranslations.clear()` + `setModelChoice`; `deleteModel` giữ khóa qua `deleteAll()` (mọi bộ, không chỉ bộ đang chọn) để Compare/Benchmark không đọc file đang bị xóa.
- **FGS tải mô hình**: `promote()` bọc try/catch, `onTimeout` gọi `stopSelf()`, observer cũ bị chặn bằng `latestStartId` (cùng kiểu với `PreTranslateService`).
- **Nhóm trung bình (21/12/2026)**: `withModelSession` gọi `closeHeld()` trước khi mở bộ khác nên Compare/Speed test không giữ 2 đồ thị ONNX cùng lúc; `MoxhiDownloadDialog` bỏ `dismissButton` trùng (chỉ còn một nút "Hủy tải" trong controls); `moxhiDialogueItalicFamily` dùng `LocalContext.current.assets`; `myqt` ném `TranslationError.Empty()` khi lược trợ từ làm rỗng cả câu (`QtTranslationService.kt`).
- **Kiểm tra lại (21/12/2026)**: `encodeHtmlBytes` kiểm thêm `charset.canEncode()` và chỉ đổi khai báo `encoding`/`charset` trong 2048 ký tự đầu (không đụng thân bài; `TextFixContainer.kt` sửa y hệt); `MoxhiTranslationService.simplifiedInput` tự chuyển phồn→giản passage + context ở cả `translate` và `withModelSession` (nạp lazy `mymoxhimt/trad_simp.txt`) nên web novel/Compare/tắt giản thể hóa vẫn dịch đúng.