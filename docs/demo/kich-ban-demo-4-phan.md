# Kịch bản demo theo timeline (điện nước, bảo trì, kiểm kê phòng, nhận phòng, trả phòng)

Theo **Admin › Hệ thống › Dữ liệu demo › Lộ trình demo** (`backend/src/main/resources/db/demo/route.csv`), timeline giống hệt `main`, chỉ bỏ dòng "nạp giai đoạn D".
Chỉ nạp **giai đoạn A** một lần, sau đó **chỉ tua**. Không reset giữa chừng, không nạp B, C hay D.

Khi tua qua một mốc, hệ thống **tự nạp dữ liệu mẫu của luồng em ở đúng mốc đó** (job `demo.timeline`, chỉ chạy khi `DEMO_TOOLS=true`). Dữ liệu cộng dồn: mốc sau thấy cả dữ liệu của mốc trước. Phần của nhóm (đăng ký, xếp phòng, phí) không bị đụng tới; nếu nhóm đã tự xếp chỗ cho một sinh viên trong kịch bản thì dữ liệu mẫu bỏ qua sinh viên đó.

Đã chạy thử trên bản local ngày 03/12/2026: nạp A rồi tua lần lượt từng dòng tới Mở nhận phòng. Ngày và số trong ngoặc là của lần chạy thử; nạp A ngày khác thì các mốc dời theo, số công tơ có thể khác.

**Quy ước**
- Mọi tài khoản có đuôi `@fpt.edu.vn`, mật khẩu `123`.
- `Menu › Mục` là đường đi trên thanh bên trái. **Đậm** là nút hoặc ô phải bấm/nhập.
- Tua: **admin01** › Lộ trình demo › dòng của mốc › **Tới mốc** → gõ `TUA` → xác nhận. Tua không lùi được: muốn làm lại thì nạp lại **giai đoạn A** (dòng 2, gõ `RESET`).
- Nhân viên thao tác ngoài ca 07:00–19:00 sẽ hiện hộp **"Ngoài ca làm"** → bấm **Xác nhận và tiếp tục**.
- **Làm hết Màn 1 trước khi tua.** Tua qua mốc M3 thì biên bản tầng 9 tự hết hạn, yêu cầu bảo trì quá SLA, nợ điện nước chuyển bậc.

## Mốc nào demo gì

| Màn | Dòng ở Lộ trình | Ngày (lần thử) | Dữ liệu mẫu tự nạp khi tới mốc | Luồng demo |
|---|---|---|---|---|
| 1 | 2 · Giai đoạn A (nạp, chưa tua) | 03/12/2026 | Có sẵn khi nạp A | **Điện nước**: nhập chỉ số, nợ 3 bậc · **Bảo trì** và SLA · **Kiểm kê phòng** (report 1 A-906) · **Mã cửa** · **Nhận phòng** kỳ đang ở (report 2 tầng 9) · đền đồ dùng chung |
| 2 | 3 → 5 | 09/12 → 16/12 | Không | Chỉ tua (phần của nhóm) |
| 3 | 6 · M5 Hạn đối soát | 20/12/2026 | Xếp chỗ kỳ Spring 2027: se220004, se220005 (chưa trả tiền phòng, se220005 xin nhận phòng muộn) và 5 sinh viên nhận phòng ở Tòa A (đã trả đủ) | **Tiền phòng và nhận phòng muộn** |
| 4 | 7 → 9 | 22/12 → 02/01/2027 | Không | Tua; ở dòng 8 thấy ai chưa trả tiền phòng bị hủy chỗ |
| 5 | 10 · Hết kỳ ở | 17/01/2027 | Không (hệ thống tự gửi nhắc ghi chỉ số) | **Điện nước**: chốt kỳ 12/2026 · **Trả phòng** có đền nội thất · **Đổi mã cửa** |
| 6 | 11 · Hạn trả phòng | 18/01/2027 | **Report 1** của 5 phòng sinh viên mới sẽ nhận (staffa02); bàn học A-104 Hao mòn đã mở đơn sửa; A-111 chờ mã cửa mới | **Trả phòng quá hạn** · **Kiểm kê phòng trước nhận phòng** kỳ mới |
| 7 | 12 · Mở nhận phòng | 20/01/2027 | Mã cửa phát cho người đã trả đủ, **biên bản nhận phòng** mở kèm report 1; 4 ca ở 4 trạng thái, 1 ca chờ mã cửa | **Nhận phòng** (report 2): khớp, lệch lớn, lệch nhỏ, xuống phòng, chờ mã cửa, nhắc nộp |
| 8 | 13 · Hết hạn nhận phòng | 26/01/2027 | Không (hệ thống tự chốt biên bản chưa nộp) | Biên bản quá hạn lấy report 1 làm bản cuối |

