# Kịch bản demo theo timeline: nạp giai đoạn A một lần, sau đó chỉ tua

Theo **Admin › Hệ thống › Dữ liệu demo › Lộ trình demo** (`backend/src/main/resources/db/demo/route.csv`, 14 bước).
Không còn nạp giai đoạn B hay D: dữ liệu của mỗi mốc do hệ thống tự sinh khi tua đồng hồ. **Đám đông demo** (`DemoCrowd`, ADR-37) đóng vai các sinh viên, nhân viên và quản lý không thuộc kịch bản: duyệt đơn, xếp phòng, trả tiền, chốt điện nước, trả phòng, đổi mã cửa, kiểm tra phòng trước nhận phòng, nộp biên bản kiểm kê. Nó chừa lại vài ca ở Block A để người demo làm trực tiếp.

Đã chạy thử toàn bộ trên bản local ngày 03/12/2026: nạp A rồi tua qua từng mốc. Ngày trong ngoặc là của lần chạy thử. Nếu nạp A vào ngày khác, mọi mốc dời theo. **Tên sinh viên do đám đông chừa lại có thể khác giữa các lần nạp**, nên mỗi bước có ghi chỗ tìm họ trên màn hình.

**Quy ước**
- Mọi tài khoản có đuôi `@fpt.edu.vn`, mật khẩu `123`. Đăng nhập ở trang đăng nhập, tick **Ghi nhớ đăng nhập**.
- `Menu › Mục` là đường đi trên thanh bên trái. **Đậm** là nút hoặc ô phải bấm/nhập.
- Tua: **admin01** › Lộ trình demo › dòng của mốc › **Tới mốc** → gõ `TUA` → xác nhận. Giữa hai mốc có thể bấm **+1 giờ** / **+1 ngày** ở khung **Tua đồng hồ**.
- **Tua không lùi được.** Muốn tập lại từ đầu thì nạp lại **giai đoạn A** (bước 2).
- Một lần tua mất từ vài giây tới **3–5 phút**. Lâu nhất là Hết kỳ ở và Hạn trả phòng, vì đám đông trả phòng cho cả nghìn người. Hãy tua trước khi lên trình bày, hoặc tua trong lúc nói phần giới thiệu.
- Thao tác của nhân viên ngoài ca 07:00–19:00 hiện hộp **"Ngoài ca làm"** → bấm **Xác nhận và tiếp tục**.
- **Không bấm "Nạp giai đoạn 0"** (bước 1): nó xóa mọi học kỳ.

## Tổng quan

| Màn | Ở Lộ trình | Thời điểm (lần thử) | Ai làm | Nội dung |
|---|---|---|---|---|
| 1 | Bước 2 · giai đoạn A (đã nạp, chưa tua) | 03/12/2026 | staffa01, staffa02, sinh viên tầng 7–9, manager01 | Phần 1 điện nước · Phần 2 bảo trì · Phần 3 report 1 và report 2 tầng 9 |
| 2 | Bước 3 → 9 · Tới mốc lần lượt | 09/12 → 02/01 | admin01, manager01 | Đăng ký kỳ sau chạy hết (đám đông lo) |
| 3 | Bước 10 · Hết kỳ ở | 17/01/2027 | staffa01, staffa02 | Phần 4 trả phòng · mã cửa · report 1 · bảo trì từ kiểm tra |
| 4 | Bước 11 · Hạn trả phòng | 18/01/2027 | staffa01 | Phần 5 trả phòng quá hạn, tiền đền nội thất |
| 5 | Bước 12 · Mở nhận phòng (+1 ngày nếu cần) | 20/01/2027 | sinh viên mới, staffa01 | Phần 6 report 2: khớp, lệch nhỏ, lệch lớn |
| 6 | Bước 13 · Hết hạn nhận phòng | 26/01/2027 | staffa01 | Biên bản chưa nộp lấy report 1 |

---

## Màn 1 · Giai đoạn A (trạng thái hiện tại của production)

