# Hy-MT3 — dịch trên máy, đa ngôn ngữ (ĐÃ GỠ — 12/2026)

> **Tình trạng: đã gỡ khỏi app.** Lý do: model 1.8B chạy trên điện thoại
> chỉ đạt ~6 chữ/giây (đo trên chip MediaTek) — dịch một câu mất mấy giây,
> đọc vậy không xuể. Hạ GPU thì máy MediaTek không có cửa. Toàn bộ code
> `myhyllm/`, thư viện llama-bro, chuỗi `hy_*` và chỗ nối đã xóa sạch;
> `minSdk` trả về 26 như bản gốc. Giữ lại file này để đừng lặp lại hai sai
> lầm bên dưới ("kiến trúc bài học xương máu"). Muốn xem code cũ: tìm commit
> có thư mục `app/src/main/kotlin/com/chmouel/liseur/myhyllm/` trong lịch sử
> git của fork.

## Hy-MT3 — đã nối vào app (kiến trúc thư viện nhúng)

- **Mục đích**: thêm cách dịch thứ hai chạy ngay trên điện thoại, do người
  dùng tự chọn. Khác MoxhiMT (chỉ Trung→Việt, mô hình nhỏ), Hy-MT3 của Tencent
  dịch được nhiều cặp ngôn ngữ (nguồn nào cũng nhận, đích chọn trong ~22 ngôn
  ngữ) và dịch trơn mạch hơn. Toàn bộ chữ của sách không rời máy.

- **Kiến trúc (bài học xương máu)**:
  - Attempt đầu: tải `llama-server` của llama.cpp về rồi chạy như tiến trình
    con. **Thất bại trên máy thật**: Android 10+ (SELinux, siết mạnh trên
    ColorOS) CẤM app chạy file nhị phân do chính app ghi vào vùng dữ liệu —
    đo được `forkAndExec error=13 Permission denied` dù file đã đặt
    "chỉ đọc + chạy được". (Máy tính và adb shell chạy được vì không bị luật
    này.)
  - Hiện tại: dùng **llama-bro** (`io.github.whyisitworking:llamabro`, Maven
    Central, Apache-2.0) — thư viện nhúng lõi server của llama.cpp chạy
    **trong tiến trình app** (cùng kiến trúc LightRead dùng, nhưng LightRead
    là AGPL nên chỉ tham khảo cách làm, không bê code). `.so` của llama.cpp
    nằm sẵn trong APK (thư mục lib của app — Android luôn cho nạp), chỉ
    **file model** (~1.35 GB) là tải về lúc dùng. llama-bro 2.4.0-alpha đóng
    gói llama.cpp b12979 — đúng bản đã test chạy Hy-MT3 thành công.

- **Cách chạy**:
  ```
  Người dùng chọn cách dịch "Hunyuan Hy-MT3" rồi bấm Dịch
    └─ HyLlama: llama-bro nap model GGUF (lan dau ~5-8s, giu lai)
         └─ model.chat(ChatRequest { prompt cua model card; temp 0.2… })
              └─ ghep ChatEvent.ContentDelta → cau tieng Viet
  ```

- **File mới** (tất cả trong `app/src/main/kotlin/com/chmouel/liseur/myhyllm/`):
  - `HyFiles.kt` — URL + kích thước + SHA-256 của file model GGUF (đã đối
    chiếu khớp LightRead công bố).
  - `HyStore.kt` — tải model vào `noBackupFilesDir/myhyllm/` (không vào sao
    lưu): tải qua `staging/`, vừa tải vừa tính SHA-256, đủ + khớp mới thay bản
    cũ, ghi `.meta`. Có resume mặc định của OkHttp? Không — tải lại từ đầu
    nếu đứt (đơn giản, an toàn).
  - `HyLlama.kt` — nạp model qua llama-bro (tiến trình app, `ContextSize.Fixed(4096)`),
    mỗi câu một `chat()` stateless với đúng sampling model card khuyến nghị
    (temp 0.2, top_p 0.6, top_k 20, repeat_penalty 1.05, seed 42) và
    `threads=6` (đo trên máy người dùng: 6 nhanh hơn 4); Mutex bảo
    đảm một yêu cầu một lúc; `unload()` giải phóng RAM.
  - `HyLanguages.kt` — bảng ~22 ngôn ngữ đích → tên model card mong đợi, và
    hàm dựng prompt. Hai khuôn prompt: mặc định (trang model card) và **tiên
    hiệp** (đúng mẫu "style instruction" của model card, chỉ áp cho đích tiếng
    Việt): đòi thuật ngữ Hán Việt (筑基=Trúc Cơ, 秘境=mật cảnh, 剑冢=Kiếm
    Trủng…), xưng hô cổ (ngươi/ta/hắn/nàng). Đã A/B trên máy tính: khác hẳn
    văn phong, đúng chất truyện. Pure, có unit test.
  - `HyPreferences.kt` — công tắc "van phong tien hiep" (`xianxia_style`, mặc
    định **bật**), SharedPreferences `myhyllm`, StateFlow chia sẻ toàn cục như
    MoxhiPreferences.
  - `HyTranslationService.kt` — nối vào hệ thống cách dịch của app (`id=hyllm`),
    báo `NeedsDownload` khi chưa tải, `configured` khi đã sẵn sàng, cache theo
    SHA-256 của model, lỗi đổi sang `TranslationError` chung của app.
  - `HySettingsRows.kt` + hộp thoại tải — hàng Cài đặt: trạng thái, nút tải
    model (tiến độ MB), nút "Stop the engine" (giải phóng model khỏi RAM),
    xóa file.