Tóm lại: **điện nước** ở Màn 1 (nhập, nợ) và Màn 5 (chốt kỳ); **kiểm kê phòng (report 1)** ở Màn 1 và Màn 6; **nhận phòng (report 2)** ở Màn 1 và Màn 7; **trả phòng** ở Màn 5 và Màn 6; **bảo trì** ở Màn 1.

---

## Màn 1 · Giai đoạn A (03/12/2026)

Timeline: kỳ **Fall 2026** đang ở (hết kỳ 17/01/2027). Kỳ **Spring 2027** đang mở đăng ký.

**Lời nói:** "Hệ thống chạy theo một timeline cố định. Em mở ở giữa kỳ Fall 2026, demo các việc vận hành hằng ngày, rồi tua tới tuần chuyển kỳ để demo trả phòng."

### Phần 1 · Điện nước: nhập chỉ số tháng (D07)

1. **admin01** › Lộ trình demo › tab **File mẫu** → tải **chỉ số điện nước Block A** (`demo-meter-readings-block-a.csv`, 111 phòng).
2. Đăng nhập **staffa01**, thanh trên cùng **Học kỳ** = **Fall 2026**.
3. `Vận hành › Chốt chỉ số điện nước` → kỳ **12/2026** → **Tải lên tệp đã điền** → chọn file → báo **đã nhập 111 phòng**.
4. Còn **3 phòng Chưa có** (tầng 9, không có trong file). Bấm từng phòng, nhập chỉ số **không thấp hơn** số đang hiện:

   | Phòng | Điện (kWh) | Nước (m³) |
   |---|---|---|
   | A-902 | `1760` | `50` |
   | A-903 | `1800` | `60` |
   | A-905 | `1900` | `70` |

5. **Không bấm "Chốt kỳ và lập hóa đơn"**: tháng 12 chưa hết. Màn 5 sẽ chốt kỳ này.

**Lời nói:** "Mỗi tháng nhân viên ghi công tơ từng phòng, nhập tay hoặc tải file. Hết tháng thì chốt kỳ, hệ thống chia tiền theo số ngày mỗi người ở và trừ phần miễn phí."

### Phần 2 · Điện nước: nợ 3 bậc (D07)

| Đăng nhập | Vào | Thấy |
|---|---|---|
| **se200001** (A-701) | `Thanh toán` | Hóa đơn tháng 10 **Quá hạn**, có **cảnh báo lần 1** |
| **se200003** (A-702) | `Thanh toán` | Hai tháng quá hạn, **cảnh báo cuối** có ngày chấm dứt (lần thử 10/12) |
| **se200004** (A-703) | `Phòng của tôi` | **Thông báo chấm dứt ở**, phải dọn đi trong vài ngày |

**Lời nói:** "Hóa đơn quá hạn đi theo ba bậc: cảnh báo lần 1, cảnh báo cuối có ngày chấm dứt, rồi chấm dứt ở."

### Phần 3 · Bảo trì và SLA (D06)

