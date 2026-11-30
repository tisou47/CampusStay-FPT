
## Lộ trình demo trọn một kỳ

Một buổi demo đi theo thời gian của kỳ: nạp một stage làm điểm xuất phát, rồi dùng **Admin › Demo data › Đồng hồ demo › Tới mốc**. Mỗi lần tua, các tác vụ định kỳ chạy bù theo từng ngày bị bỏ qua, và trang hiện số bản ghi mỗi tác vụ đã xử lý. Không lùi được: muốn quay lại thì đặt lại một stage (đồng hồ về giờ thật). Mỗi màn hình hiện dải "Giờ demo" khi đồng hồ đang chạy trước giờ thật.

Hai học kỳ cùng lúc: kỳ **N** đang ở, kỳ **N+1** đang mở đăng ký và nhận yêu cầu của cư dân cũ. Tên kỳ (vd FA26, SP27) tính theo ngày nạp.

| # | Xuất phát / tua tới | Chuyện xảy ra (tác vụ chạy bù) | Mở màn hình nào | Ngoại lệ nên cho xem |
|---|---|---|---|---|
| 1 | **Stage 0** | Hệ thống trống. | manager01: Đăng ký › Đề nghị mở đợt; admin01: Đợt đăng ký › Yêu cầu, trình hướng dẫn, Công bố (D01). | `TERM_REQUEST_OPEN`, `TERM_OVERLAP`, ô giá sai trong trình hướng dẫn. |
| 2 | **Stage A** (M2: cửa sổ yêu cầu và đăng ký đang mở) | — | Sinh viên mới nộp đơn, báo chuyển khoản; manager01 xác nhận (D03). Cư dân cũ gửi gia hạn, đổi phòng, hoán đổi, kết thúc ở (D04). | `ALREADY_PAID` (báo chuyển hai lần), `OVERDUE_INVOICE` (se200001 nợ điện nước xin đổi phòng). |
| 3 | Tới **M3 Đóng yêu cầu** | `asg.renewal`: chỗ ở kỳ sau "chờ gia hạn" bị hủy (se210003 nếu chưa gia hạn). | se210002/se210003: Yêu cầu kỳ sau; manager01: Cư dân › Yêu cầu kỳ sau. | `REQUESTS_CLOSED` khi gửi yêu cầu mới. |
| 4 | Tới **Đóng đăng ký** | `app.expiry`: đơn chưa cọc hết hạn, hóa đơn cọc bị hủy. | se220003: Đăng ký (đơn Hết hạn); sinh viên mới: Đơn mới. | `REGISTRATION_CLOSED`, `DEADLINE_PASSED`. |
| 5 | Tới **M4 Hạn duyệt yêu cầu** | `asg.renewal`: nhắc Manager việc chưa duyệt. | manager01: duyệt hàng loạt yêu cầu kỳ sau (D04); Xếp phòng › Chạy thử, Chạy chính thức, Chốt. | `RENEWAL_REQUESTS_OPEN` nếu chạy chính thức khi còn yêu cầu chưa duyệt; `RUN_CLOSED`. |
| 6 | Tới **Công bố kết quả** rồi **M5 Hạn đối soát** | — | Sinh viên mới: Phòng của tôi (đã xếp, có hóa đơn tiền phòng). manager01: Cư dân › Đối soát với file mẫu (D05). | `FEES_BLOCKED` khi phát hành phí trước khi đối soát. |
| 7 | Tới **M6 Phát hành phí kỳ sau** (hoặc nạp **Stage B**) | Phí kỳ sau được phát hành; `bil.payment-reminder` nhắc theo ngày. | Cư dân cũ: Thanh toán › phí kỳ sau; manager01: Xác nhận thanh toán (D10). | `UTILITY_OVERDUE` khi còn nợ điện nước. |
| 8 | Tới **Hạn tiền phòng còn lại** | `asg.forfeit`: sinh viên mới chưa trả tiền phòng mất giường và mất cọc (se220004, se220011). | se220004: Phòng của tôi, Thanh toán; manager01: Nhận phòng muộn (D09). | `ALLOCATION_ENDED` khi Staff nhận phòng cho người đã mất giường; `LATE_REQUEST_EXISTS`. |
| 9 | Tới **M7 Hạn phí kỳ sau** | `asg.renewal`: phí kỳ sau chưa trả bị hủy, giường kỳ sau được giải phóng (se200005). ✓ đã thử: 641 chỗ ở kỳ sau bị hủy, 129 giường bị giải phóng trên dữ liệu stage B. | se200005: Phòng của tôi (phải rời đi cuối kỳ); manager01: Vòng 2 (D12). | `OFFER_CLOSED` khi lựa chọn Vòng 2 hết hạn. |
| 10 | Tới **Hết kỳ ở** (hoặc nạp **Stage C**) | Tuần chuyển kỳ: người rời đi, người chuyển phòng, phòng cần chỉ số và mã cửa mới. | staffa01: Quầy › Trả phòng (se210004 có món hư), Chỉ số theo phòng, Mã cửa (D11). | `ALREADY_CHECKED_OUT`, `READINGS_MISSING`. |
| 11 | Tới **Hạn trả phòng** | `asg.release`: chấm dứt quá hạn được đánh dấu. | staffa01: Trả phòng se210003 (quá hạn, D21); se210003: Đồng ý tiền đền. | `ALREADY_AGREED`, `TERMINATION_OVERDUE`. |
| 12 | Tới **Mở nhận phòng** kỳ sau (hoặc nạp **Stage D**) | `asg.release`: mã cửa được phát cho người đã trả đủ; `mnt.inspection` mở các đợt kiểm tra phòng. | {D1}: Phòng của tôi › Kiểm kê nhận phòng; staffa01: Biên bản kiểm kê (D18–D20); Kiểm tra phòng (D17). | `CHECK_IN_BLOCKED` (se220007 chưa trả tiền), `INVENTORY_STARTED`, `INVENTORY_FINAL`. |
| 13 | Tới **Hết hạn nhận phòng** | `asg.release`: biên bản chưa nộp được chốt theo gốc của phòng ({D7}). | {D7}: gửi báo cáo trễ; staffa01 chấp nhận một món. | `LATE_REQUEST_CLOSED`, `LATE_ALREADY_SENT`. |
| 14 | **Stage E** (bất kỳ lúc nào) | Năm Ngày thăm thân của Block A. | manager01, staffa01, se210006, se200001 (E01–E04). | `FAMILY_DAY_NOT_OVER` (tua +1 giờ để kết thúc được), `VISITOR_ALREADY_IN`. |