Timeline: kỳ **Fall 2026** đang ở (hết kỳ 17/01/2027). Kỳ **Spring 2027** đang mở đăng ký và nhận yêu cầu kỳ sau. Các mốc kế tiếp: M3 Đóng yêu cầu (09/12), Đóng đăng ký (12/12), M4 (16/12), công bố kết quả (18/12), M5 (20/12), M6 (22/12), Hạn tiền phòng còn lại (31/12), M7 (02/01), Hết kỳ ở (17/01), Hạn trả phòng (18/01), Nhận phòng 20–26/01.

**Lời nói:** "Hệ thống chạy theo một timeline cố định. Em mở ở giữa kỳ Fall 2026 và tua dần tới hết đợt nhận phòng của Spring 2027. Ở mỗi mốc, phần việc của số đông hệ thống đã làm sẵn, em làm trực tiếp các ca còn lại."

### Phần 1 · Điện nước và nợ (D07)

**Bước 1.1 · staffa01 nhập chỉ số tháng**
1. **admin01** › Lộ trình demo › tab **File mẫu** → tải file **chỉ số điện nước Block A** (`demo-meter-readings-block-a.csv`).
2. Đăng nhập **staffa01**, thanh trên cùng **Học kỳ** = Fall 2026.
3. `Vận hành › Chốt chỉ số điện nước` → kỳ **12/2026** → **Tải lên tệp đã điền** → chọn file vừa tải.
4. **Không bấm "Chốt kỳ và lập hóa đơn"**: kỳ tháng 12 chưa hết. Đến Hết kỳ ở (màn 3), đám đông chốt kỳ này cho cả 8 tòa và hóa đơn tháng 12 tự ra.

**Bước 1.2 · ba bậc nợ**
- **se200001** (A-701) › `Thanh toán`: hóa đơn tháng 10 **Quá hạn**, có **cảnh báo lần 1**.
- **se200003** (A-702) › `Thanh toán`: hai tháng quá hạn, **cảnh báo cuối** có ngày chấm dứt.
- **se200004** (A-703) › `Phòng của tôi`: **thông báo chấm dứt ở**, phải dọn đi trong vài ngày.

**Lời nói:** "Hóa đơn quá hạn đi theo ba bậc: cảnh báo lần 1, cảnh báo cuối có ngày chấm dứt, rồi chấm dứt ở."

### Phần 2 · Bảo trì và SLA (D06)

1. **staffa02** › `Vận hành › Bảo trì`: yêu cầu khẩn về **máy lạnh của se200009**, còn khoảng 1 giờ tới hạn SLA → **Bắt đầu** → xử lý xong (ghi cách sửa).
2. **se200009** › `Bảo trì` → yêu cầu vừa xong → **xác nhận đã sửa**. Lịch sử của món đồ ghi lại lần sửa.
3. **manager01** › `Vận hành › Yêu cầu quá hạn`: yêu cầu của **se200010** quá hạn và chưa giao → giao lại cho một nhân viên.

### Phần 3 · Report 1 và report 2 tầng 9 Block A (D14, D15, D16)

**Lời nói:** "Report 1 là bản kỹ thuật viên kiểm phòng trước khi giao. Report 2 là biên bản sinh viên tự khai khi nhận phòng. Hai bản được so với nhau."

**Bước 3.1 · staffa02 kiểm A-901 (report 1)**
1. **staffa02** › `Vận hành › Kiểm tra phòng` → đợt **"Kiểm tra phòng trước nhận phòng · Tòa A"** (5 phòng tầng 9, A-902…A-905 đã xong).
2. Bấm **A-901** (*Cần làm*):
   - **1. Công tơ điện nước**: Điện `1650`, Nước `45`;
   - **2. Danh mục & nội thất**: **Đánh dấu tất cả Tốt / Đạt**, rồi đổi **Bàn học · Giường B** thành **Hư hơn một nửa**, ô **Bạn thấy gì?** nhập `Gãy một chân bàn`.
3. **Lưu phòng** → A-901 thành **Xong**, có đơn bảo trì **MR-…** cho cái bàn → **Nộp kết quả** → tick cam kết → **Gửi kết quả**.