1. **staffa02** › `Vận hành › Bảo trì` → yêu cầu khẩn **máy lạnh của se200009** (còn khoảng 1 giờ tới hạn SLA) → **Bắt đầu** → ghi cách sửa → báo **đã xử lý xong**.
2. **se200009** › `Bảo trì` → yêu cầu đó → **xác nhận đã sửa** → yêu cầu **Đóng**; lịch sử của máy lạnh ghi lại lần sửa.
3. **manager01** › `Vận hành › Yêu cầu quá hạn` → yêu cầu của **se200010** (quá hạn, chưa giao) → **giao lại** cho staffa02.

**Lời nói:** "Mức ưu tiên của yêu cầu lấy theo Mức độ bảo trì do Admin đặt; mỗi mức có SLA. Quá SLA thì yêu cầu hiện ở danh sách quá hạn của Quản lý."

### Phần 4 · Kiểm tra phòng trước nhận phòng, report 1 (D14)

Đợt **"Kiểm tra phòng trước nhận phòng · Tòa A"** có 7 phòng tầng 9. Sáu phòng có sinh viên nhận (A-901…A-905, A-907) **đã có report 1** (kiểm 3 ngày trước, mọi món Tốt, đã ghi công tơ), nên biên bản nhận phòng nào cũng có bản gốc để so. **A-906** là phòng trống, kiểm trực tiếp khi demo.

1. **staffa02** › `Vận hành › Kiểm tra phòng` → đợt **"Kiểm tra phòng trước nhận phòng · Tòa A"** → 6/7 phòng **Xong**.
2. Bấm **A-906** (*Cần làm*):
   - **1. Công tơ điện nước**: nhập số trên công tơ (ví dụ Điện `1500`, Nước `50`);
   - **2. Danh mục & nội thất**: **Đánh dấu tất cả Tốt / Đạt**, rồi đổi **Bàn học · Giường B** thành **Hư hơn một nửa**, ô **Bạn thấy gì?** nhập `Gãy một chân bàn`.
3. **Lưu phòng** → A-906 thành **Xong**, có đơn bảo trì **MR-…** cho cái bàn.
4. **Nộp kết quả** → tick **Tôi cam kết đã tự kiểm tra…** → **Gửi kết quả** → **Đã nộp kết quả**.
5. **manager01** › `Vận hành › Lịch kiểm tra` → mở đợt: 7 phòng, mỗi phòng kèm số món hư (0 nếu ổn). `Tổng hợp Report` → lọc **Report 1** → mở **A-901** để thấy bản gốc mà SA210001 sẽ được so.

**Lời nói:** "Report 1 là bản kỹ thuật viên kiểm phòng trước khi giao. Món Hư hỏng tự tạo đơn bảo trì. Sinh viên chỉ nhận phòng sau khi phòng đã có report 1, vì report 1 là gốc để so với biên bản sinh viên tự khai."

### Phần 5 · Mã cửa và nhận phòng, report 2 (D14, D15)

Các ca có sẵn (mọi phòng đều có report 1):

| Tài khoản | Phòng | Trạng thái lúc nạp A | Làm gì |
|---|---|---|---|
| **sa210001** | A-901 · A | Đã trả tiền, nhận phòng muộn đã duyệt, **chờ mã cửa mới** | 5.1 → 5.2 |
| **sa210003** | A-902 · A | Biên bản đã mở, chưa khai | 5.3 |
| **sa210005** | A-903 · A | Đã nộp, **Lệch lớn** (thiếu tủ quần áo, điện +43,5 kWh) | 5.4 |
| sa210008 | A-903 · B | Đã chốt, **Khớp** (bạn cùng phòng của sa210005) | chỉ xem |
| **sa210009** | A-904 · A | Đã hẹn **xuống phòng** (16:00 hôm nay; nạp sau 14:00 thì 10:00 sáng mai) | 5.5 |
| **sa210011** | A-907 · A | Đã nộp, **Lệch nhỏ** (bàn học Hư hỏng) | 5.6 |

