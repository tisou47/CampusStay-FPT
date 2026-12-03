# Trang Demo data mới và đồng hồ trên header

Ngày: 30/11/2026 · Nhánh: `feat/demo-page-redesign` (từ `fix/demo-clock-polish`, PR #86) · Trạng thái: chờ duyệt
Nền: `docs/superpowers/specs/2026-11-29-demo-clock-design.md` (đồng hồ demo, đã ở production).

## 1. Mục đích

Trong buổi bảo vệ, hội đồng phải **thấy được hệ thống đang ở thời điểm nào của kỳ**, và thấy mỗi lần tua tạo ra kết quả gì: bằng chứng là nghiệp vụ chạy đúng khi tới mốc. Dữ liệu đã thao tác trước đó phải còn nguyên sau mỗi lần tua. Thời gian chờ mỗi lần tua phải dễ chịu khi đang trình bày.

Đo trên local (stage B, khoảng 5.600 chỗ ở):
- Tua 6 ngày tới M7 mất 14 giây; tua 23 ngày mất 27 giây.
- Gần như toàn bộ thời gian là việc thật: nhắc thanh toán, hủy chỗ ở kỳ sau, phát mã cửa, mở đợt kiểm tra.
- Phần đi qua từng ngày chỉ tốn khoảng 0,1 giây mỗi ngày.

## 2. Mục tiêu, ngoài phạm vi, điều không được xảy ra

**Mục tiêu**
- G1. Mọi trang của mọi vai trò (web Admin, Manager, Staff, sinh viên; app sinh viên trên mọi màn hình) có **đồng hồ hệ thống trên header** khi máy chủ bật công cụ demo.
  - Màu trung tính khi ở giờ thật; màu cam, kèm "demo +N ngày", khi đang chạy trước giờ thật.
- G2. Trang Admin › Demo data gồm, theo thứ tự từ trên xuống:
  1. **Trục timeline của kỳ** có chấm "Bây giờ".
  2. **Lộ trình từng bước** của buổi demo. Bước đã qua hiện bằng chứng, bước kế tiếp có nút "Tới đây".
  3. **Nhật ký tua.**
  4. Mục **Công cụ** thu gọn: đặt lại stage, file mẫu, bảng kịch bản.
- G3. Tua **chạy nền**: bấm xong trả về ngay. Trang hiện tiến độ trực tiếp (ngày thứ mấy trên tổng số, tác vụ đang chạy, số liệu tăng dần). Xong thì bằng chứng hiện ở bước tương ứng.
- G4. Mỗi lần tua được **lưu lại** (nhật ký tua) cùng kết quả từng tác vụ. Khởi động lại máy chủ vẫn còn; đặt lại stage thì xóa, vì một buổi demo mới bắt đầu.
- G5. Dữ liệu đã thao tác được giữ nguyên qua mỗi lần tua. Điều này đã đúng: tua chỉ chạy tác vụ, không xóa gì.

**Ngoài phạm vi**
- Tăng tốc các tác vụ nghiệp vụ (gửi theo lô…) và giảm quy mô dữ liệu demo: người dùng đã chọn cách 1, chạy nền và hiện tiến độ.
- Hủy giữa chừng một lần tua.
- Đồng hồ trên production khi tắt công cụ demo.

**Điều không được xảy ra**
- A1. Máy chủ tắt `DEMO_TOOLS` mà lại hiện đồng hồ hoặc thay đổi bất cứ điều gì.
- A2. Trang đứng im không phản hồi trong lúc tua (yêu cầu HTTP treo hàng chục giây).
- A3. Hai lần tua chạy chồng lên nhau, hoặc đặt lại stage chen vào giữa một lần tua. Lần tua thứ hai bị từ chối rõ ràng; đặt lại stage chờ lần tua đang chạy xong (đã có).
- A4. Mất dữ liệu đã thao tác do tua.

## 3. Ràng buộc
- `main` tự deploy production; production bật `DEMO_TOOLS=true`, chỉ nhóm dùng. Một máy chủ API.
- Không sửa migration cũ; migration mới từ `V154__`.
- Đã có: `DemoClockService` (tua, chạy bù theo ngày, khóa `jumping`), `X-Demo-Offset`, `DemoClockBanner` (web), `DemoClockBar` (app Home), `docs/demo/exceptions.md` (lộ trình 14 bước ở dạng bảng Markdown).

## 4. Các cách đã cân nhắc

**Header**
- A: chip gọn trên thanh trên cùng.
- B: thêm dải timeline dưới header.
- **C, người dùng chọn: chip kiểu A trên web, và chip trong thanh tiêu đề của app trên mọi màn hình.**

**Trang Demo data**
- A: timeline lớn.
- B: lộ trình từng bước.
- **Người dùng chọn kết hợp:** timeline ở đầu trang cho hội đồng nhìn, lộ trình ở thân trang cho người trình bày.

**Thời gian chuyển**
- **1, người dùng chọn: chạy nền và hiện tiến độ.**
- 2: tăng tốc job. Bỏ vì đụng nghiệp vụ nhiều module ngay trước bảo vệ.
- 3: giảm dữ liệu. Bỏ vì số liệu kém ấn tượng.

## 5. Thiết kế

### 5.1 Backend
- **Header luôn có khi bật công cụ:** `DemoOffsetHeaderFilter` gửi `X-Demo-Offset` trên mọi phản hồi khi `DEMO_TOOLS=true`, kể cả giá trị `0`. Tắt công cụ thì không gửi. Client hiểu: có header thì là máy chủ demo, hiện đồng hồ; không có thì không hiện.
- **Bảng `sys_demo_jump`** (`V154__sys_demo_jump.sql`):
  - Cột: `id`, `target` (key mốc, `+1h` hoặc `+1d`), `label_vi`, `label_en`, `from_at`, `to_at`, `status` (`RUNNING`, `DONE`, `FAILED`), `stops_total`, `stops_done`, `current_job`, `results JSONB` (danh sách `{job, processed, ok, error}`), `started_at`, `finished_at` (giờ thật), `started_by`.
  - Xóa trong `DemoResetService.reset`.
  - Khi khởi động, `DemoClockLoader` đổi các dòng `RUNNING` thành `FAILED` (máy chủ dừng giữa chừng).
- **Tua chạy nền:**
  - `POST /admin/demo/clock` kiểm tra như hiện nay. Đang có lần tua `RUNNING` thì trả `409 DEMO_JUMP_RUNNING` ("Đang tua, chờ xong rồi thử lại.").
  - Nếu hợp lệ: ghi một dòng `RUNNING` cùng Audit Log, trả `202 { jumpId }`, rồi chạy các điểm dừng trên một executor riêng (một luồng, tên `demo-clock`).
  - Sau mỗi điểm dừng và mỗi tác vụ, cập nhật `stops_done`, `current_job` và `results` (cộng dồn) trong transaction riêng, để `GET` thấy tiến độ.
  - Lỗi ngoài dự kiến thì `FAILED`, độ lệch giữ ở điểm dừng cuối đã chạy.
  - Khóa `jumping` vẫn giữ suốt lần tua; đặt lại stage vẫn chờ.
- **`GET /admin/demo/clock`** thêm:
  - `running`: lần tua đang chạy, hoặc null.
  - `jumps`: nhật ký, mới nhất trước, tối đa 50.
  - `route`: các bước lộ trình (§5.2) đã gắn với mốc thật của các kỳ đang có.
  - `timeline`: kỳ N và N+1, mỗi kỳ gồm tên, mã và các mốc đã sắp theo thời gian.
- **Nhãn tác vụ cho người xem:** mỗi `CatchUpJob` thêm `labelVi` và `labelEn` để hiển thị. Ví dụ: `asg.renewal` là "Chuyển kỳ: tạo và hủy chỗ ở kỳ sau"; `asg.forfeit` là "Giải phóng giường chưa trả tiền phòng". Kết quả hiện dạng "nhãn · số".

### 5.2 Lộ trình (route)
- Nguồn: `db/demo/route.csv`, cùng định dạng phân cách `|` như `scenarios.csv`. Các cột: `step|kind|term|column|stage|title|title_vi|happens|happens_vi|see|see_vi|scenarios`.
  - `kind` là `stage` (bước "nạp stage X") hoặc `milestone` (tua tới cột `column` của kỳ `term`, với `term` là `N` hoặc `N1`).
  - `see` là tài khoản và màn hình cần mở.
  - `scenarios` là các mã D/E liên quan.
- Nội dung chuyển từ bảng 14 bước trong `tools/demo/demo-route.md`. File Markdown sẽ được `tools/demo/exceptions.mjs` sinh từ `route.csv`, để chỉ còn một nguồn.
- Kỳ N là kỳ đã công bố có `stay_start` gần nhất mà không quá ngày demo hiện tại; N+1 là kỳ kế tiếp. Không tìm thấy kỳ thì bước hiện "Nạp stage A trước".
- Một bước được tính là đã qua khi mốc của nó đã qua. Bằng chứng của bước lấy từ lần tua có `target` trùng mốc đó; nếu tới bằng +1 giờ hoặc +1 ngày thì lấy lần tua đầu tiên đi qua mốc.

### 5.3 Web
- **`DemoClockChip`** trong `BackOfficeTopBar` và `StudentTopBar`, cạnh chuông thông báo; thay thế `DemoClockBanner`.
  - Hiện khi đã thấy header `X-Demo-Offset` (`demoTime.js` thêm trạng thái `demoServer`).
  - Định dạng "⏱ T7 05/12/2026 17:01", tự cập nhật mỗi 30 giây.
  - Khi đang tua thì nền cam, thêm "· demo +5 ngày".
  - Admin bấm vào thì mở trang Demo data.
  - Trên điện thoại (thanh `MobileAppBar`): rút gọn thành "⏱ 05/12 17:01" và "+5n".
- **Trang Demo data** (thay `DemoData.jsx` và `DemoClockCard.jsx`):

```
Dữ liệu demo                                         ⏱ T7 05/12/2026 17:01 · demo +5 ngày
┌ Timeline ───────────────────────────────────────────────────────────────────────────┐
│ Fall 2026 (đang ở) → Spring 2027 (đăng ký) · xuất phát: Stage B, 30/11 16:20        │
│ ●──●──●──●──●──●──◉ Bây giờ ──○──────○──────○                                       │
│ M2  M3  ĐK  M4  M6  M7         Hết kỳ  Trả phòng  Nhận phòng                        │
│ [Tới mốc kế: Hết kỳ N · 20/12]   [+1 giờ] [+1 ngày]                                  │
└─────────────────────────────────────────────────────────────────────────────────────┘
┌ Đang tua tới "Hết kỳ N" ──────────── Ngày 12/15 ▓▓▓▓▓▓▓▓▓▓▓▓░░░ ───────────────────┐
│ Phát mã cửa · 214   Nhắc thanh toán · 380   Chuyển kỳ · 0 …   (đang chạy: Kiểm tra phòng) │
└─────────────────────────────────────────────────────────────────────────────────────┘
┌ Lộ trình demo ───────────────────────────────────────────────────────────────────────┐
│ ● 8  Hạn tiền phòng còn lại · 03/12   Sinh viên chưa trả tiền phòng mất giường…      │
│        Xem: se220004 › Phòng của tôi          ✓ Giải phóng giường · 129             │
│ ● 9  M7 Hạn phí kỳ sau · 05/12        ✓ Chuyển kỳ · 641 · Nhắc thanh toán · 1.540   │
│ ◉ 10 Hết kỳ N · 20/12  [kế tiếp]                                     [Tới đây]      │
│ ○ 11 Hạn trả phòng · 21/12                                           [Tới đây]      │
└─────────────────────────────────────────────────────────────────────────────────────┘
┌ Nhật ký tua ──┐   ▸ Công cụ: đặt lại stage · file mẫu · bảng kịch bản (thu gọn)
```

  - Xác nhận "Gõ TUA" vẫn giữ, trong hộp thoại.
  - Trong lúc tua: các nút tua bị tắt, khung tiến độ hiện, trang tự hỏi lại `GET /admin/demo/clock` mỗi giây. Xong thì làm mới mọi dữ liệu (`invalidateAll`) và cuộn tới bước vừa tới.
  - Timeline vẽ bằng HTML/CSS theo hệ thống thiết kế hiện có (`DESIGN.md`, token màu `primary`, `warning`). Khoảng cách giữa các mốc theo thời gian thật, nhưng có khoảng tối thiểu để nhãn không chồng lên nhau.
  - Cỡ chữ và tương phản đủ để chiếu: nhãn mốc tối thiểu 14px, đạt tương phản AA.

### 5.4 Mobile
- Chip đồng hồ trong `actions` của hai `AppBar` (`main.dart` khung chính, `ui.dart` trang con). Bỏ `DemoClockBar` ở Home.
- Có header thì hiện. Định dạng gọn "⏱ 05/12 17:01", thêm "· +5n" và nền cam khi đang tua.

## 6. Kiểm thử
- **Backend IT:**
  - `202` trả ngay; `GET` thấy `running` với `stops_done` tăng dần, rồi `DONE` kèm `results`.
  - Lần tua thứ hai khi đang chạy trả `409 DEMO_JUMP_RUNNING`.
  - Đặt lại stage xóa nhật ký; khởi động lại đổi `RUNNING` thành `FAILED`.
  - Header `X-Demo-Offset: 0` có khi bật công cụ, không có khi tắt.
  - `route` gắn đúng mốc của kỳ N và N+1; bước đã qua có bằng chứng.
- **Test có sẵn:** `DemoClockIT` và `CatchUpIT` đang chờ `200` đồng bộ từ `POST /admin/demo/clock`. Chuyển sang chờ `202` rồi hỏi `GET` cho tới khi `DONE`, qua một hàm trợ giúp chung trong test, giới hạn 60 giây.
- **Web:** `npm test` (thêm test cho `demoServer` trong `demoTime`, và cho hàm xếp vị trí mốc trên timeline), `npm run i18n:check`, `npm run build`. Kiểm tra bằng trình duyệt local: chip ở bốn vai trò, trang Demo data khi tua (tiến độ, bằng chứng), và khi đặt lại stage.
- **Mobile:** `flutter test` (chip hiện khi có header), `flutter analyze`.

## 7. Để builder quyết
- Tên lớp, cách trình bày nhãn tác vụ, khoảng tối thiểu giữa các mốc.
- Cách executor báo tiến độ (ghi DB mỗi tác vụ, hay mỗi điểm dừng cộng với `current_job` giữ trong bộ nhớ).

## 8. Quyết định tôi tự đặt (người dùng kiểm tra lại)
- Lần tua thứ hai khi đang tua bị từ chối (409), không xếp hàng chờ.
- Nhật ký tua bị xóa khi đặt lại stage.
- Lộ trình lưu ở `db/demo/route.csv` và là nguồn duy nhất; bảng Markdown được sinh từ đó.
- Chip đồng hồ thay banner hiện tại ở web và app.
- Không có nút hủy một lần tua đang chạy.
