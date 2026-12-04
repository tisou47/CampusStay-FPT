# Ngoại lệ của từng workflow và cách demo

> Sinh tự động bởi `node tools/demo/exceptions.mjs` từ mã nguồn backend (2026-12-03). Đừng sửa tay: sửa phần cách tái hiện trong script rồi chạy lại.

**Tổng số mã lỗi:** 224 (đếm `ApiException` có mã trong `backend/src/main/java`). Theo loại: nhập sai 13 · sai quyền 24 · trạng thái 112 · thời gian/trạng thái 65 · hệ thống 10. Có cách tái hiện viết riêng: 57; còn lại dùng cách chung của loại.

Ngoài các mã này, mỗi form còn kiểm tra từng ô (`FieldErrors`): gõ sai ô nào thì thông báo hiện ngay dưới ô đó, không cần dữ liệu demo.

**Đọc cột "Cách tái hiện":** `stage X` = Admin › Demo data › Đặt lại về giai đoạn X; `tới mốc "…"` = Đồng hồ demo › Tới mốc (tua đi và chạy bù các tác vụ định kỳ theo từng ngày); `(Dxx)` = kịch bản cùng số trong bảng kịch bản của trang Demo data; `{D1}`… = tài khoản trang Demo data điền sẵn sau khi nạp stage D. Mật khẩu mọi tài khoản demo: `123`. "✓" = đã thử trên máy chủ local.

**Loại:** *nhập sai* — dữ liệu gửi lên không hợp lệ · *sai quyền* — vai trò hoặc phạm vi Block không cho phép · *trạng thái* — bản ghi chưa/không còn ở trạng thái cho phép · *thời gian/trạng thái* — phụ thuộc mốc thời gian, cần tua đồng hồ hoặc stage phù hợp · *hệ thống* — quá tải hoặc dịch vụ ngoài.