**Bước 5.1 · staffa01 đổi mã cửa A-901**
1. **staffa01** › `Phòng › Mã cửa` → tab **Cần đổi mã** → **A-901** → **Đổi mã**.
2. Chọn **Nhập mã** → `246810` → **Dùng mã này** → **Khóa đã dùng mã này** → **Đã đổi mã cửa phòng A-901**.
3. Mã được phát cho sa210001 ở lần phát mã kế tiếp (tối đa 15 phút), hoặc ngay khi bấm **+1 giờ** ở khung Tua đồng hồ. Có thể dùng luôn `Nhận & trả phòng › Nhận phòng` → tìm **SA210001** → **SV đã tới – mở nhận phòng** để mở ngay.

**Bước 5.2 · sa210001 nhận phòng, khai khớp → chốt ngay**
1. **sa210001** › `Phòng của tôi` → **Xem mã cửa**. **Kiểm kê nhận phòng** đã tự mở; tab **1 · Gốc** có đủ công tơ và tình trạng từng món (lần thử: 1.143 kWh · 45 m³, 6 món).
2. Mỗi món chọn đúng như bản gốc (**Nguyên vẹn**); công tơ nhập đúng số của bản gốc.
3. **Nộp biên bản** → **Đã chốt**; điện nước tính từ lúc nộp.

**Bước 5.3 · sa210003 (A-902) tự khai**: biên bản đã mở, chưa khai gì → khai từng món, công tơ đúng bản gốc (1.703 kWh · 45 m³) → **Nộp biên bản** → **Đã chốt**.

**Bước 5.4 · sa210005 (A-903) lệch lớn → xuống phòng**
1. **staffa01** › `Nhận & trả phòng › Biên bản kiểm kê nhận phòng` → tab **Cần xem** → **sa210005** (*Lệch lớn*).
2. **Kiểm tra phòng cùng sinh viên** → chọn giờ gợi ý → **Hẹn xuống phòng** → **Ghi nhận thực tế**.
3. Tủ quần áo giữ **Thiếu**, ghi chú `Xác nhận thiếu tại phòng`; Điện sửa về số của bản gốc (1.584) → tick **Sinh viên có mặt và đồng ý với kết quả kiểm tra** → **Chốt Báo cáo Final tại phòng** → **Đã chốt (Đã kiểm tại phòng)**.

**Bước 5.5 · sa210009 (A-904) đã hẹn xuống phòng**
1. **staffa01** › tab **Xuống phòng** → **sa210009** → **Ghi nhận thực tế** → bàn học **Hư hỏng** → bỏ tick có mặt → **Gửi cho sinh viên**.
2. **sa210009** › `Phòng của tôi › Kiểm kê nhận phòng` → **Đồng ý**.

**Bước 5.6 · sa210011 (A-907) lệch nhỏ → duyệt tại quầy**
1. **staffa01** › tab **Cần xem** → **sa210011** (*Lệch nhỏ*: Bàn học · Tốt → Hư hỏng, "Mặt bàn học bị nứt một góc.").
2. **Chấp nhận biên bản SV và chốt** → **Đã chốt**; bàn học ghi "có trước khi sinh viên vào", có đơn bảo trì.

**Bước 5.7 · nhắc sinh viên chưa nộp**
1. **staffa01** › `Nhận & trả phòng › Nhận phòng` → thẻ **Chưa nộp biên bản** (sa210001 sau 5.1, sa210003 nếu chưa làm 5.3).
2. **Nhắc tất cả SV chưa nộp biên bản** → gửi → mỗi sinh viên nhận một thông báo (lần thử: **gửi 2/2**).

**Lời nói:** "Khớp report 1 thì chốt ngay; lệch nhỏ thì nhân viên duyệt tại quầy; lệch lớn thì phải xuống phòng. Hư hỏng ghi ở đây là có trước khi sinh viên vào, không bao giờ tính tiền cho họ khi trả phòng."

### Phần 6 · Tiền đền đồ dùng chung (D16)