- **Chỗ nối trong code gốc** (đều có comment `Fork hook`):
  - `gradle/libs.versions.toml` — thêm `llamaBro` + hai khai báo thư viện.
  - `app/build.gradle.kts` — `platform(llamabro-bom)` + `implementation(llamabro)`;
    **`minSdk` 26 → 29** (đòi hỏi của llama-bro; máy dùng là Android 16).
  - `app/src/foss/.../TranslateFeatureFactory.kt` — 1 dòng vào danh sách cách
    dịch. Gỡ: xóa import + dòng.
  - `app/src/play/.../TranslateFeatureFactory.kt` — y như trên.
  - 9 file `res/values*/strings.xml` — chuỗi `hy_*` (12 khóa, `hy_label`
    `translatable="false"`). Gỡ: xóa dòng `hy_`.
  - Bảng chính xác ở `MY_CHANGES.md`.
  - Ngoài repo (máy dev): `~/.gradle/gradle.properties` ép Kotlin chạy daemon
    riêng 4GB — không đụng repo.

- **Đã kiểm tra**:
  - `HyLanguagesTest` (4 case): bảng ngôn ngữ + khuôn prompt — đạt.
  - `testPlayDebugUnitTest` filter `myhyllm` + `mymoxhimt` — đạt.
  - **Trên điện thoại thật (qua adb, ngoài app)**: llama.cpp `b12977` + model
    Hy-MT3 Q4_K_M chạy được, nạp ~5 giây, dịch đúng, 5.8–6.5 tok/s; qua đó
    cũng xác định được luật SELinux chặn exec (lý do đổi kiến trúc).
  - **Trên app thật**: vòng tải model trong app ĐÃ chạy thành công tới từng
    byte SHA khớp (khi còn kiến trúc tiến trình con); vòng dịch qua llama-bro
    trong app — đang kiểm tra trên máy người dùng.

- **Cách gỡ bỏ**: xóa thư mục `app/src/main/kotlin/com/chmouel/liseur/myhyllm/`
  và `app/src/test/.../myhyllm/`; xóa các dòng llamabro trong toml +
  build.gradle.kts (và trả minSdk 26 nếu muốn); xóa 2 dòng × 2 file
  `TranslateFeatureFactory`; xóa các dòng `hy_` trong 9 file strings. App về
  như trước (còn MoxhiMT).

- **Lưu ý**:
  - Model `Apache-2.0`; llama.cpp `MIT`; llama-bro `Apache-2.0` — tự do dùng.
  - Tải nặng ~1.35 GB, nên cắm sạc khi tải lần đầu.
  - Muốn đổi sang bản Hy-MT3 khác (nhẹ hơn / mới hơn): đổi URL + SHA + tên file
    trong `HyFiles.kt`.
  - llama-bro là bản 2.4.0-alpha: nếu nâng cấp thư viện, theo dõi API
    `loadModel/chat` có đổi không.
  - Chưa tối ưu: GPU/Vulkan (llama-bro có module `llamabro-opencl`/`hexagon`
    cho chip Qualcomm/Adreno — máy bạn MediaTek nên bỏ qua), batch cả trang.