**Bước 3.2 · staffa01 đổi mã cửa A-901 → SA210001 nhận phòng**
1. **staffa01** › `Phòng › Mã cửa` → tab **Cần đổi mã** → **A-901** → **Đổi mã** → **Nhập mã** `246810` → **Dùng mã này** → **Khóa đã dùng mã này**.
2. **sa210001** › `Phòng của tôi` → **Xem mã cửa**. **Kiểm kê nhận phòng** đã tự mở → khai từng món, công tơ đúng report 1 (`1650` / `45`) → **Nộp biên bản** → **Đã chốt**.

**Bước 3.3 · các ca còn lại của tầng 9**
- **sa210003** (A-902): biên bản mở nhưng chưa khai gì → tự khai như bước 3.2.
- **sa210005** (A-903 · A): đã nộp, **thiếu tủ quần áo** và công tơ cao hơn 43,5 kWh (**Lệch lớn**) → **staffa01** › `Nhận & trả phòng › Biên bản kiểm kê nhận phòng` → tab **Cần xem** → bấm tên → **Kiểm tra phòng cùng sinh viên** → hẹn giờ.
- **sa210009** (A-904): đã hẹn xuống phòng 16:00 hôm nay → tab **Xuống phòng** → **Ghi nhận thực tế** → ghi bàn học **Hư hỏng** → **Gửi cho sinh viên** → **sa210009** bấm **Đồng ý**.
- **sa210010** (A-905): `Phòng của tôi` có yêu cầu **xác nhận đã làm hỏng một thiết bị dùng chung** → xác nhận (tính khi trả phòng) hoặc từ chối (manager01 quyết ở `Phê duyệt › Phí trả phòng`).

---

## Màn 2 · Bước 3 → 9: đăng ký kỳ Spring 2027 (đám đông lo)

**admin01** › Lộ trình demo, tua lần lượt từng dòng. Sau mỗi lần tua, trang hiện các tác vụ đã chạy và số việc của từng tác vụ. Lần chạy thử:

| Bước · mốc | Hệ thống và đám đông làm (lần thử) | Mở ra xem |
|---|---|---|
| 3 · M3 Đóng yêu cầu (09/12) | Đám đông duyệt 290 đơn đăng ký; 873 chỗ "chờ gia hạn" bị hủy; 79 đơn chưa đóng cọc hết hạn | manager01 › `Cư dân › Yêu cầu kỳ sau` |
| 4 · Đóng đăng ký (12/12) | Tạo các đợt kiểm tra định kỳ | — |
| 5 · M4 Hạn duyệt (16/12) | Nhắc yêu cầu chưa duyệt | — |
| (công bố kết quả 18/12, nằm trong lần tua bước 6) | Đám đông duyệt yêu cầu kỳ sau, chạy và **chốt xếp phòng** từng tòa | manager01 › `Đăng ký › Xếp phòng` |
| 6 · M5 Đối soát (20/12) | Đám đông tải danh sách đang học | manager01 › `Cư dân › Đối soát` |
| 7 · M6 Phát hành phí (22/12) | Phí kỳ sau được phát hành, khoảng 1.800 hóa đơn được trả rải rác các ngày sau | manager01 › `Tài chính › Xác nhận thanh toán` |
| 8 · Hạn tiền phòng (31/12) | ~1.600 khoản đã trả; **67 giường mất** vì chưa trả tiền phòng (giữ cọc) | manager01 › `Đăng ký › Xếp phòng` |
| 9 · M7 Hạn phí kỳ sau (02/01) | 186 phí kỳ sau chưa trả bị hủy, giường được giải phóng | manager01 › `Đăng ký › Xếp phòng › Vòng 2` |

**Lời nói:** "Đây là phần đăng ký của các bạn khác trong nhóm. Em tua qua để kỳ mới có đủ người ở và kỳ cũ có người rời đi cho các luồng của em."

---

## Màn 3 · Bước 10 · Hết kỳ ở Fall 2026 (17/01/2027)