1. **sa210010** (A-905) › `Phòng của tôi` → yêu cầu **xác nhận đã làm hỏng một thiết bị dùng chung** → **Xác nhận** (sẽ tính khi trả phòng) hoặc **Từ chối**.
2. Nếu từ chối: **manager01** › `Phê duyệt › Phí trả phòng` → giữ hoặc bỏ khoản phí.

---

## Màn 2 · Dòng 3 → 5: tua qua phần đăng ký kỳ Spring 2027

**admin01** › Lộ trình demo → **Tới mốc** lần lượt dòng **3, 4, 5** (mỗi lần vài giây). Không thao tác gì thêm.

Hệ thống tự làm khi tua (lần thử): ở M3, 872 chỗ "chờ gia hạn" bị hủy, 79 đơn chưa đóng cọc hết hạn, 7 yêu cầu bị đẩy lên cấp trên; ở Đóng đăng ký, tạo 8 đợt kiểm tra định kỳ.

**Lời nói:** "Phần đăng ký kỳ sau là của các bạn khác. Em tua qua tới lúc công bố kết quả."

---

## Màn 3 · Dòng 6 · M5 Hạn đối soát (20/12/2026)

**admin01** › dòng **6** → **Tới mốc**. Trong kết quả tua có dòng **"Dữ liệu demo của mốc (xếp chỗ, report 1)"** đã xử lý 7.

Dữ liệu mẫu vừa nạp (kỳ **Spring 2027**, Quản lý xếp chỗ, có thông báo cho sinh viên):

| Tài khoản | Phòng | Tiền phòng còn lại | Ghi chú |
|---|---|---|---|
| **se220004** | D-903 · A | **Chưa trả** (lần thử 11.940.000 đ) | Hạn 31/12/2026 17:00 |
| **se220005** | D-906 · A | **Chưa trả** (lần thử 7.530.000 đ) | Đã xin **nhận phòng muộn**, chờ duyệt |
| ss220055, sa220014, se220406, se220020, se210034 | A-1003 B, A-1010 A, A-104 B, A-105 C, A-111 F | Đã trả đủ | Dùng ở Màn 6 và 7 |

### Phần 7 · Tiền phòng và nhận phòng muộn (D09)

1. **se220004** › `Phòng của tôi` → thấy phòng **D-903 · A** và **Tiền phòng còn lại · Chưa trả**, hạn 31/12 → bấm thanh toán, **báo đã chuyển tiền**.
2. **manager01** › `Tài chính › Xác nhận thanh toán` → khoản của **SE220004** → **Xác nhận**. Tiền phòng thành **Đã trả**.
3. **manager01** › `Phê duyệt › Nhận phòng muộn` → yêu cầu của **SE220005** (xin tới 31/01/2027, lý do đám cưới gia đình) → **Duyệt**, chọn ngày đến; hạn tiền phòng chỉ được dời tối đa tới ngày đó.

**Lời nói:** "Sinh viên mới được xếp phòng phải trả phần tiền phòng còn lại trước hạn, không thì mất giường và mất cọc. Ai tới muộn thì xin nhận phòng muộn; Quản lý duyệt và dời hạn trả tiền tới ngày đến."

---

## Màn 4 · Dòng 7 → 9: tua tới hết hạn phí

**admin01** › **Tới mốc** dòng **7, 8, 9**.

Ở dòng **8 · Hạn tiền phòng còn lại**: ai chưa trả bị hủy chỗ (job **Giải phóng giường chưa trả tiền phòng**). Nếu bỏ qua Phần 7, **se220004** và **se220005** đều mất giường (lần thử: 2 chỗ bị hủy, hóa đơn tiền phòng bị hủy, yêu cầu nhận phòng muộn chưa duyệt bị từ chối). Đã làm Phần 7 thì se220004 giữ giường.

---

## Màn 5 · Dòng 10 · Hết kỳ ở Fall 2026 (17/01/2027)

