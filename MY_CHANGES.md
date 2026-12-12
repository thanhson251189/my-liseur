# Thay đổi của fork này

File này ghi lại phần code của riêng fork này, tách biệt với code gốc Liseur.
Đọc file này là hiểu được: tính năng mới nằm ở đâu, chạy theo logic nào,
đã sửa code gốc ở những chỗ nào, và muốn bỏ đi thì gỡ ra sao.

## Quy tắc làm việc

1. Tính năng mới viết trong module/hộp riêng, dạng bật/tắt.
2. Sửa code gốc càng ít càng tốt: chỉ thêm chỗ nối nhỏ nhất để bật tính năng.
   Tắt tính năng thì app chạy như bản gốc.
3. Không refactor và không format lại code cũ.
4. Mỗi lần chỉ làm một việc. Giải thích đơn giản, ngắn gọn.
5. Mục tiêu: repo gốc có cập nhật thì vẫn cập nhật theo được.
   Khi cập nhật từ repo gốc, kiểm tra lại các chỗ nối đã ghi trong file này.
6. Trước khi sửa một khu vực, đọc phần liên quan trong `AGENTS.md` và `DEVELOPER.md`.
7. Kiểm tra sau khi sửa: dùng Gradle wrapper, chủ yếu bản `play`.
   Chạy thêm bản `foss` khi đụng vào phần dùng chung hoặc trước khi phát hành.

## Tổng quan: tính năng MoxhiMT chạy như thế nào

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

- Chỉ tải đúng 4 file FP32 từ repo chính chủ `DanVP/MoxhiMT-30-onnx`,
  theo link `/resolve/main/` (không khóa cứng bản cũ):
  `config.json`, `tokenizer.json`, `onnx/encoder_model.onnx` (~116 MB),
  `onnx/decoder_model_merged.onnx` (~108 MB).
- Nơi lưu: `noBackupFilesDir/mymoxhimt/fp32/` trong máy (không vào bản sao lưu).
  Mỗi file tải xong có 1 file `.meta` ghi etag, kích thước, SHA-256 lúc tải.