**admin01** › dòng **10** → **Tới mốc** (3–5 phút). Lần thử, đám đông làm 2.863 việc:
- trả phòng tại quầy cho khoảng **40 % người rời đi** (429 người), số còn lại để tới hạn;
- **chốt kỳ điện nước 12/2026** của cả 8 tòa, hóa đơn tháng 12 ra;
- đổi mã cửa các phòng đã trống;
- tạo đợt **"Kiểm tra phòng trước nhận phòng · Tòa A"** cho các phòng sẽ có người mới (30 phòng) và kiểm gần hết; món **Hư hỏng / Hao mòn** tự tạo đơn bảo trì (44 đơn).

Chừa lại cho người demo:

| Việc | Lần thử | Tìm ở đâu |
|---|---|---|
| 3 người rời đi Block A chưa trả phòng | SE200209 Nguyen Phuoc Khanh (A-1001 · B), SS180251 Duong Tuan Hai (A-1002 · A), SE210375 Doan Cong Nam (A-1003 · A) | staffa01 › `Nhận & trả phòng › Trả phòng` (Học kỳ Fall 2026), danh sách chưa trả phòng |
| Sinh viên kịch bản rời đi | **se210004** (A-503, D11), se210003 (A-502), cư dân các phòng demo A-50x, A-70x, A-80x, A-90x | cùng chỗ |
| 3 phòng report 1 chưa kiểm | A-901, A-906, A-907 | staffa02 › `Vận hành › Kiểm tra phòng` → đợt "Kiểm tra phòng trước nhận phòng · Tòa A" ngày 18/01 |
| 1 phòng Block A cần đổi mã | phòng đầu tiên đám đông bỏ qua | staffa01 › `Phòng › Mã cửa` → tab **Cần đổi mã** |
| Đơn bảo trì từ kiểm tra | MR-… (đã giao staffa02) | staffa02 › `Vận hành › Bảo trì` |

### Phần 4 · Trả phòng tại quầy

**Lời nói:** "Khi trả phòng, nhân viên ghi công tơ cuối và tình trạng từng món đồ, có sinh viên đứng cạnh. Đồ xấu đi so với lúc nhận thì phải đền: giá thật × tỷ lệ (Hư một phần 25 %, Hư hơn một nửa 50 %, Hư hoàn toàn 100 %). Tiền điện nước và tiền đền trừ vào 600.000 đ cọc điện nước, còn dư thì hoàn."

1. **staffa01**, **Học kỳ** = Fall 2026 → `Nhận & trả phòng › Trả phòng` → tìm **se210004** → bấm **Tran Phuoc Khoa (A-503)**.
2. **1. Chỉ số công tơ cuối**: nhập số **cao hơn chỉ số cũ** đang hiện (ví dụ cũ + 60 kWh, cũ + 4 m³).
3. **2. Tình trạng phòng & nội thất** → **Có hư hỏng (thêm phí)** → **Bàn học · Giường A** chọn **Hư một phần**, các món khác **Nguyên vẹn**.
4. Khối **Quyết toán** tự tính: cọc 600.000 đ − phần điện nước cuối − phí hư hỏng = tiền hoàn (gửi Quản lý duyệt) hoặc hóa đơn trả thêm.
5. **Xác nhận trả phòng** → đọc **Tóm tắt quyết toán** → **Xác nhận và hoàn tất**.
6. Làm nhanh một người đám đông chừa lại (ví dụ SE200209), chọn không hư hỏng để thấy trường hợp hoàn cọc.
7. Kết quả: phòng sang `Phòng › Mã cửa`, tab **Cần đổi mã** (lý do Trả phòng).

### Phần 4b · Đổi mã cửa

**staffa01** › `Phòng › Mã cửa` → tab **Cần đổi mã** → phòng vừa trả (hoặc phòng Block A đám đông chừa lại) → **Đổi mã** → **Tạo mã ngẫu nhiên** → **Tạo mã** → **Khóa đã dùng mã này**.

### Phần 4c · Report 1 các phòng còn lại

