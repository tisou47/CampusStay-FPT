# Đồng hồ demo: demo trọn một kỳ trên server đã deploy

Ngày: 29/11/2026 · Nhánh: `feat/demo-clock` (từ `origin/main` @ `26d2e82c`) · Trạng thái: chờ duyệt

## 1. Mục đích

Hiện tại muốn demo một workflow thì phải nạp một trong sáu stage dữ liệu dựng sẵn (0, A–E). Mỗi stage là một khoảnh khắc đứng yên của kỳ. Vì vậy nhiều đoạn của timeline không demo được:

- đóng đăng ký → chạy xếp phòng → chốt → công bố kết quả;
- M4 (hạn duyệt yêu cầu), M5 (hạn đối soát);
- sau M7, sau hạn tiền phòng còn lại;
- giữa kỳ.

Các ngoại lệ phụ thuộc thời gian (hết hạn, quá hạn, bị giải phóng, quá SLA) chỉ xem được kết quả đã nạp sẵn, không thấy được lúc chúng xảy ra.

Mục tiêu: trên **server đã deploy**, cho Admin **tua thời gian hệ thống tới từng mốc của kỳ**. Hệ thống chạy bù các job, để người xem thấy kỳ diễn tiến thật: đơn hết hạn, phí quá hạn, giường bị giải phóng, mã cửa được phát. Kèm theo là **bảng ngoại lệ của từng workflow**, ghi rõ cách gây ra từng ngoại lệ khi demo.

## 2. Mục tiêu, ngoài phạm vi, điều không được xảy ra

**Mục tiêu**
- G1. Một độ lệch thời gian duy nhất, áp dụng thống nhất cho backend, database (qua tham số), web và mobile.
- G2. Có nút "Tới mốc …" sinh ra từ ngày của các kỳ hiện có, cùng các bước nhỏ +1 giờ và +1 ngày.
- G3. Sau mỗi lần tua, mọi job theo lịch chạy một lượt theo đúng thứ tự nghiệp vụ. Kết quả (số bản ghi mỗi job xử lý) hiện lên cho Admin.
- G4. Mọi màn hình của mọi vai trò hiện rõ là đang ở giờ demo.
- G5. Có bảng ngoại lệ phủ đủ các mã lỗi của backend (đếm được 228 mã ở `origin/main`). Mỗi mã có cách tái hiện.

**Ngoài phạm vi**
- Tua lùi. Muốn quay lại thì reset stage, độ lệch về 0.
- Tự sinh dữ liệu mà con người lẽ ra phải nhập khi tua qua nhiều tháng (chỉ số điện nước, xác nhận thanh toán, duyệt đơn). Tua chỉ chạy job, không đóng vai người dùng.
- Viết lại các stage A–E. Chúng vẫn là điểm xuất phát; chỉ thêm dòng `scenarios.csv` cho những ngoại lệ còn thiếu dữ liệu.
- Giả giờ ở tầng hệ điều hành (libfaketime): production dùng Azure Database for PostgreSQL managed, không gắn được.

**Điều không được xảy ra** (có xảy ra thì tính năng coi như hỏng, dù vẫn chạy)
- A1. Server bật `DEMO_TOOLS=false` mà có bất kỳ thứ gì đổi theo. Độ lệch phải luôn bằng 0, endpoint phải trả lỗi.
- A2. Sau khi tua, cùng một sự kiện nhưng hai ngày khác hệ quy chiếu. Ví dụ: hóa đơn ghi ngày phát hành theo giờ thật nhưng hạn trả theo giờ demo; web đếm ngược khác số mà server tính.
- A3. Tua xong thì mọi người bị đăng xuất, hoặc phiên đăng nhập không bao giờ hết hạn.
- A4. Tua qua một mốc mà job không xử lý, chỉ vì job đó "chỉ xét hôm nay".

## 3. Ràng buộc

- `main` là production: push `main` thì tự deploy (backend lên Azure VM bằng Docker Compose, web lên Vercel). Server production cũng là server demo (`DEMO_TOOLS=true`). Tài khoản trên đó là tài khoản demo, email được chuyển về Gmail của nhóm (`MAIL_REDIRECT_TO`).
- Database production là PostgreSQL managed, không đổi được giờ của database. Mọi giờ nghiệp vụ phải lấy từ app.
- Chỉ có một instance API, nên độ lệch có thể giữ trong bộ nhớ và đọc lại từ database khi khởi động.
- Migration Flyway đã áp dụng thì không được sửa, chỉ được thêm `V<next>__…`.
- Backend: `mvn -o verify` phải pass. Web: `npm run build` phải pass.