**admin01** › dòng **10** → **Tới mốc** (vài giây). Hệ thống gửi **nhắc ghi chỉ số điện nước**.

### Phần 8 · Chốt kỳ điện nước 12/2026

1. **staffa01**, **Học kỳ** = Fall 2026 → `Vận hành › Chốt chỉ số điện nước` → kỳ **12/2026**: mọi phòng Block A đã có chỉ số (nhập ở Phần 1).
2. Bấm **Chốt kỳ và lập hóa đơn** → xác nhận → hóa đơn điện nước tháng 12 được lập (lần thử **315 hóa đơn**, mỗi cư dân một hóa đơn).
3. **se200001** › `Thanh toán`: có thêm hóa đơn điện nước **tháng 12 · Chưa trả**.

> Nếu báo "N phòng chưa có chỉ số": nhập tay các phòng đó (Phần 1 bước 4) rồi chốt lại.

### Phần 9 · Trả phòng có đền nội thất (D11)

**Lời nói:** "Hết kỳ ở, người không ở kỳ sau phải trả phòng trước hạn. Nhân viên ghi công tơ cuối và tình trạng từng món có sinh viên đứng cạnh. Đồ xấu đi so với lúc nhận thì đền: giá thật × tỷ lệ (Hư một phần 25 %, Hư hơn một nửa 50 %, Hư hoàn toàn 100 %). Điện nước cuối và tiền đền trừ vào 600.000 đ cọc điện nước, còn dư thì hoàn."

1. **staffa01**, **Học kỳ** = Fall 2026 → `Nhận & trả phòng › Trả phòng`: **108 người** Block A chờ trả phòng (lần thử), hạn trả phòng 18/01.
2. Tìm **se210004** → bấm **Tran Phuoc Khoa (A-503 · A)**.
3. **1. Chỉ số công tơ cuối**: nhập số **cao hơn chỉ số cũ** đang hiện (ví dụ cũ + 60 kWh, cũ + 4 m³).
4. **2. Tình trạng phòng & nội thất** → **Có hư hỏng (thêm phí)** → **Bàn học · Giường A** chọn **Hư một phần** (giá thật 1.500.000 đ → **375.000 đ**), các món khác **Nguyên vẹn**.
5. Khối **Quyết toán** tự tính: cọc **600.000 đ** − điện nước cuối − **375.000 đ** = tiền hoàn (gửi Quản lý duyệt) hoặc hóa đơn trả thêm.
6. **Xác nhận trả phòng** → đọc **Tóm tắt quyết toán** → **Xác nhận và hoàn tất** → **Đã trả phòng**.

### Phần 10 · Đổi mã cửa sau khi trả phòng

1. **staffa01** › `Phòng › Mã cửa` → tab **Cần đổi mã** → **A-503** (lý do Trả phòng).
2. **Đổi mã** → **Tạo mã ngẫu nhiên** → **Tạo mã** → **Khóa đã dùng mã này** → **Đã đổi mã cửa phòng A-503**.

**Lời nói:** "Mỗi lần có người rời đi, phòng phải đổi mã cửa; người còn ở được báo mã đã đổi, thông báo không kèm mã."

---

## Màn 6 · Dòng 11 · Hạn trả phòng (18/01/2027)

**admin01** › dòng **11** → **Tới mốc**. Ai chưa trả phòng thành **Quá hạn**. Dữ liệu mẫu vừa nạp: **report 1** của 5 phòng sinh viên mới sẽ nhận.

### Phần 11 · Trả phòng quá hạn SE210003

1. **staffa01**, Học kỳ = **Fall 2026 · Đã kết thúc** → `Nhận & trả phòng › Trả phòng` → tab **Quá hạn** → tìm **SE210003** → **Cao Tan Tri (A-502 · A)**.
2. Công tơ cuối cao hơn chỉ số cũ → **Có hư hỏng (thêm phí)** → **Bàn học · Giường A: Hư một phần** (375.000 đ).
3. **Xác nhận trả phòng** → **Xác nhận và hoàn tất**. Nếu điện nước cuối và tiền đền vượt cọc, phần dư thành hóa đơn *Check-out balance*.

