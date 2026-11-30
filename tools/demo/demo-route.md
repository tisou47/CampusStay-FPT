
## Lộ trình demo trọn một kỳ

Một buổi demo đi theo thời gian của kỳ: nạp một stage làm điểm xuất phát, rồi dùng **Admin › Demo data › Đồng hồ demo › Tới mốc**. Mỗi lần tua, các tác vụ định kỳ chạy bù theo từng ngày bị bỏ qua, và trang hiện số bản ghi mỗi tác vụ đã xử lý. Không lùi được: muốn quay lại thì đặt lại một stage (đồng hồ về giờ thật). Mỗi màn hình hiện dải "Giờ demo" khi đồng hồ đang chạy trước giờ thật.

Hai học kỳ cùng lúc: kỳ **N** đang ở, kỳ **N+1** đang mở đăng ký và nhận yêu cầu của cư dân cũ. Tên kỳ (vd FA26, SP27) tính theo ngày nạp.

<!-- route: sinh từ backend/src/main/resources/db/demo/route.csv -->

Các việc chạy suốt kỳ, cho xem ở bất kỳ bước nào: sửa chữa và SLA (D06: `req.escalation` leo thang yêu cầu quá hạn khi tua +1 giờ, +1 ngày), điện nước và nợ (D07: chốt kỳ khi tua qua ngày 1 đầu tháng; nợ quá hạn đi từ cảnh báo 1 → cảnh báo cuối → chấm dứt khi tua qua ngày chấm dứt), nội thất và mã cửa (D08), tổng quan và nhật ký (D13).

## Lỗi phát hiện khi chạy thử demo (30/11/2026)

| # | Nơi | Mô tả | Tình trạng |
|---|---|---|---|
| 1 | Sinh viên › Trang chủ (web) | Đơn đã kết thúc (bị giải phóng vì không trả tiền phòng, hết hạn, bị từ chối, đã hủy) vẫn hiện thẻ "Đơn của bạn đang được xét duyệt": `stageOf` trong `StudentHome.jsx` chỉ phân biệt "Chờ đặt cọc" và "đã nộp". Thấy với se220004 sau khi tua qua hạn tiền phòng còn lại. | Chưa sửa. |
| 2 | Tác vụ `bil.refund-account-retention` | Lịch chạy hằng ngày gọi `run()` từ chính bean, bỏ qua `@Transactional`, nên khi có tài khoản hoàn tiền cần xóa thì ghi nhật ký lỗi `IllegalTransactionStateException` và không xóa gì (cả trên production). | Đã sửa (TC-BIL-411). |