## 4. Các cách đã cân nhắc

| Cách | Mô tả | Được | Mất |
|---|---|---|---|
| 1 | Giữ các stage nạp sẵn, thêm 2–3 stage cho các mốc còn thiếu | Rủi ro thấp nhất, không động vào code nghiệp vụ | Không thấy kỳ diễn tiến; mốc nào cũng phải viết SQL seed riêng |
| **2 (đã chọn)** | **Đồng hồ demo có độ lệch, tua tới từng mốc và chạy bù job** | **Kỳ diễn ra thật, ngoại lệ thời gian tự xảy ra, ít SQL seed** | **Phải dọn mọi chỗ lấy giờ ngoài app, đụng nhiều module** |
| 3 | Viết lại toàn bộ dữ liệu thành một câu chuyện nối tiếp | Kể chuyện liền mạch | Tốn công nhất (khoảng 2.000 dòng SQL, 25 kịch bản) |

Người dùng chọn cách 2 (29/11/2026). Trong cách 2, phần giả giờ làm ở **tầng app**, không làm bằng libfaketime, vì database là managed (quyết định của tôi, xem §3).

## 5. Thiết kế

### 5.1 Đồng hồ demo (backend)
- `DemoClock extends Clock`: trả `Clock.systemUTC().instant()` cộng `offset`. Bean `Clock` trong `TimeConfig` trả về `DemoClock`. Khoảng 123 class đang nhận `Clock` sẽ tự theo, không phải sửa.
- Độ lệch lưu ở bảng mới `sys_demo_clock`. Bảng có một dòng duy nhất: `offset_seconds BIGINT`, `set_at`, `set_by`. Migration mới tạo bảng và chèn sẵn dòng với giá trị 0.
- Đọc độ lệch khi khởi động. Khi tua thì cập nhật trong bộ nhớ (`AtomicLong`) **sau khi** transaction ghi bảng đã commit.
- `DEMO_TOOLS=false` thì `DemoClock` luôn lệch 0 (A1). Khi khởi động, độ lệch còn sót trong bảng được đặt về 0, vì `app_now()` (V153) đọc bảng mỗi lần một cột thời gian lấy giá trị mặc định. Nhật ký hệ thống (`AuditLog`) và lịch sử chạy job ghi bằng giờ thật (sửa sau review, 30/11/2026).
- **Đồng hồ thật cho phiên đăng nhập** (A3): `SessionService`, `Tokens`, `BearerTokenFilter` và `DutyPresence` nhận một bean `Clock` riêng có qualifier `@RealClock` (`Clock.systemUTC()`). Builder cần rà các chỗ khác thuộc loại "giờ kỹ thuật" như giới hạn tần suất, OTP hay link file có hạn, rồi xếp từng chỗ vào một trong hai đồng hồ. Quy tắc: thứ gì người xem demo nhìn thấy như một mốc nghiệp vụ thì theo giờ demo; thứ gì bảo vệ bảo mật thì theo giờ thật.
- `ScheduledJobs` (lịch sử chạy job) ghi theo giờ demo, để Admin › System health khớp với những gì đang hiển thị.