- Cách tải (quan trọng nhất là không bao giờ làm hỏng bản cũ):
  1. Tải từng file vào thư mục tạm `staging/` trước, ghi SHA-256 trong lúc tải.
  2. File nào tải thiếu (lệch kích thước khai báo) thì báo lỗi, dừng ngay.
  3. Chỉ khi **đủ cả 4 file** nguyên vẹn mới thay bản cũ (đổi tên file vào chỗ chính,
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
   (byte-fallback) — nhờ vậy ký tự hiếm không bị mất thành dấu `�`.
   Nếu tắt byte-fallback thì thành `<unk>`.
5. Thêm mã kết thúc `</s>` ở cuối câu (đúng như post-processor của file gốc,
   file này không thêm mã bắt đầu).

Đi từ mã số về chữ: dừng ở `</s>`, bỏ qua `<pad>`/`<s>`, `<unk>` thành `�`,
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
   không dùng bộ nhớ đệm (cache) của mô hình. Lý do thực tế: đã thử trên
   máy tính với file FP32 thật — nhánh cache của bản xuất này cho kết quả
   sai/liên tục lặp (đầu ra encoder-KV của nó có hình dạng hỏng `0×8×1×56`),
   còn nhánh tính lại cho đúng câu mẫu của tác giả. Các đầu vào *past* rỗng
   chỉ để lấp chỗ mà đồ thị mô hình bắt buộc có, nhánh này bỏ qua giá trị đó.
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
5. Dừng khi đã có 4 ứng viên về đích, hết ứng viên sống, hoặc đủ 128 mã số mới.
6. Chọn ứng viên về đích (hoặc ứng viên sống nếu chưa có ai về đích) có
   điểm **chuẩn hoá theo độ dài** cao nhất: điểm chia độ dài^0.6.
   Chuẩn hoá này để câu dài không bị thua thiệt oan và câu ngắn không
   thắng chỉ vì ít chữ.

Đánh đổi: chậm hơn greedy vài lần (2 file FP32 chạy lại từ đầu cho từng
ứng viên từng bước), đổi lại ít lặp câu và đúng nghĩa hơn.
Repo tác giả còn bản ONNX lượng tử int8 (~60 MB tổng) chạy nhanh hơn
nhiều — chưa đưa vào vì yêu cầu ban đầu là bản FP32 gốc.

Định danh cache: `MoxhiTranslationService.model()` trả dấu vân của file
encoder kèm hậu tố `-beam4`. Đổi mô hình hoặc đổi cách giải mã là đổi
định danh, bản dịch cũ trong cache không bị lấy lại nhầm.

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
- Hàng cài đặt của MoxhiMT gồm: trạng thái mô hình, nút tải/xóa, tiến độ
  tải theo MB, nút kiểm tra cập nhật, và 3 công tắc ở mục 6–7. Dòng cuối
  ghi công tác giả DanVP + giấy phép CC-BY-NC-4.0 (chỉ dùng cá nhân).

## 6. Hiện thị song ngữ và in nghiêng hội thoại

File dễ hỏng nhất là `reader/PageSwaps.kt` (chỗ thay chữ trong trang khi
dịch cả trang) — nó chỉ thay được chữ thường, nên hai tính năng này làm
ở **khung dịch câu được chọn**, đúng như đã thỏa thuận:

- **Song ngữ**: khung dịch của app gốc vốn đã hiện câu gốc ở trên (nhỏ,
  nghiêng, mờ), bản dịch ở dưới. Yêu cầu chốt: khung dịch **luôn luôn**
  song ngữ ở chế độ này, bất kể công tắc — công tắc "Show the original
  sentence" của fork (mặc định bật) chỉ điều khiển dịch cả trang (mục dưới).
- **In nghiêng hội thoại**: `MoxhiDialogueText.kt` tìm các khoảng chữ
  nằm trong cặp ngoặc `"..."`, “...”, 「...」, 『...』 (kể cả dấu ngoặc).
  Ngoặc không có cặp đóng thì bỏ qua, không in nghiêng cả câu.
  Chỉ áp dụng cho bản dịch của MoxhiMT trong khung dịch câu;
  nút chép kết quả vẫn chép chữ thuần, không kèm định dạng.
  **Sửa lỗi (lần này)**: khung dịch trước đây chỉ xin hệ thống "chữ nghiêng"
  và giao phó cho phông chữ của máy — mà phông nghiêng thật của chính app
  không dùng được: `Literata-Italic.ttf` chỉ nghiêng -2° (gần như thẳng) và
  thiếu chữ `ủ`; Atkinson không có chữ Việt. Nay ép khung dịch vẽ bằng
  `fonts/Inter-Italic.ttf` (đã có sẵn trong app, nghiêng thật -9.4°, đủ chữ
  Việt, OFL) qua helper `moxhiDialogueItalicFamily()` trong module
  `mymoxhimt`. Máy nào cũng nghiêng rõ, không phụ thuộc phông hệ thống.
- **Thoại trên trang dịch — nghiêng thật bằng phần tử DOM (mặc định tắt)**:
  tô bằng CSS Highlight từng thử (font-style bị chuẩn trình duyệt **cấm** trên
  `::highlight()`, một lần đổi sang gạch đứt nét rồi cũng gỡ). Cách cuối cùng:
  cờ `italic` đi kèm swap (chỉ MoxhiMT khi công tắc *"Italicize dialogue on
  translated pages"* bật — đọc từ `MoxhiPreferences.italicDialogue`, mặc định
  **false**), xuống JS qua `sync()`. Sau mỗi đợt áp swap, `italiciseDialogue()`
  quét cặp ngoặc trong phần dịch (chỉ phần sau `\n` nếu song ngữ) rồi bọc từng
  khoảng bằng span nghiêng. **Công thức nghiêng chọn theo phông đang đọc**
  (`italicStyleFor`): mặc định chỉ đặt `font-style: italic !important` — đoạn
  thoại **theo đúng phông người dùng chọn** (phông có mặt nghiêng thật thì dùng,
  không có thì trình duyệt tự xiên). Hai ngoại lệ đo được trên máy: `Literata`
  (nghiêng chỉ -2°, nhìn như thẳng) và `Atkinson Hyperlegible` (mặt nghiêng không
  đủ dấu Việt) — hai phông này đoạn thoại rơi về
  `font-family: Inter, sans-serif !important` (Inter-Italic nghiêng thật -9.4°,
  đủ dấu Việt, có sẵn trong app). `italiciseDialogue()` chạy lại công thức cho
  span cũ ở mỗi đợt sync; đổi phông đọc làm trang dựng lại → sync lại → thoại đổi
  theo phông mới. Lý do không dùng `oblique 12deg`: đã đo qua Chrome DevTools
  Protocol — WebView máy này bỏ qua góc nghiêng nội tuyến, vẫn vẽ phông thẳng;
  còn `italic` không `!important` thì bị luật phông của Readium đè. Bọc xong node
  bị **đóng băng** (`frozen`): vẫn giữ bản gốc
  trong `orig`
  để khôi phục, nhưng swap sau không được render lại node đó (chữ đã dời vào
  span, render lại là nhân đôi). `restore()` mở bọc từng span, `normalize()`
  gắn lại các mảnh text, rồi mới chạy khôi phục gốc như cũ. Bật/tắt công tắc
  làm dịch trang chạy lại ngay (`ReaderScreen` hook).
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

## 8. Bảng chỗ nối vào code gốc

Mọi chỗ đều có comment `Fork hook` hoặc comment của fork. Cập nhật từ
repo gốc thì kiểm tra đúng các chỗ này:

| File gốc | Chỗ nối | Gỡ bỏ |
|---|---|---|
| `gradle/libs.versions.toml` | thêm bản `onnxruntime = "1.32.0"` + khai báo thư viện | xóa 2 dòng |
| `app/build.gradle.kts` | 1 dòng `implementation(libs.onnxruntime.android)` | xóa dòng + comment |
| `app/src/foss/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch | xóa import + dòng |
| `app/src/play/.../TranslateFeatureFactory.kt` | 1 dòng MoxhiMT vào danh sách cách dịch | xóa import + dòng |
| `app/src/main/.../translate/TranslationSheet.kt` | 2 chỗ: ẩn câu gốc theo công tắc song ngữ; in nghiêng hội thoại cho MoxhiMT (nay truyền rõ họ phông nghiêng `FontFamily` vào `BodyContent`) | xóa các khối Fork hook + import |
| `app/src/main/.../translate/PageTranslation.kt` | thêm cờ `bilingual` + `italic` vào `PageSwap`; cờ `italicDialogue` vào `SentenceTranslator`; ghép câu gốc + bản dịch khi tạo swap | xóa các khối Fork hook |
| `app/src/main/.../translate/ServiceTranslate.kt` | trả cờ song ngữ + cờ nghiêng thoại theo công tắc của MoxhiMT trong translator của trang | xóa các override + import |
| `app/src/main/.../reader/PageSwaps.kt` | gửi cờ `bilingual`/`italic` xuống JS; đặt `pre-wrap` cho đoạn song ngữ và trả lại khi khôi phục; bọc span nghiêng + đóng băng node + mở bọc khi restore | xóa các khối Fork hook trong JS + dòng JSON |
| `app/src/main/.../reader/ReaderScreen.kt` | quan sát công tắc song ngữ **và** nghiêng thoại của fork, chạy lại `changeTranslation` khi đổi | xóa khối Fork hook |
| `app/src/main/.../reader/ReaderViewModel.kt` | tham số `scriptConversion` (mặc định null), gắn trong `factory`, 1 dòng `wrapIfTraditional` trong `onCreatePublication` cạnh chỗ bọc font sẵn có | xóa tham số, lần gắn, dòng gọi, import |
| 9 file `res/values*/strings.xml` | thêm chuỗi `moxhi_*` (14 chuỗi mục 5–6 + 2 chuỗi mục 7 + 2 chuỗi công tắc nghiêng) | xóa các dòng `moxhi_` |

File mới hoàn toàn (xóa thư mục là gỡ hết): `mymoxhimt/` gồm
`MoxhiModelFiles`, `MoxhiModelStore`, `MoxhiTokenizer`, `MoxhiConfig`,
`MoxhiOnnxTranslator`, `MoxhiBeamSearch`, `MoxhiTranslationService`,
`MoxhiSettingsRows`, `MoxhiPreferences`, `MoxhiDialogueText`,
`MoxhiTextConverter`, `MoxhiSimplifiedContainer`;
thư mục test `app/src/test/.../mymoxhimt/` (5 file test);
và `app/src/main/assets/mymoxhimt/trad_simp.txt`.

## 9. Đã kiểm tra những gì

- Chạy thử thuật toán trên máy tính với 2 file FP32 thật trước khi viết code
  Android: cách vẽ ở mục 3 cho đúng câu mẫu của tác giả
  ("他抬起头，看见月光下的剑冢。" → "Hắn ngẩng đầu lên, nhìn thấy Kiếm Trủng dưới ánh trăng."),
  còn cách dùng cache cho rác — bằng chứng ghi ở mục 3.
- Tokenizer đối chiếu file thật: mã số khớp 100% với tokenizer tham chiếu
  trên 4 câu mẫu.
- Test tự động của riêng fork đạt trên cả `play` và `foss`
  (`testPlayDebugUnitTest` / `testFossDebugUnitTest` với filter `mymoxhimt`):
  tải file, cắt chữ, chạy mô hình (logic thuần), beam search,
  nhận diện/chuyển đổi phồn thể, in nghiêng hội thoại.
- Kiểm tra trên điện thoại thật qua USB debug (chỉ cài bản `.dev`):
  chuyển phồn→giản hoạt động (mục 7), dịch trang bằng beam cho tiếng Việt
  mạch lạc. Khung dịch: nghiêng rõ bằng phông Inter-Italic (mục 6).
- Lần sửa nghiêng thoại (mục 6): test `mymoxhimt` đạt, `lintPlayDebug` sạch,
  JS trích từ chuỗi Kotlin soi cú pháp `node --check` đạt, build `assemblePlayDev`
  cài lên máy thật. Khung dịch: nghiêng rõ bằng phông Inter-Italic (đã xác nhận).
  Trang dịch: nghiêng thật qua span DOM + công tắc (mặc định tắt) — **chờ bạn
  xác nhận trên máy**: bật công tắc, dịch trang, xem thoại nghiêng; thử tắt/bật
  chạy lại dịch; thử chọn chữ và đọc to trên đoạn thoại. Gạch đứt nét qua
  highlight từng thử đã gỡ hẳn.
- Test cũ hỏng sẵn trên máy Windows này (đã chạy lại trên code gốc sạch và
  hỏng y hệt, không liên quan thay đổi): 6 test nâng cấp database trong
  nhóm `translate` và 1 test `HeadingTableOfContentsOpeningTest`.

## 10. Giới hạn đã biết và hướng nâng cấp sau này

- File FP32 nặng (~234 MB tải, máy yếu dịch chậm, nhất là beam).
  Repo có bản int8 (~60 MB) và FP16 — đổi sang bản nhẹ là thay danh sách
  file ở mục 1, logic còn lại không đổi.
- Mô hình 30M trần có giới hạn: câu dài có thể lặp/trôi nghĩa, tên riêng
  và từ hiếm hay sai; dịch theo câu nên mất mạch nối (đại từ dễ đoán sai).
  Bản MoxhiMT-60 (57M) hay hơn nhưng chưa có bản ONNX đóng gói sẵn.
- Chuyển phồn thể mới đổi theo từng chữ, chưa đổi theo cụm từ.
- Giấy phép mô hình CC-BY-NC-4.0: dùng cá nhân, không thương mại.
- **Nghiêng thoại trên trang dịch (mặc định tắt, chờ xác nhận máy)**: làm bằng
  span DOM thật (xem mục 6). Nếu sau này thấy nó phá chọn chữ / tô sáng đọc to /
  khôi phục trang ở đâu, tắt công tắc là về nguyên trạng — cơ chế bọc span
  không chạy nữa. Khung dịch câu vẫn nghiêng thật (Inter-Italic đi kèm app).
- Cả khung dịch lẫn trang đều chưa xử lý **lời thoại trải nhiều câu** (ngoặc mở ở câu
  trước, ngoặc đóng ở câu sau): mỗi câu được quét độc lập nên cặp không trọn
  trong một câu sẽ không được tô.

## 11. Cách cập nhật từ repo gốc sau này

1. Cập nhật code gốc như bình thường, kiểm tra lại từng chỗ nối ở mục 8.
2. Chạy test `mymoxhimt` trên cả `play` và `foss`.
3. Build bản dev (`assemblePlayDev`), cài đè bản `.dev` trên máy
   (`adb install -r`, dữ liệu và mô hình đã tải được giữ nguyên).
   **Không** cài bản debug thường đè lên app thật — sẽ mất thư viện.
4. Mở thử một cuốn sách Trung phồn thể và một cuốn giản thể, kiểm tra
   nhật ký `moxhi-script` nếu chữ không chuyển.