## Đợt đăng ký và học kỳ (Manager đề nghị, Admin dựng kỳ)

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `RULE_REQUIRED` | Không thể tắt quy định hoàn tiền khi đơn đăng ký bị từ chối. Hãy đổi tỷ lệ hoàn tiền thay vì tắt. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `NOT_REQUESTER` | Chỉ Quản lý đã gửi đề nghị này mới sửa được. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `PRICES_LOCKED` | Học kỳ này đã có hóa đơn nên không thể đổi giá, tiền đặt cọc và tiền đặt cọc điện nước nữa. | thời gian/trạng thái | Stage A → Admin → Học kỳ N+1 (đã có hóa đơn cọc) → sửa giá. |  |
| `REQUEST_LOCKED` | (thông điệp ghép lúc chạy) | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `TERM_ALREADY_PUBLISHED` | Học kỳ này đã được công bố. | thời gian/trạng thái | Stage A → Admin → Học kỳ N+1 → Công bố lần nữa. |  |
| `TERM_CLOSED` | Học kỳ này đã kết thúc và không thể thay đổi. | thời gian/trạng thái | Stage D → Admin → Học kỳ N (đã kết thúc) → sửa thông tin. |  |
| `TERM_REQUEST_OPEN` | (thông điệp ghép lúc chạy) | thời gian/trạng thái | Stage 0 (D01) → manager01 gửi đề nghị mở đợt → gửi đề nghị thứ hai khi đề nghị đầu còn mở. |  |
| `REQUEST_NOT_BUILDABLE` | (thông điệp ghép lúc chạy) | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `REQUEST_NOT_SUBMITTED` | Chỉ đề nghị đã gửi mới có thể chuyển sang đang xử lý. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ROOM_TYPE_IN_USE` | Phòng loại này đang có người ở nên không thể đổi số giường. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `RULES_FIXED` | Học kỳ đã công bố giữ nguyên các quy định lúc mở. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `TERM_EXISTS` | A Term named … is already published. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `TERM_OVERLAP` | The stay dates overlap …. Published Terms cannot overlap. | trạng thái | Stage A → Admin → kỳ nháp mới có ngày ở trùng Học kỳ N+1 → Công bố. |  |

## Công cụ demo

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `DEMO_BASE_DATA_MISSING` | Thiếu các tài khoản demo của dữ liệu nền. Hãy nạp dữ liệu nền (db/seed) trước. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `DEMO_JUMP_RUNNING` | Đang tua, chờ xong rồi thử lại. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `DEMO_RESET_RUNNING` | Đang nạp giai đoạn, chờ xong rồi thử lại. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `DEMO_STAGE_NEEDED` | Hãy nạp giai đoạn A, B hoặc C trước: tệp này liệt kê những người của học kỳ sau. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Tài khoản, đăng nhập và quyền riêng tư

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `GOOGLE_SIGN_IN_DISABLED` | Hiện chưa thể đăng nhập bằng Google. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `GOOGLE_UNAVAILABLE` | Đăng nhập Google đang gặp sự cố. Hãy thử lại sau vài phút hoặc dùng email và mật khẩu. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `TOO_MANY_ATTEMPTS` | Thiết bị này đã thử quá nhiều lần. Hãy đợi vài phút rồi thử lại. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `EMERGENCY_CONTACTS_FULL` | Bạn đã có số người liên hệ khẩn cấp tối đa. Hãy sửa hoặc xóa bớt một người trước. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `INVITE_PENDING` | Người dùng chưa nhận lời mời. Tài khoản sẽ hoạt động khi họ đặt mật khẩu. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `LINK_INVALID` | Liên kết không hợp lệ hoặc đã hết hạn. Hãy yêu cầu liên kết mới. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `OWN_ACCOUNT` | Bạn không thể tự gỡ quyền Quản trị viên hoặc khóa tài khoản của chính mình. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `VALIDATION_FAILED` | Không thể bắt đầu đăng nhập Google. Hãy thử lại. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `WEAK_PASSWORD` | (thông điệp ghép lúc chạy) | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `WRONG_PASSWORD` | Mật khẩu hiện tại không đúng. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `ACCOUNT_DISABLED` | Tài khoản này đã bị khóa. Hãy liên hệ văn phòng ký túc xá. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ACCOUNT_LOCKED` | Too many failed attempts. Try again after …. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ACCOUNT_REJECTED` | Your student account was not verified: …[.\\s]+$ | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `GOOGLE_ACCOUNT_MISMATCH` | Tài khoản này đã liên kết với một tài khoản Google khác. Hãy liên hệ văn phòng ký túc xá. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `GOOGLE_DOMAIN_NOT_ALLOWED` | Sign in with your @… Google account. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `GOOGLE_NOT_FOR_DEMO` | Tài khoản demo này đăng nhập bằng mật khẩu, không dùng Google. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `GOOGLE_TOKEN_INVALID` | Đăng nhập Google thất bại. Hãy thử lại. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `INVALID_CREDENTIALS` | (thông điệp ghép lúc chạy) | sai quyền | Bất kỳ → đăng nhập sai mật khẩu. |  |
| `PASSWORD_REQUIRED` | Hãy đặt mật khẩu CampusStay trước khi tiếp tục. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `PROFILE_REQUIRED` | Hãy gửi thông tin sinh viên của bạn trước khi tiếp tục. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ALREADY_ACTIVE` | Tài khoản đang hoạt động không thể quay lại trạng thái Đã mời. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `PASSWORD_ALREADY_SET` | Tài khoản này đã có mật khẩu. Hãy dùng Đổi mật khẩu. | thời gian/trạng thái | Bất kỳ stage → tài khoản đã có mật khẩu → gọi Đặt mật khẩu lần đầu. |  |
| `ERASURE_PENDING` | Yêu cầu xóa dữ liệu của bạn đang chờ Quản lý xử lý. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `LAST_ADMIN` | Phải còn ít nhất một Quản trị viên đang hoạt động. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_INVITED` | (thông điệp ghép lúc chạy) | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Danh sách sinh viên, xác minh và đối soát

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `ALREADY_LOCKED` | Tài khoản này đã bị khóa. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `ALREADY_RESOLVED` | Mục này đã được xử lý. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `ALREADY_VERIFIED` | Tài khoản của bạn đã được xác minh. Hãy nhờ Quản lý sửa thông tin của bạn. | thời gian/trạng thái | Stage A → se220001 (đã xác minh) → gửi lại biểu mẫu xác minh. |  |
| `GENDER_LOCKED` | Không thể đổi giới tính khi sinh viên đang giữ giường hoặc có đơn đăng ký đang xử lý. | thời gian/trạng thái | Stage A → manager01 → Cư dân › se210001 (đang giữ giường) → đổi giới tính. |  |
| `NOT_LOCKED` | Tài khoản này không bị khóa. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `IMPORT_APPLIED` | Tệp này đã được nhập. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_PROFILE` | Sinh viên này chưa gửi thông tin. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_PENDING` | Tài khoản này không chờ xác minh. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Staff, ca trực và phân việc

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `ITEM_CLOSED` | Một số công việc vừa được đóng hoặc chuyển đi. Hãy tải lại danh sách rồi thử lại. | thời gian/trạng thái | Stage A → manager01 → Cư dân › Staff → chuyển việc của staffa02 trong lúc staffa02 vừa đóng việc đó. |  |

## Đơn đăng ký, đặt cọc và Vòng 2

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `ROOMMATE_CHECKS_EXHAUSTED` | Bạn đã dùng hết lượt kiểm tra mã bạn cùng phòng của học kỳ này. Hãy chọn Tự động ghép. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `BAD_PARAMETER` | Hãy chọn 24 giờ hoặc 7 ngày. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `NO_STUDENT_RECORD` | Không tìm thấy hồ sơ sinh viên của bạn. Hãy liên hệ văn phòng ký túc xá. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ALREADY_DECIDED` | Application … is … and cannot be reviewed now. | thời gian/trạng thái | Stage B → manager01 → Đăng ký › Đơn đăng ký → mở một đơn đã Allocated → Duyệt. |  |
| `INVITATION_CLOSED` | Lời mời này không còn hiệu lực. | thời gian/trạng thái | Stage A → sinh viên nhận lời mời ở cùng phòng → tới mốc "Đóng đăng ký" → bấm Chấp nhận lời mời. |  |
| `OFFER_CLOSED` | Đề nghị này không còn hiệu lực. | thời gian/trạng thái | Stage C (D12) → se220013 từ chối lựa chọn Vòng 2 → bấm Nhận lại; hoặc +1 ngày cho tới khi lựa chọn hết hạn rồi bấm Nhận. |  |
| `REGISTRATION_CLOSED` | Hiện không có học kỳ nào đang mở đăng ký. | thời gian/trạng thái | Stage A → tới mốc "Đóng đăng ký" → một sinh viên K22 chưa có đơn → Đăng ký › Đơn mới. |  |
| `BED_UNAVAILABLE` | Giường này không còn trống. Hãy hỏi nhân viên để chọn phương án khác. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CANNOT_CANCEL` | This Application can no longer be cancelled here. …Contact the dormitory office. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CLAIM_WAITING` | Quản lý đang kiểm tra khoản chuyển của bạn. Hãy hủy sau khi khoản chuyển được xác nhận hoặc từ chối. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_ELIGIBLE` | You cannot apply for ….  | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_SUBMITTED` | Chỉ đơn đã nộp mới có thể đưa vào xét duyệt. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_WAITLISTED` | Chỉ rút được đơn đang trong danh sách chờ. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Xếp phòng (chạy thử, chạy chính thức, chốt)

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `RENEWAL_REQUESTS_OPEN` | (thông điệp ghép lúc chạy) | thời gian/trạng thái | Stage A → manager01 → Xếp phòng → Chạy chính thức khi yêu cầu kỳ sau (D04) chưa duyệt hết. |  |
| `RUN_CLOSED` | This run is … and cannot change. | thời gian/trạng thái | Stage B → manager01 → Đăng ký › Xếp phòng → mở lượt chạy đã chốt → Sửa đề xuất. |  |
| `RUN_PARTLY_COMMITTED` | Blocks of … are already committed. Finish that run before starting a new one. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `ASSIGNMENT_EARLY` | (thông điệp ghép lúc chạy) | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ASSIGNMENT_IN_REVIEW` | Đề xuất vòng 1 của học kỳ này vẫn đang được xem xét. Hãy chốt hoặc hủy trước khi chạy vòng 2. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `BLOCK_SUBMITTED` | Tòa này đang chờ Quản lý duyệt nên chưa thể thay đổi. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CONFLICTS_LEFT` | (thông điệp ghép lúc chạy) | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `DRY_RUN` | Lượt chạy thử chỉ để xem trước: không thể sửa hoặc chốt. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_BED_LEFT` | Không còn giường trống loại này. Hãy chọn phương án khác hoặc đưa vào danh sách chờ. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOTHING_TO_ASSIGN` | No approved application of … is waiting for a Bed. Approve applications first, then run the assignment. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `RENEWAL_FILING` | Continuing residents can still file next-Term requests… until the request deadline. Run the assignment after it. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Thanh toán và hoàn tiền

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `NOT_REFUND_APPROVER` | This refund is decided by …ADMIN | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ALREADY_PAID` | Hóa đơn này đã được thanh toán. | thời gian/trạng thái | Stage A (D03) → se220001 báo chuyển khoản, manager01 xác nhận → se220001 bấm Báo chuyển khoản lần nữa. |  |
| `ALREADY_REMINDED` | Sinh viên vừa được nhắc chưa đến một ngày trước. | thời gian/trạng thái | Stage B → manager01 → Tài chính → nhắc cùng một sinh viên hai lần trong một ngày. |  |
| `DEADLINE_PASSED` | Hóa đơn này đã quá hạn thanh toán. | thời gian/trạng thái | Stage A → se220003 (đơn chờ cọc) → tới mốc "Đóng đăng ký" (đơn hết hạn) → Thanh toán › Báo đã chuyển khoản. |  |
| `REFUND_CLOSED` | Khoản hoàn tiền này không còn chờ chuyển khoản. | thời gian/trạng thái | Stage C → manager01 → Tài chính › Hoàn tiền → hoàn một khoản đã Paid lần thứ hai. |  |
| `UTILITY_OVERDUE` | Hãy thanh toán hóa đơn điện nước quá hạn trước, sau đó mới đến tiền phòng học kỳ sau. | thời gian/trạng thái | Stage B (D07) → se200001 (nợ điện nước quá hạn) → Thanh toán › phí kỳ sau → Báo đã chuyển khoản. |  |
| `ACCOUNT_ENTERED` | Sinh viên đã nhập tài khoản ngân hàng. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `AMOUNT_SHORT` | Số tiền chuyển ít hơn hóa đơn. Hãy hoàn lại hoặc chờ sinh viên chuyển bù. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CLAIMS_EXHAUSTED` | Your transfer was not found too many times. Show the …receipt at the dormitory office: a Manager records the payment. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `INVOICE_NOT_PAYABLE` | This Invoice cannot be paid: it is …. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `INVOICE_PAYABLE` | Khoản chuyển này đủ thanh toán hóa đơn: hãy xác nhận thay vì hoàn lại. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_BANK_ACCOUNT` | Chưa cấu hình tài khoản ngân hàng nhận chuyển khoản. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_CLAIM_WAITING` | Hóa đơn này không có báo chuyển khoản nào đang chờ. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_REFUND_ACCOUNT` | Sinh viên chưa nhập tài khoản ngân hàng từ danh sách. Hãy nhắc sinh viên nhập. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_PAID` | Biên lai có sau khi hóa đơn được thanh toán. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `REFUND_NOT_APPROVED` | Chỉ khoản hoàn tiền đã được duyệt mới có thể đánh dấu đã chuyển. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `REFUND_ON_HOLD` | A payment claim of this student waits for a decision. …Confirm or reject it first: it changes this refund. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `REFUND_SAME_PERSON` | The Manager who decided a refund may not pay it. Ask …another Manager. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `TRANSFER_RECORDED` | Khoản chuyển này đã được ghi nhận. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Tiền phòng còn lại và nhận phòng muộn

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `LATE_REQUEST_CLOSED` | Thời gian nhận phòng đã kết thúc. Hãy hỏi quầy ký túc xá về việc nhận phòng muộn. | thời gian/trạng thái | Stage B → tới mốc "Hết hạn nhận phòng" của kỳ sau → se220005 → Xin nhận phòng muộn. |  |
| `LATE_REQUEST_EXISTS` | Sinh viên này đã có yêu cầu nhận phòng muộn trong học kỳ này: mỗi học kỳ chỉ một yêu cầu. | thời gian/trạng thái | Stage B (D09) → se220007 (đã được duyệt) → Phòng của tôi → Xin nhận phòng muộn lần hai. |  |

## Nhận phòng và kiểm kê

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `NOT_CHECKED_IN` | Sinh viên này chưa nhận phòng nên chưa thể trả phòng. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `LATE_NOT_ALLOWED` | Chỉ biên bản đã chốt do quá hạn mới nhận báo cáo trễ. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `STAFF_ASSIGN_SELF_ONLY` | Nhân viên chỉ được tự nhận yêu cầu cho mình. Quản lý mới được giao cho người khác. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `FAMILY_DAY_NO_OVERDUE_GUESTS` | Không có khách nào cần nhắc: không ai còn ở lại quá giờ mà chưa được xác nhận. | thời gian/trạng thái | Stage E (E02) → staffa01 → Nhắc khách quá giờ khi chưa ai quá giờ. |  |
| `INVENTORY_FINAL` | Biên bản đã chốt không hủy được. | thời gian/trạng thái | Stage D (D18) → {D6} (biên bản đã chốt) → staffa01 → Hủy biên bản. |  |
| `INVENTORY_NOT_STARTED` | Hãy bắt đầu kiểm kê nhận phòng trước. | thời gian/trạng thái | Stage D → {D1} → gửi biên bản khi chưa bấm Bắt đầu kiểm kê (gọi API trực tiếp). |  |
| `INVENTORY_STARTED` | Bạn đã bắt đầu kiểm kê nhận phòng rồi. | thời gian/trạng thái | Stage D (D18) → {D2} (đã có bản nháp) → bấm Bắt đầu kiểm kê lần nữa. |  |
| `LATE_ALREADY_SENT` | Bạn đã gửi báo cáo trễ rồi. | thời gian/trạng thái | Stage D (D20) → {D7} → gửi báo cáo trễ hai lần. |  |
| `NO_LATE_REPORT` | Sinh viên chưa gửi báo cáo trễ. | thời gian/trạng thái | Stage D (D20) → staffa01 → chấp nhận một món "có từ trước" của {D8} (chưa gửi báo cáo trễ). |  |
| `NOT_STARTED` | Hãy giao việc trước khi đánh dấu đã xử lý. | thời gian/trạng thái | Stage A → staffa02 → bấm Đã xử lý một yêu cầu chưa giao. |  |
| `VISITOR_ALREADY_IN` | Khách này đã vào rồi. | thời gian/trạng thái | Stage E (E02) → staffa01 → quét vé mẹ của se200003 (đã ở trong). |  |
| `ASSIGNED_TO_SOMEONE_ELSE` | This request is assigned to …. Only a Manager can move it to someone else. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CHECK_IN_NOT_READY` | You cannot receive the Room yet: …;  | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `FURNITURE_ITEM_FIXED` | Yêu cầu này được tạo cho món nội thất này nên không thể đổi. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `INVENTORY_SUBMITTED` | Biên bản kiểm kê của bạn đã được nộp. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `MAJOR_NEEDS_VISIT` | Biên bản lệch lớn phải được kiểm tra tại phòng cùng sinh viên: hãy hẹn giờ xuống phòng. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_INVENTORY_NEEDED` | Bạn không có phòng nào cần kiểm kê khi nhận. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_RESOLVED` | Hãy đánh dấu yêu cầu đã xử lý xong trước khi đóng. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_TO_REVIEW` | Chỉ biên bản đã nộp mới xác nhận được. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_VERIFYING` | Hãy hẹn xuống phòng trước khi ghi nhận thực tế. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `STUDENT_NOT_AGREED` | Sinh viên chưa đồng ý với khoản đền nội thất. Hãy nhờ sinh viên bấm đồng ý trên app. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `VISITOR_NOT_INSIDE` | Khách này chưa vào. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `VISITOR_SAFETY_NOT_CONFIRMED` | The student has not confirmed yet that this guest is safe. Send a reminder and check the guest… out once the student confirms. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Trả phòng và tiền đền nội thất

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `ALREADY_AGREED` | Bạn đã đồng ý với khoản đền này. | thời gian/trạng thái | Stage D (D21) → se210003 → Đồng ý tiền đền → bấm Đồng ý lần nữa. |  |
| `ALREADY_CHECKED_OUT` | Sinh viên này đã trả phòng. | thời gian/trạng thái | Stage C (D11) → staffa01 → trả phòng se210004 → trả phòng lần nữa. |  |
| `DISPUTE_OPEN` | Nhân viên đang xem lại ý kiến không đồng ý của bạn. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `DECLARATION_SUBMITTED` | Bạn đã nộp kê khai trả phòng; không thể thay đổi nữa. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_OPEN_DISPUTE` | Sinh viên không có ý kiến không đồng ý nào cần trả lời. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOTHING_TO_AGREE` | Nhân viên chưa ghi nhận việc trả phòng của bạn. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOTHING_TO_DISPUTE` | Nhân viên chưa ghi nhận việc trả phòng của bạn. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOTHING_TO_REVIEW` | Món này không chờ Manager quyết định. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Chấm dứt chỗ ở

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `ALREADY_TERMINATED` | Hợp đồng ở này đã bị chấm dứt. | thời gian/trạng thái | Stage A (D07) → manager01 → chấm dứt se200004 lần nữa. |  |
| `TERMINATION_CLOSED` | Việc chấm dứt hợp đồng ở này đã kết thúc. | thời gian/trạng thái | Stage C → manager01 → Chấm dứt → mở chấm dứt của se200004 sau khi trả phòng → Hủy. |  |
| `TERMINATION_OVERDUE` | This termination is overdue: the next-Term Bed was …released and the door code changed. Place the student again instead of cancelling. | thời gian/trạng thái | Stage A (D07) → se200004 (thông báo chấm dứt) → tới mốc quá ngày phải dọn đi → manager01 → hủy chấm dứt. |  |