### 5.2 Loại bỏ giờ của database khỏi nghiệp vụ (A2)
- SQL trong code nghiệp vụ không được dùng `now()`, `current_date`, `current_timestamp`, `localtimestamp`. Thay bằng tham số `:now` / `:today` lấy từ `Clock` (`today` = ngày theo `TimeConfig.CAMPUS_ZONE`). Ở `origin/main` có 12 file service dùng: `CheckOutFurnitureService`, `BlockStaffService`, `StaffActivityService`, `StaffShifts`, `StudentSignUp`, `WeekScheduleService`, `AdminBuildingService`, `AdminFurnitureService`, `InventoryDemoData`, `DemoResetService`, `TermDrafts`, `TermWizardService`. Builder grep lại vì danh sách có thể đổi, và rà cả repository (`repository/**`) cùng file SQL `db/demo/*.sql`.
- Ngoại lệ được phép: `updated_at = now()` chỉ dùng cho khóa lạc quan hoặc truy vết, không hiển thị như một mốc nghiệp vụ. Phải liệt kê các chỗ này trong test kiến trúc bên dưới.
- **Giá trị mặc định của cột.** Nhiều cột nghiệp vụ có `DEFAULT now()`: `bil_invoice.issued_at`, `bil_payment.received_at`, `req_*.submitted_at`, `asg_allocation.allocated_at`, `asg_run.started_at`, `ntf_announcement.shown_from`, `requested_at`, `uploaded_at`, `accepted_at`… Mọi câu `INSERT` vào các bảng này phải truyền giá trị từ `Clock`. Default của cột giữ nguyên, vì sửa migration cũ là cấm và đổi default cũng không cần thiết.
- **Chốt chặn:** viết một test kiến trúc (JUnit, đọc source) báo lỗi khi có chuỗi SQL trong `service/**` hoặc `repository/**` chứa các hàm giờ trên mà không nằm trong danh sách cho phép. Viết thêm một integration test đặt độ lệch +30 ngày, gọi các luồng tạo bản ghi chính (nộp đơn, phát hành hóa đơn, gửi yêu cầu, tạo thông báo), rồi kiểm tra cột thời gian của các bản ghi đó nằm trong khoảng giờ demo.
- Entity có `updatedAt = Instant.now()` (`TermEntity`, `UserEntity`…) là giờ kỹ thuật, giữ nguyên.

### 5.3 Tua tới mốc và chạy bù job (G2, G3)
**API** (chỉ Admin, quyền `CONFIGURE`, chỉ khi `DEMO_TOOLS=true`), đặt cạnh `DemoController`:
- `GET /api/admin/demo/clock` trả về `{ offsetSeconds, demoNow, realNow, milestones: [{ key, termCode, label, labelVi, at, passed }] }`.
- `POST /api/admin/demo/clock` nhận `{ to: "<milestone key>" | "+1h" | "+1d", confirm: "TUA" }` và trả về `{ demoNow, jobs: [{ job, processed, ok, error }] }`.

**Danh sách mốc** lấy từ các cột của `cfg_term` cho mọi kỳ có `status = 'PUBLISHED'` và chưa kết thúc, sắp theo thời gian:
`publish_at`, `requests_open_at` (M2), `requests_close_at` (M3), `decisions_due_at` (M4), `reconciliation_due_at` (M5), `fees_issue_at` (M6), `fees_due_at` (M7), `registration_opens_at`, `registration_closes_at`, `results_published_at`, `balance_due_at`, `check_in_start`, `check_in_end`, `stay_end`, `check_out_by`. Mốc kiểu ngày (`DATE`) quy về 00:00 giờ campus của ngày đó. Ngày cuối (`check_in_end`, `check_out_by`) quy về 23:59 của ngày đó. Builder đối chiếu với `TermTimelines` để dùng đúng giờ mà code nghiệp vụ coi là hạn.

**Tua tới mốc** = đặt giờ demo bằng mốc + 1 phút. Nếu mốc đã qua thì không cho tua (chỉ đi tới).

**Các bước trong một lần tua**, chạy trong một khóa advisory riêng để hai Admin không tua cùng lúc:
1. Ghi `sys_demo_clock`, ghi Audit Log (`DEMO_CLOCK_SET`, từ → tới).
2. Sau khi commit, cập nhật độ lệch trong bộ nhớ.
3. Chạy từng job **một lần** qua `ScheduledJobs.run` theo thứ tự nghiệp vụ, mỗi job trong transaction riêng. Job lỗi thì ghi vào kết quả rồi chạy tiếp các job sau.

**Thứ tự đề xuất** (builder đọc từng job để xác nhận phụ thuộc):
`asg.renewal` → `req.swap-expiry` → `app.expiry` (cả Round 2) → `asg.forfeit` → `asg.release` → `bil.overdue` (cả nợ điện nước) → `bil.payment-reminder` → `bil.meter-reminder` → `req.escalation` → `mnt.inspection` → `auth.schedule-reminder` → `bil.refund-account-retention`.