1. **staffa02** › `Vận hành › Kiểm tra phòng` → đợt **"Kiểm tra phòng trước nhận phòng · Tòa A"** ngày 18/01 (30 phòng, còn 3 *Cần làm*).
2. Bấm **A-906**: nhập công tơ không thấp hơn chỉ số trước, **Đánh dấu tất cả Tốt / Đạt**, đổi một món thành **Hư một phần** → **Lưu phòng**. Làm tương tự A-907 và A-901.
3. Có thể không bấm **Nộp kết quả**: hệ thống tự nộp và gửi Quản lý vào ngày trước khi mở nhận phòng. Muốn nộp ngay: **Nộp kết quả** → tick cam kết → **Gửi kết quả**.
4. **manager01** › `Vận hành › Lịch kiểm tra` → mở đợt: mọi phòng kèm số món hư. `Tổng hợp Report` → lọc **Report 1**.
5. **staffa02** › `Vận hành › Bảo trì`: các đơn **MR-…** nguồn *Kiểm tra*, mỗi món Hư hỏng một đơn.

---

## Màn 4 · Bước 11 · Hạn trả phòng (18/01/2027)

**admin01** › dòng **11** → **Tới mốc** (2–4 phút). Đám đông trả phòng nốt những người rời đi của nó (lần thử tổng cộng hơn 1.000 lượt). Ai còn ở lại đều là của người demo, và giờ thành **Quá hạn**: 3 người Block A ở màn 3 (nếu chưa làm), sinh viên kịch bản, cư dân các phòng demo tầng 5–9.

### Phần 5 · Trả phòng quá hạn SE210003

1. **staffa01**, Học kỳ = **Fall 2026 · Đã kết thúc** → `Nhận & trả phòng › Trả phòng` → tab **Quá hạn** → **Cao Tan Tri (SE210003 · A-502 · A)**.
2. Công tơ cuối cao hơn chỉ số cũ đang hiện → **Có hư hỏng (thêm phí)** → **Bàn học · Giường A: Hư một phần** (giá thật 1.500.000 đ → phí 375.000 đ).
3. **Xác nhận trả phòng** → **Xác nhận và hoàn tất**. Nếu tiền điện nước cuối và tiền đền vượt cọc, phần dư thành hóa đơn *Check-out balance*.

**Lời nói:** "Quá hạn vẫn quyết toán như bình thường; phòng chưa trả thì chưa đổi được mã cửa cho người mới."

---

## Màn 5 · Bước 12 · Mở nhận phòng Spring 2027 (20/01/2027)

**admin01** › dòng **12** → **Tới mốc**. Hôm trước, report 1 của Block A đã tự nộp và gửi Quản lý. Lúc mở nhận phòng:
- mã cửa được phát cho mọi cư dân mới đã trả đủ (lần thử 623), biên bản kiểm kê (report 2) tự mở;
- đám đông nộp khoảng **một phần tư mỗi ngày, tối đa 70 %**: phần lớn khớp report 1 (chốt ngay), một số có món Hư hỏng (**Lệch nhỏ**) hoặc công tơ cao hơn nhiều (**Lệch lớn**).

Muốn có thêm biên bản để duyệt thì bấm **+1 ngày** (lần thử sau 2 ngày: 59 đã chốt, 8 Lệch lớn, 1 Lệch nhỏ, 32 chưa nộp).

> Lệch nhỏ chỉ có ở phòng có report 1 (Block A). Lệch lớn của đám đông rơi vào các tòa khác, nên ở Block A người demo **tự tạo một ca Lệch lớn** (bước 6.2).

### Phần 6 · Report 2

**Lời nói:** "Ai trả đủ tiền thì nhận mã cửa, biên bản kiểm kê tự mở. Sinh viên khai từng món và công tơ. Khớp report 1 thì chốt ngay; lệch nhỏ thì nhân viên duyệt tại quầy; lệch lớn thì phải xuống phòng."

Tìm sinh viên: **staffa01** (Học kỳ = Spring 2027) › `Nhận & trả phòng › Biên bản kiểm kê nhận phòng` (tab **Cần xem**, **Xuống phòng**, danh sách đang khai). Lần thử ở Block A:

| Tài khoản | Phòng · giường | Lúc mở nhận phòng | Gốc (report 1) |
|---|---|---|---|
| se220692 (Nguyen Anh Hoang) | A-1001 · A | chưa nộp | 1840 kWh · 88 m³ |
| se220796 (Nguyen Huu Bao) | A-1002 · A | chưa nộp | 3166 kWh · 134 m³ |
| se220338 (Bui Tuan Tuan) | A-203 · A | chưa nộp → sau +1 ngày: **Lệch nhỏ** (giường Hao mòn → Hư hỏng) | 2224 kWh · 80 m³ |
| sa210068 (Le Van Phong) | A-307 · B | đã chốt, **Khớp** | 3233 kWh · 129 m³ |

**Bước 6.1 · Khớp → chốt ngay**
1. Đăng nhập **se220692** › `Phòng của tôi` → **Xem mã cửa** → **Kiểm kê nhận phòng**.
2. Mỗi món chọn đúng tình trạng gốc (thường **Nguyên vẹn**); **Công tơ của phòng** nhập đúng gốc `1840` / `88`.
3. **Nộp biên bản** → **Đã chốt**; điện nước tính từ lúc nộp.

**Bước 6.2 · Lệch lớn → xuống phòng**
1. Đăng nhập **se220796** › **Kiểm kê nhận phòng** → **Tủ quần áo: Thiếu**, ghi chú `Không có tủ quần áo cạnh giường em`; Điện nhập gốc **+45** (`3211`), Nước nhập gốc (`134`) → **Nộp biên bản** → chờ nhân viên (**Lệch lớn**).
2. **staffa01** › Biên bản kiểm kê nhận phòng → tab **Cần xem** → **Nguyen Huu Bao** → khung **Xử lý** báo phải kiểm tra tại phòng → **Kiểm tra phòng cùng sinh viên** → chọn giờ gợi ý → **Hẹn xuống phòng**.
3. **Ghi nhận thực tế**: Tủ quần áo giữ **Thiếu**, ghi chú `Xác nhận thiếu tại phòng`; Điện sửa về `3166` (sinh viên đọc nhầm) → tick **Sinh viên có mặt và đồng ý với kết quả kiểm tra** → **Chốt Báo cáo Final tại phòng**.
4. Kết quả: **Đã chốt (Đã kiểm tại phòng)**. Món thiếu ghi "có trước khi sinh viên vào", có yêu cầu bảo trì hoặc lấy đồ dự phòng trong kho của tòa.

> Sinh viên không có mặt: bỏ tick, bấm **Gửi cho sinh viên** → sinh viên vào `Phòng của tôi › Kiểm kê nhận phòng` bấm **Đồng ý**.

**Bước 6.3 · Lệch nhỏ → duyệt tại quầy** (sau **+1 ngày**)
1. **staffa01** › tab **Cần xem** → **Bui Tuan Tuan** (A-203, *Lệch nhỏ*): *Giường · Hao mòn → Hư hỏng*.
2. **Chấp nhận biên bản SV và chốt** → **Đã chốt**; giường ghi "có trước khi sinh viên vào", có đơn bảo trì.

**Lời nói:** "Hư hỏng ghi ở report 2 là có trước khi sinh viên vào, không bao giờ tính tiền cho họ khi trả phòng."

---

## Màn 6 · Bước 13 · Hết hạn nhận phòng (26/01/2027)

1. **admin01** › dòng **13** → **Tới mốc**. Lần thử: 32 biên bản chưa nộp được chốt bằng report 1 (tác vụ *Phát mã cửa, chốt kiểm kê, chấm dứt quá hạn*).
2. **staffa01** › Biên bản kiểm kê nhận phòng: các biên bản đó có nguồn **Tự động**; điện nước tính từ lúc nhận mã cửa (hoặc ngày đến muộn đã duyệt).
3. Biên bản đã chốt ở màn 5 không đổi.

## Diễn tập lại

Nạp lại **giai đoạn A** (bước 2, gõ `RESET`) rồi tua lại từ đầu. Với lần nạp mới, tên người do đám đông chừa lại có thể khác: tìm ở các tab đã ghi trong từng màn.