Các việc chạy suốt kỳ, cho xem ở bất kỳ bước nào: sửa chữa và SLA (D06: `req.escalation` leo thang yêu cầu quá hạn khi tua +1 giờ, +1 ngày), điện nước và nợ (D07: chốt kỳ khi tua qua ngày 1 đầu tháng; nợ quá hạn đi từ cảnh báo 1 → cảnh báo cuối → chấm dứt khi tua qua ngày chấm dứt), nội thất và mã cửa (D08), tổng quan và nhật ký (D13).

## Lỗi phát hiện khi chạy thử demo (30/11/2026)

| # | Nơi | Mô tả | Tình trạng |
|---|---|---|---|
| 1 | Sinh viên › Trang chủ (web) | Đơn đã kết thúc (bị giải phóng vì không trả tiền phòng, hết hạn, bị từ chối, đã hủy) vẫn hiện thẻ "Đơn của bạn đang được xét duyệt": `stageOf` trong `StudentHome.jsx` chỉ phân biệt "Chờ đặt cọc" và "đã nộp". Thấy với se220004 sau khi tua qua hạn tiền phòng còn lại. | Chưa sửa. |
| 2 | Tác vụ `bil.refund-account-retention` | Lịch chạy hằng ngày gọi `run()` từ chính bean, bỏ qua `@Transactional`, nên khi có tài khoản hoàn tiền cần xóa thì ghi nhật ký lỗi `IllegalTransactionStateException` và không xóa gì (cả trên production). | Đã sửa (TC-BIL-411). |