**Lời nói:** "Quá hạn vẫn quyết toán như bình thường. Phòng chưa trả thì chưa đổi được mã cửa cho người mới."

### Phần 12 · Kiểm kê phòng trước nhận phòng kỳ Spring 2027 (report 1)

1. **staffa02** › `Vận hành › Kiểm tra phòng` → đợt **"Kiểm tra phòng trước nhận phòng · Tòa A · SP27"** (**Đã nộp**, 5/5 phòng **Xong**).
2. Mở từng phòng để thấy công tơ và tình trạng từng món (lần thử):

   | Phòng | Điện · Nước | Ghi chú | Sinh viên sẽ nhận |
   |---|---|---|---|
   | A-1003 | 2.046 kWh · 75 m³ | Mọi món Tốt | ss220055 (giường B) |
   | A-1010 | 2.853 kWh · 135 m³ | Mọi món Tốt | sa220014 (giường A) |
   | A-104 | 1.841 kWh · 64 m³ | **Bàn học giường B Hao mòn**, đã mở đơn sửa (staffa02) | se220406 (giường B) |
   | A-105 | 2.700 kWh · 125 m³ | Mọi món Tốt | se220020 (giường C) |
   | A-111 | 2.689 kWh · 126 m³ | Mọi món Tốt | se210034 (giường F) |

3. **staffa02** › `Vận hành › Bảo trì` → đơn **Desk DESK-A104B needs a repair** (nguồn Kiểm tra phòng).
4. **staffa01** › `Phòng › Mã cửa` → tab **Cần đổi mã**: có **A-111** (lý do Trả phòng). **Chưa đổi**: để dành cho Màn 7.

**Lời nói:** "Trước khi kỳ mới nhận phòng, kỹ thuật viên kiểm từng phòng sẽ giao: ghi công tơ và tình trạng từng món. Đó là report 1, gốc để so với biên bản sinh viên tự khai khi nhận phòng."

---

## Màn 7 · Dòng 12 · Mở nhận phòng Spring 2027 (20/01/2027)

**admin01** › dòng **12** → **Tới mốc**. Hệ thống phát mã cửa cho người đã trả đủ, **biên bản nhận phòng tự mở** kèm report 1; dữ liệu mẫu đặt 4 biên bản vào 4 trạng thái (job **"Dữ liệu demo của mốc (biên bản nhận phòng)"** xử lý 3).

| Tài khoản | Phòng | Trạng thái (lần thử) | Làm gì |
|---|---|---|---|
| **ss220055** | A-1003 · B | Có mã cửa, biên bản **chưa khai** (gốc 2.046 kWh · 75 m³) | 13.1 |
| **sa220014** | A-1010 · A | Đã nộp, **Lệch lớn**: tủ quần áo Tốt → Thiếu, điện +45 kWh (cho phép 21) | 13.2 |
| **se220406** | A-104 · B | Đã nộp, **Lệch nhỏ**: bàn học Hao mòn → Hư hỏng (1.841 → 1.843) | 13.3 |
| **se220020** | A-105 · C | **Xuống phòng** lúc **16:00** ngày mở nhận phòng (tua tới sau 14:00 thì 10:00 hôm sau); điện +38 kWh, cho phép 21 | 13.4 |
| **se210034** | A-111 · F | Đã trả đủ nhưng **chờ mã cửa mới** của A-111 | 13.5 |

### Phần 13 · Nhận phòng (report 2)

**13.1 · ss220055 khai khớp → chốt ngay**
1. **ss220055** › `Phòng của tôi` → **Xem mã cửa** → **Kiểm kê nhận phòng** (đã mở, hạn 26/01). Tab **1 · Gốc** có công tơ và tình trạng từng món.
2. Mỗi món chọn **Nguyên vẹn**; công tơ nhập đúng hoặc nhỉnh hơn số gốc (ví dụ `2046.5`, `75.1`) → **Nộp biên bản** → **Đã chốt**; điện nước tính từ lúc này.

