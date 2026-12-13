# Tính năng MoxhiMT — chi tiết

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
- Mỗi bộ 4–5 file theo link `/resolve/main/` (không khóa cứng bản cũ):
  `config.json`, `tokenizer.json`, hai đồ thị ONNX, và riêng HACHIMI60 thêm
  `trim_meta.json` (bảng ánh xạ từ vựng cắt) — tên file khác nhau giữa các
  bộ nên code gọi theo VAI TRÒ (`encoderOf`/`decoderOf`), không gọi tên chữ.
- Nơi lưu: `noBackupFilesDir/mymoxhimt/<model-60|model-30|model-hachimi30|model-hachimi60>/`
  (không vào sao lưu). Mỗi file tải xong có 1 file `.meta` ghi etag, kích
  thước, SHA-256 lúc tải. Hai dọn đường mòn một lần lúc mở app: thư mục
  `fp32` cũ bị xóa, thư mục `model` cũ (bản 60 đơn bộ) được đổi tên thành
  `model-60`.
- Cách tải (quan trọng nhất là không bao giờ làm hỏng bản cũ):
  1. Tải từng file vào thư mục tạm `staging/` trước, ghi SHA-256 trong lúc tải.
  2. File nào tải thiếu (lệch kích thước khai báo) thì báo lỗi, dừng ngay.
  3. Chỉ khi **đủ mọi file** nguyên vẹn mới thay bản cũ (đổi tên file vào chỗ chính,
     rồi mới ghi `.meta`). Đang tải dở mà mất mạng/hủy thì bản cũ vẫn dùng được.
- Cách biết repo có mô hình mới: hỏi repo bằng HEAD từng file, so với `.meta`:
  có etag thì etag quyết định, không có thì so kích thước. Khác là tải lại.
  Nút "Check for updates" trong cài đặt MoxhiMT dùng đúng cách này.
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
(`-gN`, chỉ ghi khi N > 1 — `HACHIMI60` đang ở `-g2` vì lỗi keep_ids). Đổi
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
  tải/xóa, tiến độ theo MB, nút kiểm tra cập nhật, và 3 công tắc ở mục 6–7.
  Dòng cuối ghi công: DanVP (MoxhiMT, Apache-2.0), ngocdang83 (HachimiMT,
  CC-BY-4.0), yennguyen45 + DungxND (các bản xuất ONNX). Mỗi bộ mô hình tải
  vào thư mục riêng (`model-60`, `model-30`, `model-hachimi30`,
  `model-hachimi60`) nên cài nhiều bộ rồi đổi qua lại không phải tải lại;
  dọn đường mòn: thư mục `fp32` cũ bị xóa, thư mục `model` cũ đổi tên thành
  `model-60` (một lần, lúc mở app).
- **Đổi bộ mô hình (12/2026)**: chọn bộ khác mở hộp thoại xác nhận; bấm
  Switch thì `switchModel()` đổi `modelChoice`, đóng phiên đang giữ, và dọn
  cache câu dịch bằng `SavedTranslations.clear()`. Lý do xóa rộng hơn một bộ:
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

## 6. Hiện thị song ngữ và in nghiêng hội thoại

- **Song ngữ trong khung dịch**: khung dịch của app gốc vốn đã hiện câu gốc ở
  trên (nhỏ, nghiêng, mờ), bản dịch ở dưới. Yêu cầu chốt: khung dịch **luôn
  luôn** song ngữ ở chế độ này, bất kể công tắc — công tắc "Show the original
  sentence" của fork (mặc định bật) chỉ điều khiển dịch cả trang (mục dưới).
- **In nghiêng hội thoại trong khung dịch**: `MoxhiDialogueText.kt` tìm các
  khoảng chữ nằm trong cặp ngoặc `"..."`, “...”, 「...」, 『...』 (kể cả dấu
  ngoặc). Ngoặc không có cặp đóng thì bỏ qua, không in nghiêng cả câu.
  Khung dịch ép vẽ bằng `fonts/Inter-Italic.ttf` (đã có sẵn trong app, nghiêng
  thật -9.4°, đủ chữ Việt, OFL) qua helper `moxhiDialogueItalicFamily()` —
  không phụ thuộc phông hệ thống. Lý do: hai họ phông nghiêng thật của máy đều
  không dùng được — `Literata-Italic.ttf` chỉ nghiêng -2° (gần như thẳng) và
  thiếu chữ `ủ`; Atkinson không có chữ Việt. Nút chép kết quả vẫn chép chữ
  thuần, không kèm định dạng.