Không chạy: `auth.duty` và dọn phiên (theo giờ thật), `EmailOutboxDispatcher` (đã tự chạy mỗi 30 giây).

**Vì sao chạy một lần là đủ (A4):** các job hiện xử lý theo kiểu "mọi thứ đã tới hạn" (`expireOverdue`, `forfeitDue`, `releaseDue`, `openDue`/`closeDue`, `startDue`, `markOverdue`). Builder phải **xác minh từng job**: không job nào chỉ xét đúng hôm nay, và không job nào chỉ leo một bậc mỗi lần chạy. Nghi vấn cụ thể là `UtilityDebtService.evaluate` (cảnh báo 1 → cảnh báo cuối → chấm dứt) và `PaymentReminders` (nhắc theo ngày). Job nào vi phạm thì có hai cách: sửa job để xử lý dồn, hoặc lặp job theo từng ngày bị bỏ qua (tối đa 60 lần). Chọn cách nào thì ghi lại trong kế hoạch.

**Liên quan tới reset:** reset stage nào cũng đưa độ lệch về 0, trong cùng transaction của reset.

### 5.4 Web (A2, G4)
- Server trả header `X-Demo-Offset: <giây>` trên mọi response `/api/**` khi độ lệch khác 0. Web (Vercel) gọi API (Azure) khác origin, nên cấu hình CORS phải thêm header này vào `Access-Control-Expose-Headers`, nếu không trình duyệt sẽ không cho đọc.
- `web/src` có một module nhỏ, nạp đầu tiên trong `main.jsx`. Khi biết độ lệch khác 0, module thay `globalThis.Date` bằng một lớp con: `Date.now()` và `new Date()` không đối số trả giờ thật cộng độ lệch, mọi cách gọi khác giữ nguyên. Nhờ vậy 27 file đang dùng `new Date()` / `Date.now()` không phải sửa.
- Đọc độ lệch từ header ở mỗi response (lớp gọi API dùng chung). Trình duyệt khác đang mở sẽ theo kịp khi gọi API lần tới, hoặc khi focus lại cửa sổ.
- Thanh banner trên mọi layout (sinh viên, staff, manager, admin) khi độ lệch khác 0:

```
┌──────────────────────────────────────────────────────────────────────┐
│ ⏱ Giờ demo: Thứ 2, 14/12/2026 09:01 (+25 ngày so với giờ thật)        │
└──────────────────────────────────────────────────────────────────────┘
```

- Admin › System › Demo data có thêm mục "Đồng hồ demo":

```
Đồng hồ demo                          Giờ thật 29/11 20:10 · Giờ demo 29/11 20:10 (+0)
Kỳ SU27                                                     [+1 giờ] [+1 ngày]
  ✓ Công bố kỳ               20/11 08:00
  ✓ M2 Mở yêu cầu kỳ sau     24/11 08:00
  → M3 Đóng yêu cầu          05/12 17:00   [Tới mốc]
    M4 Hạn duyệt yêu cầu     12/12 17:00   [Tới mốc]
    …
Lần tua gần nhất: → M3 · app.expiry 3 · asg.forfeit 0 · bil.overdue 12 · …
```

- Hộp xác nhận ghi rõ: "Không lùi lại được. Muốn quay lại, hãy reset stage."

### 5.5 Mobile (Flutter)
- `mobile/lib` có 9 chỗ gọi `DateTime.now()`. Thêm hàm `serverNow()` trong `ui.dart`: trả giờ máy cộng độ lệch, độ lệch đọc từ header `X-Demo-Offset` ở lớp gọi API trong `common.dart`. Thay cả 9 chỗ bằng hàm này.
- Banner giờ demo hiện ở đầu màn Home.