**13.2 · sa220014 lệch lớn → xuống phòng rồi chốt**
1. **staffa01** › `Nhận & trả phòng › Biên bản kiểm kê nhận phòng` → tab **Cần xem** → **SA220014** (*Lệch lớn*).
2. **Kiểm tra phòng cùng sinh viên** → chọn giờ gợi ý → **Hẹn xuống phòng** → **Ghi nhận thực tế**.
3. Tủ quần áo giữ **Thiếu**, ghi chú `Xác nhận thiếu tại phòng`; Điện sửa về số gốc (2.853) → tick **Sinh viên có mặt và đồng ý với kết quả kiểm tra** → **Chốt Báo cáo Final tại phòng**.

**13.3 · se220406 lệch nhỏ → duyệt tại quầy**
1. **staffa01** › tab **Cần xem** → **SE220406** (*Lệch nhỏ*: Bàn học · Hao mòn → Hư hỏng, "Mặt bàn học bị nứt một góc.").
2. **Chấp nhận biên bản SV và chốt** → **Đã chốt**; bàn học ghi "có trước khi sinh viên vào", không tính tiền khi trả phòng.

**13.4 · se220020 Staff xuống phòng lúc 16:00**
1. **staffa01** › tab **Xuống phòng** → **SE220020** → **Ghi nhận thực tế** → nhập công tơ đo tại phòng → bỏ tick có mặt → **Gửi cho sinh viên**.
2. **se220020** › `Phòng của tôi › Kiểm kê nhận phòng` → **Đồng ý**.

**13.5 · se210034 chờ mã cửa A-111**
1. **se210034** › `Phòng của tôi`: đã trả đủ nhưng chưa có mã cửa (phòng đang đổi mã).
2. **staffa01** › `Phòng › Mã cửa` → tab **Cần đổi mã** → **A-111** → **Đổi mã** → **Nhập mã** `135790` → **Dùng mã này** → **Khóa đã dùng mã này**.
3. **admin01** › khung Tua đồng hồ → **+1 giờ** (hoặc chờ tối đa 15 phút). **se210034** có mã cửa và biên bản tự mở, gốc 2.689 kWh · 126 m³.

**13.6 · Nhắc sinh viên chưa nộp**
1. **staffa01** › `Nhận & trả phòng › Nhận phòng` → thẻ **Chưa nộp biên bản** (ss220055 nếu chưa làm 13.1, se210034 sau 13.5).
2. **Nhắc tất cả SV chưa nộp biên bản** → mỗi sinh viên nhận một thông báo.

**Lời nói:** "Khớp report 1 thì chốt ngay; lệch nhỏ thì nhân viên duyệt tại quầy; lệch lớn thì phải xuống phòng. Hư hỏng ghi ở đây là có trước khi sinh viên vào, không bao giờ tính tiền cho họ khi trả phòng. Phòng còn chờ đổi mã cửa thì sinh viên chưa nhận được phòng."

---

## Màn 8 · Dòng 13 · Hết hạn nhận phòng (26/01/2027)

**admin01** › dòng **13** → **Tới mốc**. Biên bản nào chưa nộp (ví dụ ss220055 nếu bỏ qua 13.1) tự chốt: **report 1 thành bản cuối**, điện nước tính từ lúc nhận mã cửa. **staffa01** › `Biên bản kiểm kê nhận phòng` → tab **Đã chốt** để thấy.

Dòng 14 (Ngày thăm thân) là của nhóm.

---

## Diễn tập lại

Nạp lại **giai đoạn A** (dòng 2, gõ `RESET`), làm lại Màn 1, rồi tua. Dữ liệu mẫu của các mốc tự nạp lại khi tua tới.