- **Thoại trên trang dịch — nghiêng thật bằng phần tử DOM (mặc định tắt)**:
  cờ `italic` đi kèm swap (chỉ MoxhiMT khi công tắc *"Italicize dialogue on
  translated pages"* bật — đọc từ `MoxhiPreferences.italicDialogue`, mặc định
  **false**), xuống JS qua `sync()`. Sau mỗi đợt áp swap, `italiciseDialogue()`
  quét cặp ngoặc trong phần dịch (chỉ phần sau `\n` nếu song ngữ) rồi bọc từng
  khoảng bằng span nghiêng. **Công thức nghiêng chọn theo phông đang đọc**
  (`italicStyleFor`): mặc định chỉ đặt `font-style: italic !important` — đoạn
  thoại **theo đúng phông người dùng chọn** (phông có mặt nghiêng thật thì dùng,
  không có thì trình duyệt tự xiên). Hai ngoại lệ đo được trên máy: `Literata`
  (nghiêng chỉ -2°, nhìn như thẳng) và `Atkinson Hyperlegible` (mặt nghiêng
  không đủ dấu Việt) — hai phông này đoạn thoại rơi về
  `font-family: Inter, sans-serif !important` (Inter-Italic nghiêng thật -9.4°,
  đủ dấu Việt). `italiciseDialogue()` chạy lại công thức cho span cũ ở mỗi đợt
  sync; đổi phông đọc làm trang dựng lại → sync lại → thoại đổi theo phông mới.
  Những cách đã thử và bỏ: CSS Highlight (`::highlight()`) bị chuẩn trình duyệt
  **cấm font-style** nên chỉ tô được màu/gạch chân/đổ bóng — từng đổi sang gạch
  đứt nét rồi gỡ theo quyết định của fork; khai `font-style: oblique 12deg` nội
  tuyến thì WebView bỏ qua góc nghiêng (đo qua Chrome DevTools Protocol: vẫn vẽ
  `Literata-Regular`); `italic` không `!important` thì bị luật phông của Readium
  đè. Bọc xong node bị **đóng băng** (`frozen`): vẫn giữ bản gốc trong `orig` để
  khôi phục, nhưng swap sau không được render lại node đó (chữ đã dời vào span,
  render lại là nhân đôi). `restore()` mở bọc từng span, `normalize()` gắn lại
  các mảnh text, rồi mới chạy khôi phục gốc như cũ. Bật/tắt công tắc làm dịch
  trang chạy lại ngay (`ReaderScreen` hook).
  Rủi ro còn lại cần để mắt khi dùng: tô sáng đọc to trên câu thoại (node bị
  đóng băng nên phần đã bọc span có thể không được tô), chọn chữ đoạn nghiêng.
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
  song ngữ: bỏ dấu trống đầu câu ở cả hai bên rồi chèn đúng `　　` (2 dấu
  cách toàn khổ) vào đầu câu Trung lẫn câu Việt của câu mở đầu đoạn, và
  phía JS đặt `text-indent: 0` cho đoạn văn song ngữ để CSS riêng của sách
  không cộng thêm — mọi đoạn thụt đều nhau và hai thứ tiếng khớp nhau.
  Nhận diện "mở đầu đoạn" dùng `PageSentence.follows(câu trước)` (cùng phần tử
  và văn bản trước nối tiếp câu trước), không chỉ so selector/href — cách cũ
  hụt ở đoạn có selector null khiến thụt không đều;
  (2) đổi công tắc song ngữ là dịch trang chạy lại ngay (khôi phục trang rồi
  dịch lại từ đầu trang, cache vẫn là bản dịch thuần nên không tốn dịch lại) —
  móc nối ở `ReaderScreen` quan sát `MoxhiPreferences.bilingual`;
  (3) mọi instance `MoxhiPreferences` dùng chung một `StateFlow` cho mỗi
  công tắc (trước đây mỗi instance có flow riêng nên khung dịch/cài đặt có
  thể lệch nhau) — khung dịch nay ẩn/hiện câu gốc đúng theo công tắc,
  đã kiểm tra trên máy: tắt thì khung chỉ hiện bản dịch.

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
  mạch lạc; khung dịch nghiêng rõ bằng phông Inter-Italic (mục 6);
  thoại trên trang nghiêng thật qua span DOM + công tắc (mục 6) — đã xác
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

### Giới hạn còn lại

- File mô hình int8 chỉ ~87 MB (đã đổi từ FP32 ~234 MB sang bản lượng tử
  của MoxhiMT-60, 12/2026).
- Bản xuất ONNX int8 do người dùng cộng đồng (yennguyen45) duy trì, không
  phải chính chủ DanVP — nếu repo đó đổi/biến mất, cần tự xuất hoặc tìm bản
  khác (kiểm tra chữ ký đồ thị bằng `hack/reproducer/moxhi60check`).
- Mô hình 60M trần vẫn có giới hạn: câu dài có thể lặp/trôi nghĩa, tên riêng
  và từ hiếm hay sai; dịch theo câu nên mất mạch nối (đại từ dễ đoán sai).
- Chuyển phồn thể mới đổi theo từng chữ, chưa đổi theo cụm từ.
- Giấy phép: mô hình gốc Apache-2.0 (giữ NOTICE của tác giả khi phân phối),
  bản xuất ONNX CC-BY-4.0 — thoáng hơn hẳn CC BY-NC trước đây.
- Nghiêng thoại trên trang mặc định **tắt**. Nếu thấy nó phá chọn chữ /
  tô sáng đọc to / khôi phục trang ở đâu, tắt công tắc là về nguyên trạng.
- Khung dịch và trang đều chưa xử lý **lời thoại trải nhiều câu** (ngoặc mở
  ở câu trước, ngoặc đóng ở câu sau): mỗi câu được quét độc lập nên cặp
  không trọn trong một câu sẽ không được tô.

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
`MoxhiModelStore`, `MoxhiTokenizer`, `MoxhiConfig`, `MoxhiOnnxTranslator`,
`MoxhiBeamSearch`, `MoxhiTranslationService`, `MoxhiSettingsRows`,
`MoxhiPreferences`, `MoxhiDialogueText`, `MoxhiCompare.kt`,
`MoxhiTextConverter`, `MoxhiSimplifiedContainer`; thư mục test
`app/src/test/.../mymoxhimt/`; và `app/src/main/assets/mymoxhimt/trad_simp.txt`.