### 5.6 Bảng ngoại lệ (G5)
- File `docs/demo/exceptions.md`. Nằm ngoài các thư mục được đồng bộ từ Drive (`Topic`, `SEP490_*`, `Diagrams`) nên robocopy không xóa mất.
- Lập bằng cách đọc mọi `ApiException.*("<CODE>", …)` và mọi `FieldErrors.check` có thông điệp trong `service/**`. Nhóm theo workflow: Đợt đăng ký và kỳ · Tài khoản · Đơn và cọc · Xếp phòng và Vòng 2 · Tiền phòng và nhận phòng muộn · Yêu cầu kỳ sau · Đối soát và phí kỳ sau · Nhận phòng và kiểm kê · Trả phòng và tiền đền · Điện nước và nợ · Sửa chữa và SLA · Kiểm tra phòng · Mã cửa · Ngày thăm thân · Staff và ca trực.
- Mỗi dòng gồm: mã · thông điệp (tiếng Việt như người dùng thấy) · loại (**nhập sai / sai quyền / thời gian-trạng thái**) · cách tái hiện (`stage X → tua tới mốc Y → tài khoản Z → thao tác`).
- Ngoại lệ loại thời gian-trạng thái mà không tài khoản nào ở stage nào tái hiện được thì thêm dòng vào `scenarios.csv` và dữ liệu demo tương ứng. Thêm ít nhất có thể: ưu tiên tái hiện bằng cách tua.
- Cuối file là **lộ trình demo trọn kỳ**: stage xuất phát, chuỗi mốc cần tua, và ở mỗi mốc cần mở màn hình nào bằng tài khoản nào.

## 6. Kiểm thử
- Unit: `DemoClock` (lệch 0 khi tắt tools; cộng đúng độ lệch; cập nhật sau commit).
- Test kiến trúc ở §5.2.
- Integration: (a) nạp stage A, tua tới M3, kiểm tra Awaiting extension chưa gia hạn bị đóng; (b) nạp stage B, tua tới M7, kiểm tra phí kỳ sau chưa trả bị hủy và giường được giải phóng; (c) tua tới sau `balance_due_at`, kiểm tra Allocation bị forfeit; (d) tua +30 ngày rồi kiểm tra phiên đăng nhập vẫn còn hạn; (e) `DEMO_TOOLS=false` thì `GET/POST /clock` trả lỗi và giờ không lệch. `DemoResetIT` vẫn phải pass, kèm kiểm tra reset đưa độ lệch về 0.
- Web: `npm run build`, kèm một test nhỏ cho module thay `Date` (không đối số thì lệch; có đối số thì giữ nguyên).
- Thử tay trên local: tua A → M3 → M4 → M5 → M6 → M7 → hạn tiền phòng → nhận phòng → hết kỳ, mở màn của sinh viên, manager và staff ở từng mốc.

## 7. Rủi ro
- Tua trên production làm email và push của các sự kiện bị tua phát ra cùng lúc. Email đi về Gmail nhóm, nhưng push tới thiết bị thật của người dùng demo. Chấp nhận được, vì đó cũng là thứ cần cho người xem thấy.
- Tua áp dụng cho mọi người đang dùng server. Người dùng xác nhận (29/11/2026) là trong giai đoạn demo chỉ có nhóm dùng server production, nên tua thẳng trên production, không dựng server demo riêng.
- Tua đi xa rồi muốn quay lại thì chỉ có cách reset stage, và dữ liệu đã thao tác tay sẽ mất.

## 8. Để builder quyết
- Tên bảng, tên class, cách tiêm `@RealClock`.
- Cách lớp con `Date` xử lý `Date.parse` / `Date.UTC` (phải giữ nguyên).
- Gom các mốc trùng giờ của hai kỳ thành một nút, hay hiện riêng.
- Thứ tự cuối cùng của các job, sau khi đọc phụ thuộc.

## 9. Quyết định tôi tự đặt (người dùng kiểm tra lại)
- Chỉ đi tới, không lùi. Reset stage thì độ lệch về 0.
- Phiên đăng nhập và các thứ bảo mật chạy theo giờ thật.
- Chỉ Admin được tua, và phải gõ `TUA` để xác nhận.
- Tua tới mốc = mốc + 1 phút.
- Có mobile trong phạm vi (9 chỗ gọi `DateTime.now()`).
- Bảng ngoại lệ đặt ở `docs/demo/exceptions.md`. Các stage A–E giữ nguyên, chỉ bổ sung dòng mới.

## 10. Câu hỏi đã trả lời
- Ngoài nhóm còn ai dùng server production trong giai đoạn demo không? **Không, chỉ có nhóm** (người dùng, 29/11/2026). Đồng hồ demo chạy thẳng trên server production đang bật `DEMO_TOOLS=true`.
