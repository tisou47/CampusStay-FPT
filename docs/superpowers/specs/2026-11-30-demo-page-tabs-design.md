# Trang Demo data: chia tab, gộp stage và tài khoản kịch bản vào lộ trình

Ngày: 30/11/2026 · Nhánh: `feat/demo-page-tabs` (từ `main` @ `cb45d9e0`) · Trạng thái: chờ duyệt
Nền: `2026-11-30-demo-page-redesign-design.md` (đã ở production).

## Mục đích
Trên production, người dùng thấy trang Demo data quá dài. Ngoài ra, phần chọn stage và bảng tài khoản kịch bản lặp lại những gì lộ trình đã thể hiện.

Mong muốn:
- chia trang thành tab;
- gộp stage và tài khoản kịch bản vào lộ trình;
- mỗi kịch bản D chỉ ghi tài khoản nào đang ở trạng thái nào. Trạng thái **đọc trực tiếp từ hệ thống**, để sau mỗi lần tua người xem thấy nó đổi đúng mốc.

**Không làm:**
- viết câu trạng thái riêng cho từng kịch bản;
- trạng thái cho tài khoản Staff, Manager, Admin;
- thay đổi lần tua hay nhật ký tua.

## Các cách đã cân nhắc
1. **Dùng lại cổng `StudentRecords`.** Người dùng đã chọn cách này. Bốn module APP, ASG, BIL, REQ đã cung cấp các bản ghi gần nhất của một sinh viên, đúng như trang Manager › Sinh viên đang dùng. Cách này đúng quy tắc phân lớp.
2. **SQL riêng cho demo.** Câu chữ tự do hơn, nhưng phá quy tắc phân lớp.
3. **Web gọi API của Manager cho từng tài khoản.** Khoảng 30 request mỗi lần làm mới.

## Thiết kế

**Backend**
- `GET /admin/demo/accounts` (chỉ Admin, khi bật `DEMO_TOOLS`) trả về `{ items: [{ scenario, account, role, records: [{ kind, id, title, detail, status, amount, at }] }] }`.
  - Mỗi kịch bản trong `scenarios.csv` cho ra một dòng cho mỗi tài khoản. Placeholder `{S40}`, `{D1}`… được điền như hiện nay.
  - Tài khoản sinh viên là chuỗi khớp mã `xx999999`. Hệ thống tìm theo mã trong `auth_student` (chỉ đọc, như `DemoResetService`), chỉ tài khoản demo (`auth_user.demo`); `se210012/13` là hai mã. Mỗi section của `StudentRecords` lấy 1 bản ghi gần nhất; riêng hóa đơn lấy 2 (`limit = 2`).
  - Tài khoản Staff, Manager, Admin có `records` rỗng.
- API này **tách khỏi** `GET /admin/demo/clock`: trang hỏi lại `/clock` mỗi giây trong lúc tua, còn `/accounts` chỉ tải khi mở tab Lộ trình, sau mỗi lần tua xong và sau mỗi lần đặt lại stage. Như vậy tránh được khoảng 120 truy vấn mỗi giây.
- Mỗi `RouteStep` của `/clock` vẫn giữ trường `scenarios` (các mã D). Các kịch bản không gắn với bước nào (D02, D06, D07, D08, D13–D16) được web gom vào nhóm "Chạy suốt kỳ".

**Web (Admin › Demo data)**
```
Dữ liệu demo                     Đặt lại gần nhất: stage B, 30/11 17:42, admin01
[ Lộ trình ]  [ Nhật ký tua ]  [ File mẫu ]
── Lộ trình ───────────────────────────────────────────────────────────────────────
Timeline học kỳ  ●──●──◉ Bây giờ ──○   [Tới mốc kế] [+1 giờ] [+1 ngày]
(khung tiến độ khi đang tua)
① Hệ thống mới                                                    [Nạp stage 0]
   D01 manager01 · Manager › Đăng ký › Đề nghị mở đợt
② Mở yêu cầu kỳ sau và đăng ký                                    [Nạp stage A]
   D03 se220001 · Đơn APP-SP27-…: Chờ xác nhận cọc · Hóa đơn cọc: Chờ xác nhận
⑧ Hạn tiền phòng còn lại · 03/12        ✓ Giải phóng giường · 129        [Tới mốc]
   D09 se220004 · Đơn: Mất giường · Hóa đơn tiền phòng: Đã hủy
… Chạy suốt kỳ: D02 D06 D07 D08 D13–D16 (cùng định dạng)
```
- **Tab Lộ trình:** timeline, khung tiến độ, các bước kèm kịch bản D và trạng thái trực tiếp.
  - Bước "Nạp stage X" có nút đặt lại. Nút mở hộp thoại "Gõ RESET", dùng `POST /admin/demo/reset` như hiện nay, và bị tắt khi đang tua.
- **Tab Nhật ký tua:** nhật ký hiện có.
- **Tab File mẫu:** danh sách file mẫu hiện có.
- Bỏ khỏi trang: thẻ chọn stage, bảng tài khoản kịch bản, và mục "Công cụ".
- Tab đang chọn lưu trên URL (`?tab=`), để tải lại trang vẫn giữ tab.
- Nhãn trạng thái (tiếng Anh theo hợp đồng API) được dịch qua `tr()`. Nhãn nào chưa có tiếng Việt thì thêm vào `vi-office.js`.

## Kiểm thử
- **IT:**
  - `/admin/demo/accounts` chỉ cho Admin và trả 409 khi tắt `DEMO_TOOLS`;
  - một sinh viên test seed có đơn thì có bản ghi `application`;
  - tài khoản Staff có `records` rỗng.
- **Web:** `npm test` (thêm một hàm thuần gom kịch bản theo bước, có test), `npm run i18n:check`, `npm run build`.
- **Trình duyệt:** nạp stage B, mở tab Lộ trình, xem dòng của se220004. Tua tới "Hạn tiền phòng còn lại", rồi xem dòng đổi sang "Mất giường".

## Quyết định tôi tự đặt
- Dùng một API riêng `/admin/demo/accounts`, không gộp vào `/clock`.
- Hóa đơn lấy 2 bản ghi, các section khác lấy 1.
- Tab lưu trên URL.
- Bỏ mục "Công cụ": nút đặt lại chuyển vào các bước stage, file mẫu sang tab riêng.
- Mô tả dài của stage bỏ đi; tiêu đề và câu "chuyện xảy ra" của lộ trình thay thế.