## Yêu cầu kỳ sau, phí kỳ sau và chuyển kỳ

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `FEES_BLOCKED` | (thông điệp ghép lúc chạy) | thời gian/trạng thái | Stage A → manager01 → Cư dân › Chuyển kỳ → Phát hành phí kỳ sau trước M4/M5 (yêu cầu chưa duyệt, danh sách chưa đối soát). |  |
| `NO_WINDOW` | Yêu cầu này không thuộc thời gian gửi yêu cầu nào. | thời gian/trạng thái | Stage C → staffa01 → quyết định một yêu cầu đổi phòng vận hành như một yêu cầu kỳ sau (gọi API trực tiếp). |  |
| `REQUESTS_CLOSED` | Next-Term requests for … closed on …. | thời gian/trạng thái | Stage A → tới mốc "M3 Đóng yêu cầu" → se210002 → gửi gia hạn. |  |
| `WINDOW_NOT_OPEN` | The requests window of … has not opened yet. | thời gian/trạng thái | Stage 0 → Admin công bố kỳ có M2 sau hôm nay → sinh viên đang ở → Yêu cầu kỳ sau. |  |
| `FEES_ISSUED` | The next-Term fees are issued, so next-Term Beds are fixed.… A Manager can still move a student. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_NEXT_TERM_BED` | Sinh viên này không có giường cho học kỳ sau. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_AN_EXTENSION` | Ở đây chỉ duyệt yêu cầu gia hạn. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `STAY_TOO_LONG` | A stay can be at most … Terms. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Đổi phòng và hoán đổi giường

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `CROSS_BLOCK` | Việc chuyển sang tòa khác do Quản lý quyết định. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `MANAGER_DECIDES` | Tiền phòng học kỳ sau đã được phát hành: giờ chỉ Quản lý mới chuyển sinh viên cho học kỳ sau. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ALLOCATION_ENDED` | Sinh viên này không còn giữ giường. | thời gian/trạng thái | Stage B → tới mốc "Hạn tiền phòng còn lại" (giường của se220004 bị giải phóng) → staffa01 → Quầy › Nhận phòng se220004. | ✓ phần giải phóng giường (chưa thử lỗi ở quầy) |
| `OVERDUE_INVOICE` | Hãy thanh toán hóa đơn quá hạn trước khi yêu cầu đổi phòng. | thời gian/trạng thái | Stage A (D07) → se200001 (nợ điện nước quá hạn) → Yêu cầu › Đổi phòng. |  |
| `TERMINATION_OPEN` | Chỗ ở này đang bị chấm dứt. Hãy hủy việc chấm dứt trước khi chuyển sinh viên. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `BED_NOT_AVAILABLE` | Giường này không còn trống. Hãy chọn giường khác. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `BED_TAKEN` | Giường này vừa có người nhận. Hãy chọn giường khác. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `EXTEND_FIRST` | Đây là học kỳ cuối trong hợp đồng ở của bạn: hãy gửi yêu cầu gia hạn trước. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_PRICE` | Room … has no price in …. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_A_MATCH` | Giường của bạn không đúng với điều sinh viên này cần. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `OPEN_REQUEST` | Bạn đã có một yêu cầu đổi phòng đang mở trong học kỳ này. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `OPEN_SWAP` | Bạn đã có một yêu cầu hoán đổi đang chờ. Hãy chờ kết quả hoặc để nó hết hạn. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `PRICE_DIFFERS` | The next-Term fee is paid: move this student only to a… Bed of the same price. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `RESERVED_FOR_NEW_STUDENTS` | Các giường trống loại này được giữ cho sinh viên mới. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `SAME_ROOM` | Giường này ở ngay phòng hiện tại của sinh viên. Hãy chọn giường ở phòng khác. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `SWAP_CHECKS_FAILED` | Yêu cầu hoán đổi không còn đáp ứng điều kiện. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Điện nước và nợ

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `PERIOD_CLOSED` | Kỳ chỉ số đã đóng: hóa đơn đã được phát hành. | thời gian/trạng thái | Stage A → staffa01 → mở một kỳ chỉ số đã chốt → Nhập chỉ số. |  |
| `PERIOD_NOT_ENDED` | Tháng này chưa kết thúc. Hãy đóng kỳ từ ngày đầu tiên của tháng sau. | thời gian/trạng thái | Stage A → staffa01 → Chỉ số điện nước → Chốt kỳ tháng này trước ngày 1 tháng sau; tua +1 ngày qua đầu tháng thì chốt được. |  |
| `READING_MISSING` | Hãy nhập chỉ số trước khi xác nhận. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `READINGS_MISSING` | (thông điệp ghép lúc chạy) | trạng thái | Stage A (D07) → staffa01 → chốt kỳ khi còn phòng thiếu chỉ số (chưa nhập file mẫu). |  |
| `READINGS_TO_CHECK` | Confirm the … reading | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Sửa chữa, SLA và leo thang

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `NOT_YOUR_REQUEST` | Chỉ sinh viên đã báo mới rút được yêu cầu. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `REQUEST_CLOSED` | Yêu cầu này không còn mở. | thời gian/trạng thái | Stage A (D06) → se200009 xác nhận đã sửa → staffa02 → Bắt đầu lại. |  |
| `REQUEST_STARTED` | Yêu cầu đã bắt đầu được xử lý nên không rút được nữa. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `ESCALATION_HANDLED` | Yêu cầu quá hạn này đã được xử lý. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_FREE_BED` | Không còn giường trống ở phòng khác cho sinh viên này. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_RESIDENT` | Sinh viên hiện không ở phòng nào: không có gì để chuyển. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Kiểm tra phòng

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `INSPECTION_NOT_ASSIGNED` | Đợt kiểm tra này đã được giao cho nhân viên khác. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ROOM_OPEN` | Phòng này vẫn đang mở. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `RUN_SUBMITTED` | Lượt kiểm tra này đã được nộp. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `CHECKLIST_ARCHIVED` | Danh mục kiểm tra này đã lưu trữ. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CHECKLIST_IN_USE` | Danh mục kiểm tra này đã được dùng trong lịch hoặc đợt kiểm tra nên không thể xóa. Hãy lưu trữ để giữ lại lịch sử. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `CHECKLIST_NOT_PUBLISHED` | Danh mục kiểm tra của lịch này chưa được công bố. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NOT_ARCHIVED` | Chỉ khôi phục được danh mục kiểm tra đã lưu trữ. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ROOM_DONE` | This Room is already …INSPECTED | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `SUBMIT_NOT_CONFIRMED` | Một số phòng chưa kiểm tra xong. Hãy xác nhận để vẫn gửi kết quả. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Phòng, hạng phòng, nội thất và mã cửa

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `DOOR_CODES_DISABLED` | Máy chủ này chưa được thiết lập mã cửa. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `MOVE_CLOSED` | This move is already …. | thời gian/trạng thái | *Cách chung:* Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác. |  |
| `ROOM_ALREADY_OUT_OF_SERVICE` | Room … is already out of service. | thời gian/trạng thái | Stage A → Admin › Tòa nhà → đánh dấu ngừng dùng một phòng hai lần. |  |
| `ROOM_CLASS_LOCKED` | Beds of Room … are already given for … or later, so its Room Class can change only from a later Term. | thời gian/trạng thái | Stage B → staffa01 → đổi hạng phòng A-501 từ kỳ sau (giường đã giao cho kỳ sau). |  |
| `TERM_STARTED` | The stay of … has started, so its Room Classes are fixed. | thời gian/trạng thái | Stage A → staffa01 → Phòng › A-509 → đổi hạng phòng từ kỳ đang ở. |  |
| `BLOCK_IN_USE` | Students live in or are placed in Block …, so its …gender cannot change. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `DOOR_CODE_NOT_READY` | Mã cửa của bạn chưa sẵn sàng. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `FURNITURE_MISSING` | The store of Block … does not have the furniture this Room Class needs: …. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ITEM_DISPOSED` | Item … is disposed and cannot change. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `MOVE_PLANNED` | Item … already has a planned move. Finish or cancel it first. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_PROPOSED_CODE` | Room … has no new door code to confirm. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_ROOM_CLASS` | Hãy tạo một hạng phòng đang dùng trước. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `NO_ROOM_TYPE` | Hãy tạo một loại phòng đang dùng trước. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ROOM_IN_SERVICE` | Room … is already in service. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ROOM_OCCUPIED` | Move the … resident | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ROOM_PROMISED` | Beds of Room … are offered or given to …students for a coming Term. Move or withdraw them before you set it out of service. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `ROOM_RETIRED` | (thông điệp ghép lúc chạy) | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `SAME_LOCATION` | Item … is already in …. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `TYPE_REQUIRED` | A Room Class requires …. Remove it from the Room Class requirements first. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Ngày thăm thân

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `FAMILY_DAY_ALREADY_REGISTERED` | Bạn đã đăng ký khách cho Ngày thăm thân này. | thời gian/trạng thái | Stage E (E03) → se200007 (đã đăng ký mẹ) → Đăng ký lần nữa. |  |
| `FAMILY_DAY_ENDED` | Ngày thăm thân này đã bị hủy hoặc đã kết thúc. | thời gian/trạng thái | Stage E (E04) → manager01 → "Ngày gia đình tháng trước" → Hủy. |  |
| `FAMILY_DAY_NOT_OVER` | The last time slot ends at …. Close the Family Day after it. | thời gian/trạng thái | Stage E (E02) → manager01 → "đang diễn ra" → Kết thúc trước khung giờ cuối; tua +1 giờ cho tới sau khung cuối thì kết thúc được. |  |
| `FAMILY_DAY_SLOT_STARTED` | Khung giờ này đã bắt đầu. Hãy chọn khung giờ sau. | thời gian/trạng thái | Stage E (E03) → se210012 → đăng ký vào khung giờ đã bắt đầu (tua tới giờ khung đầu). |  |
| `FAMILY_DAY_STARTED` | Đã có khách vào. Hãy kết thúc Ngày thăm thân thay vì hủy. | thời gian/trạng thái | Stage E (E02) → manager01 → "Ngày gia đình · đang diễn ra" → Hủy. |  |
| `FAMILY_DAY_CANCELLED_NO_STATS` | Ngày thăm thân này đã bị hủy nên không có số liệu thống kê. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `FAMILY_DAY_IN_THE_PAST` | Thời điểm đóng đăng ký và khung giờ đầu tiên phải ở tương lai. Hãy sửa lại thời gian trước. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `FAMILY_DAY_NOT_DRAFT` | Chỉ bản nháp mới sửa được. Hãy hủy Ngày thăm thân này và tạo một sự kiện mới. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `FAMILY_DAY_NOT_PUBLISHED` | Chỉ Ngày thăm thân đã công bố mới kết thúc được. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `FAMILY_DAY_NOTHING_TO_CONFIRM` | Không có người thân nào của bạn còn ở lại quá giờ nên không cần xác nhận. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `REGISTRATION_CANCELLED` | Đăng ký này đã bị hủy. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `REGISTRATION_IN_USE` | Đã có khách của đăng ký này vào nên không thể hủy. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Thông báo, trợ lý AI và hệ thống chung

| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |
|---|---|---|---|---|
| `ASSISTANT_BUSY` | Trợ lý đang trả lời nhiều sinh viên. Hãy thử lại sau một phút. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `ASSISTANT_INTERRUPTED` | Câu trả lời bị gián đoạn. Bạn hãy hỏi lại sau giây lát. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `ASSISTANT_LIMIT` | Bạn đã hỏi nhiều câu trong một giờ qua. Hãy thử lại sau. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `ASSISTANT_NO_ANSWER` | Trợ lý chưa trả lời được. Hãy hỏi bằng cách khác. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `ASSISTANT_OFFLINE` | Trợ lý đang offline. Hãy thử lại sau. | hệ thống | *Cách chung:* Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo. |  |
| `ASSISTANT_NO_QUESTION` | Hãy kết thúc cuộc trò chuyện bằng câu hỏi của bạn. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `BAD_PAGE` | Page must be 1 or more and page size between 1 and …. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `FILE_TOO_LARGE` | Tệp quá lớn khi giải nén. Chỉ giữ lại danh sách trong tệp và tải lên lại. | nhập sai | *Cách chung:* Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow. |  |
| `BLOCK_OUT_OF_SCOPE` | You do not have access to Block …. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `FILE_TYPE_NOT_ALLOWED` | (thông điệp ghép lúc chạy) | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `FORBIDDEN` | Bạn không có quyền thực hiện thao tác này. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `NO_BLOCK` | Tài khoản của bạn chưa được gán tòa nào. Hãy liên hệ quản trị viên. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `UNAUTHENTICATED` | Phiên đăng nhập đã kết thúc. Hãy đăng nhập lại. | sai quyền | *Cách chung:* Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó. |  |
| `ALREADY_CHECKED_IN` | (thông điệp ghép lúc chạy) | thời gian/trạng thái | Stage D (D18) → {D6} → bấm Nhận phòng lần nữa. |  |
| `CHECK_IN_BLOCKED` | Check-in is blocked: …;  | thời gian/trạng thái | Stage D (D20) → se220007 (đến muộn đã duyệt, chưa trả tiền phòng) → Phòng của tôi → Bắt đầu kiểm kê. |  |
| `APPLICATION_CHANGED` | Một đơn vừa thay đổi. Hãy tải lại trang và thử lại. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `DEMO_TOOLS_OFF` | Công cụ demo đang tắt trên máy chủ này. | trạng thái | Máy chủ tắt DEMO_TOOLS → Admin › Demo data → Đặt lại hoặc Tua. | ✓ (test tự động) |
| `DEVICE_IN_USE` | Thiết bị này vẫn đang nhận thông báo của một tài khoản khác. Hãy đăng xuất tài khoản đó trước. | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |
| `MANY_MATCHES` | (thông điệp ghép lúc chạy) | trạng thái | *Cách chung:* Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E). |  |

## Mã chưa có cách tái hiện riêng

167 mã dùng cách chung của loại. Nhóm *thời gian/trạng thái* là nhóm nên viết cách riêng trước:

- `RUN_PARTLY_COMMITTED` (Xếp phòng (chạy thử, chạy chính thức, chốt))
- `TERMINATION_OPEN` (Đổi phòng và hoán đổi giường)
- `DISPUTE_OPEN` (Trả phòng và tiền đền nội thất)
- `ALREADY_ACTIVE` (Tài khoản, đăng nhập và quyền riêng tư)
- `ALREADY_RESOLVED` (Danh sách sinh viên, xác minh và đối soát)
- `ALREADY_LOCKED` (Danh sách sinh viên, xác minh và đối soát)
- `NOT_LOCKED` (Danh sách sinh viên, xác minh và đối soát)
- `MOVE_CLOSED` (Phòng, hạng phòng, nội thất và mã cửa)
- `ROOM_OPEN` (Kiểm tra phòng)
- `RUN_SUBMITTED` (Kiểm tra phòng)
- `REQUEST_STARTED` (Sửa chữa, SLA và leo thang)
- `REQUEST_LOCKED` (Đợt đăng ký và học kỳ (Manager đề nghị, Admin dựng kỳ))

## Lộ trình demo trọn một kỳ

Một buổi demo đi theo thời gian của kỳ: nạp một stage làm điểm xuất phát, rồi dùng **Admin › Demo data › Đồng hồ demo › Tới mốc**. Mỗi lần tua, các tác vụ định kỳ chạy bù theo từng ngày bị bỏ qua, và trang hiện số bản ghi mỗi tác vụ đã xử lý. Không lùi được: muốn quay lại thì đặt lại một stage (đồng hồ về giờ thật). Mỗi màn hình hiện dải "Giờ demo" khi đồng hồ đang chạy trước giờ thật.

Hai học kỳ cùng lúc: kỳ **N** đang ở, kỳ **N+1** đang mở đăng ký và nhận yêu cầu của cư dân cũ. Tên kỳ (vd FA26, SP27) tính theo ngày nạp.

| # | Xuất phát / tua tới | Chuyện xảy ra | Mở màn hình nào | Kịch bản |
|---|---|---|---|---|
| 1 | **Stage 0**: Hệ thống mới | Chưa có kỳ nào: Manager đề nghị mở đợt, Admin dựng kỳ bằng trình hướng dẫn rồi công bố. | manager01 › Đăng ký › Đề nghị mở đợt; admin01 › Đợt đăng ký › Yêu cầu | D01 |
| 2 | **Stage A**: Mở yêu cầu kỳ sau và đăng ký | Sinh viên mới nộp đơn và báo chuyển cọc; cư dân cũ gửi gia hạn, đổi phòng, hoán đổi, kết thúc ở. | se220001 › Đăng ký; manager01 › Tài chính › Xác nhận thanh toán; se210002 › Yêu cầu | D03 D04 |
| 3 | Tới **M3 Đóng yêu cầu** (kỳ N+1) | Chỗ ở kỳ sau còn "chờ gia hạn" bị hủy. | se210003 › Yêu cầu kỳ sau; manager01 › Cư dân › Yêu cầu kỳ sau | D04 |
| 4 | Tới **Đóng đăng ký** (kỳ N+1) | Đơn chưa đóng cọc hết hạn, hóa đơn cọc bị hủy. | se220003 › Đăng ký (Hết hạn); sinh viên mới › Đơn mới | D03 |
| 5 | Tới **M4 Hạn duyệt yêu cầu** (kỳ N+1) | Manager được nhắc yêu cầu chưa duyệt; chạy thử, chạy chính thức và chốt xếp phòng. | manager01 › Cư dân › Yêu cầu kỳ sau; Đăng ký › Xếp phòng | D04 |
| 6 | Tới **M5 Hạn đối soát** (kỳ N+1) | Đã công bố kết quả: sinh viên mới thấy phòng và tiền phòng; đối soát danh sách đang học. | sinh viên mới › Phòng của tôi; manager01 › Cư dân › Đối soát | D05 |
| 7 | Tới **M6 Phát hành phí kỳ sau** (kỳ N+1) | Phí kỳ sau được phát hành; nhắc thanh toán gửi đúng ngày. | cư dân cũ › Thanh toán; manager01 › Xác nhận thanh toán | D10 |
| 8 | Tới **Hạn tiền phòng còn lại** (kỳ N+1) | Sinh viên mới chưa trả tiền phòng mất giường và mất cọc. | se220004 › Phòng của tôi; manager01 › Phê duyệt › Nhận phòng muộn | D09 |
| 9 | Tới **M7 Hạn phí kỳ sau** (kỳ N+1) | Phí kỳ sau chưa trả bị hủy, giường kỳ sau được giải phóng; Vòng 2 xếp lại. | se200005 › Phòng của tôi; manager01 › Đăng ký › Xếp phòng › Vòng 2 | D10 D12 |
| 10 | Tới **Hết kỳ ở của kỳ N** (kỳ N) | Tuần chuyển kỳ: người rời đi, người chuyển phòng, phòng cần chỉ số và mã cửa mới. | staffa01 › Quầy › Trả phòng; Chỉ số theo phòng; Mã cửa | D11 |
| 11 | Tới **Hạn trả phòng** (kỳ N) | Chấm dứt chưa trả phòng chuyển sang quá hạn. | staffa01 › Quầy › Trả phòng se210003; se210003 › Phòng của tôi | D21 |
| 12 | Tới **Mở nhận phòng** (kỳ N+1) | Mã cửa được phát cho người đã trả đủ; mở các đợt kiểm tra phòng. | cư dân mới › Phòng của tôi › Kiểm kê nhận phòng; staffa01 › Biên bản kiểm kê; Kiểm tra phòng | D17 D18 D19 D20 |
| 13 | Tới **Hết hạn nhận phòng** (kỳ N+1) | Biên bản chưa nộp được chốt theo gốc của phòng. | cư dân trễ › Báo cáo trễ; staffa01 › Biên bản kiểm kê | D20 |
| 14 | **Stage E**: Ngày thăm thân | Năm Ngày thăm thân của Block A: một ngày cần kết thúc, một ngày đang diễn ra, một ngày mở đăng ký, một bản nháp, một ngày đã xong. | manager01 › Ngày thăm thân; staffa01 › Quầy tiếp đón; se210006 › Ngày thăm thân | E01 E02 E03 E04 |


Các việc chạy suốt kỳ, cho xem ở bất kỳ bước nào: sửa chữa và SLA (D06: `req.escalation` leo thang yêu cầu quá hạn khi tua +1 giờ, +1 ngày), điện nước và nợ (D07: chốt kỳ khi tua qua ngày 1 đầu tháng; nợ quá hạn đi từ cảnh báo 1 → cảnh báo cuối → chấm dứt khi tua qua ngày chấm dứt), nội thất và mã cửa (D08), tổng quan và nhật ký (D13).

## Lỗi phát hiện khi chạy thử demo (30/11/2026)

| # | Nơi | Mô tả | Tình trạng |
|---|---|---|---|
| 1 | Sinh viên › Trang chủ (web) | Đơn đã kết thúc (bị giải phóng vì không trả tiền phòng, hết hạn, bị từ chối, đã hủy) vẫn hiện thẻ "Đơn của bạn đang được xét duyệt": `stageOf` trong `StudentHome.jsx` chỉ phân biệt "Chờ đặt cọc" và "đã nộp". Thấy với se220004 sau khi tua qua hạn tiền phòng còn lại. | Chưa sửa. |
| 2 | Tác vụ `bil.refund-account-retention` | Lịch chạy hằng ngày gọi `run()` từ chính bean, bỏ qua `@Transactional`, nên khi có tài khoản hoàn tiền cần xóa thì ghi nhật ký lỗi `IllegalTransactionStateException` và không xóa gì (cả trên production). | Đã sửa (TC-BIL-411). |
