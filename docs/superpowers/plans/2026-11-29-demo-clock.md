# Đồng hồ demo — kế hoạch triển khai

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Admin tua được giờ hệ thống tới từng mốc của kỳ trên server demo; job chạy bù; web, mobile và database cùng theo một giờ demo; kèm bảng ngoại lệ của từng workflow.

**Architecture:** Bean `Clock` thành `DemoClock` = giờ thật + độ lệch (bảng `sys_demo_clock`, giữ trong bộ nhớ). Phiên đăng nhập và các thứ bảo mật dùng bean `@RealClock`. Giờ nghiệp vụ không bao giờ lấy từ database: các cột nghiệp vụ bỏ `DEFAULT now()` để mọi `INSERT` buộc phải truyền giờ từ app. `DemoClockService` tính các mốc từ `cfg_term`, tua, rồi chạy mọi `CatchUpJob` một lượt. Response gửi `X-Demo-Offset`; web thay `Date`, mobile dùng `serverNow()`.

**Tech Stack:** Spring Boot (Java), JdbcClient, Flyway, PostgreSQL (Testcontainers trong IT); React + Vite (`node --test`); Flutter (`flutter test`).

**Spec:** `docs/superpowers/specs/2026-11-29-demo-clock-design.md`

## Global Constraints

- Tắt `campusstay.demo.tools` (`DEMO_TOOLS=false`) thì độ lệch luôn là 0, không đọc bảng, `GET/POST /admin/demo/clock` trả 409 `DEMO_TOOLS_OFF` (như `DemoResetService`).
- Chỉ tua tới, không lùi. Tua tới mốc = mốc + 1 phút. Xác nhận bằng chuỗi `TUA`.
- Chỉ quyền `Permission.CONFIGURE` (Admin).
- Reset stage nào cũng đưa độ lệch về 0, trong cùng transaction.
- Không sửa migration đã áp dụng; migration mới bắt đầu từ `V152__`.
- Mốc kiểu `DATE`: ngày đầu = 00:00 giờ campus (`TimeConfig.CAMPUS_ZONE`), ngày cuối (`check_in_end`, `check_out_by`) = 23:59.
- Kiểm tra trước khi push: `mvn -o verify` trong `backend/` (Docker phải chạy), `npm run build` và `npm test` trong `web/`, `flutter test` trong `mobile/`.
- Commit trên `feat/demo-clock`, định dạng `feat(plt): …` / `feat(web): …` / `feat(mobile): …` / `docs: …`, có trailer Co-Authored-By. Push `main` theo quy tắc của `CLAUDE.md`, chỉ sau Task 8.

## Review Focus

1. Tua khi có job theo lịch đang chạy cùng lúc: `ScheduledJobs` đã khóa theo tên job, nên lần chạy bù phải đi qua `ScheduledJobs.run`, không gọi thẳng phần thân job. Test ở Task 3: `catchUpGoesThroughJobLocks`.
2. Hai Admin bấm tua cùng lúc: khóa advisory `demo-clock`, lần thứ hai phải chờ rồi đọc lại giờ, không tua chồng hai lần. Test ở Task 3: `concurrentJumpsDoNotStack`.
3. Server khởi động lại khi đang lệch: độ lệch phải đọc lại từ bảng. Test ở Task 1: `offsetSurvivesRestart`.
4. Web đang mở trước khi tua: lần gọi API kế tiếp thấy header mới thì đổi độ lệch; về 0 thì trả lại `Date` gốc. Test ở Task 5: `dropsPatchWhenOffsetZero`.
5. Tua qua nhiều bậc nợ điện nước trong một lần: cảnh báo 1 → cảnh báo cuối → chấm dứt phải tới đúng bậc cuối. Test ở Task 4: `debtReachesTerminationInOneCatchUp`.

---

### Task 1: `DemoClock`, bảng độ lệch, `@RealClock`

**Files:**
- Create: `backend/src/main/resources/db/migration/V152__sys_demo_clock.sql`
- Create: `backend/src/main/java/vn/fpt/campusstay/config/DemoClock.java`
- Create: `backend/src/main/java/vn/fpt/campusstay/config/RealClock.java` (qualifier annotation)
- Modify: `backend/src/main/java/vn/fpt/campusstay/config/TimeConfig.java`
- Modify (nhận `@RealClock Clock`): `service/auth/SessionService.java`, `SignInService.java`, `AuthRateLimiter.java`, `PasswordService.java`, `DutyPresence.java`, `common/file/FileLinks.java`
- Test: `backend/src/test/java/vn/fpt/campusstay/config/DemoClockTest.java`, `backend/src/test/java/vn/fpt/campusstay/DemoClockIT.java`

**Interfaces:**
- Produces: `DemoClock extends Clock` với `Duration offset()`, `void apply(Duration offset)` (chỉ đổi bộ nhớ), `boolean enabled()`. Bean `Clock` (mặc định, `@Primary`) là `DemoClock`; bean `@RealClock Clock` là `Clock.systemUTC()`.
- Bảng `sys_demo_clock(id SMALLINT PRIMARY KEY CHECK (id = 1), offset_seconds BIGINT NOT NULL DEFAULT 0, set_at TIMESTAMPTZ, set_by VARCHAR(120))`, migration chèn sẵn dòng `(1, 0)`.

- [ ] **Step 1: Viết test unit thất bại** — `DemoClockTest`: `offsetIsZeroWhenToolsOff` (tạo với `enabled=false`, `apply(Duration.ofDays(5))` → `instant()` cách `Instant.now()` dưới 1 giây); `addsOffsetWhenOn` (`apply(Duration.ofDays(25))` → `Duration.between(Instant.now(), clock.instant())` nằm trong 25 ngày ± 1 giây); `zoneIsUtc` (`getZone()` = `ZoneOffset.UTC`).
- [ ] **Step 2: Chạy, xác nhận thất bại** — `mvn -o -q test -Dtest=DemoClockTest` → FAIL, chưa có class.
- [ ] **Step 3: Viết migration và `DemoClock`** — độ lệch giữ trong `AtomicLong`; khi khởi động thì đọc bảng nếu `enabled` (`@PostConstruct`, chịu được bảng trống); `withZone` trả về chính nó nếu đúng zone. `TimeConfig` tạo bean `DemoClock` từ `campusstay.demo.tools` và bean `@RealClock`.
- [ ] **Step 4: Chuyển 6 class bảo mật sang `@RealClock`** — tham số constructor `@RealClock Clock clock`.
- [ ] **Step 5: Viết IT thất bại** — `DemoClockIT` (`@TestPropertySource(properties = "campusstay.demo.tools=true")`, theo mẫu `DemoResetIT`): `sessionSurvivesThirtyDayOffset` (đăng nhập ADMIN, `demoClock.apply(Duration.ofDays(30))`, `GET /auth/me` với token cũ → 200); `offsetSurvivesRestart` (ghi `offset_seconds = 86400` vào bảng, gọi hàm đọc lúc khởi động → `offset()` = 1 ngày). Cuối mỗi test gọi `apply(Duration.ZERO)` và đặt bảng về 0.
- [ ] **Step 6: Chạy hết** — `mvn -o -q test -Dtest='DemoClockTest,DemoClockIT'` → PASS; `mvn -o verify` → PASS.
- [ ] **Step 7: Commit** — `feat(plt): demo clock with an offset; sessions and security keep real time`.

### Task 2: Giờ nghiệp vụ không lấy từ database

**Files:**
- Create: `backend/src/main/resources/db/migration/V153__business_time_from_app.sql`
- Modify: mọi `INSERT` bị lỗi sau khi bỏ default (tìm bằng `mvn -o verify`, rồi grep), cùng `service/setting/DemoResetService.java:195` (`current_date`) và `resources/db/demo/mnt.sql:106` (`now()` → `{{now}}`)
- Create: `backend/src/test/java/vn/fpt/campusstay/BusinessTimeTest.java`

**Interfaces:**
- Consumes: bean `Clock` (Task 1).
- Produces: quy ước cho mọi task sau — SQL nghiệp vụ nhận `:now` (`Timestamp.from(Instant.now(clock))`) và `:today` (`LocalDate.now(clock.withZone(TimeConfig.CAMPUS_ZONE))`).

- [ ] **Step 1: Viết test kiến trúc thất bại** — `BusinessTimeTest.noDatabaseTimeInBusinessSql`: đọc mọi `.java` dưới `service/`, `repository/`, `common/` (theo mẫu `LayeringTest`) và mọi `db/demo/*.sql`; báo lỗi các dòng khớp `(?i)\bnow\(\)|current_date|current_timestamp|localtimestamp`, trừ dòng chứa `updated_at = now()` và trừ chữ `now()` gọi hàm Java (dòng không nằm trong text block SQL: chỉ xét các dòng nằm giữa hai dấu `"""`). Danh sách lỗi mong đợi lúc này: `DemoResetService.java` và `demo/mnt.sql`.
- [ ] **Step 2: Chạy, xác nhận thất bại** — `mvn -o -q test -Dtest=BusinessTimeTest` → FAIL, liệt kê đúng 2 chỗ trên.
- [ ] **Step 3: Sửa 2 chỗ đó** — truyền `:today` từ `clock`; `mnt.sql` dùng `{{now}}`.
- [ ] **Step 4: Viết migration bỏ default** — `ALTER TABLE … ALTER COLUMN … DROP DEFAULT` cho các cột nghiệp vụ: `app_application_event.at`, `app_roommate_check.at`, `asg_allocation.allocated_at`, `asg_check_out.requested_at`, `asg_furniture_report.reported_at`, `asg_run.started_at`, `auth_consent.accepted_at`, `auth_erasure_request.requested_at`, `auth_student_import.uploaded_at`, `bil_bank_transaction.received_at`, `bil_invoice.issued_at`, `cfg_block_settings.edited_at`, `cfg_term_request_event.at`, `inv_room_class_term.set_at`, `mnt_request.reported_at`, `mnt_request_event.at`, `ntf_announcement.shown_from`, `ntf_email_outbox.not_before`, `req_escalation.opened_at`, `req_escalation_event.at`, `req_room_change.submitted_at`. Trước khi viết, đối chiếu danh sách với `SELECT table_name, column_name FROM information_schema.columns WHERE column_default LIKE 'now()%' AND column_name NOT IN ('created_at','updated_at')` trên database local, rồi thêm các cột nghiệp vụ còn sót. Giữ default cho `auth_session.last_used_at`, `ntf_device.last_seen_at`, `auth_student.synced_at`, `shared_audit_log.at`, `ntf_announcement_read.read_at`.
- [ ] **Step 5: Chạy `mvn -o verify`** — mỗi `INSERT` bỏ sót cột sẽ lỗi `null value in column … violates not-null`. Sửa từng chỗ bằng `:now` từ `clock`. Sau đó grep `INSERT INTO <bảng>` cho từng bảng trên (cả `db/demo/*.sql`) để bắt những đường code test không đi qua; với script demo thì dùng `{{now}}`.
- [ ] **Step 6: Thêm IT** — trong `DemoClockIT`: `recordsTakeDemoTime` — `apply(Duration.ofDays(30))`, sinh viên nộp đơn qua `ApplyFlow.apply(...)`, rồi kiểm tra `app_application_event.at` và `bil_invoice.issued_at` của đơn đó nằm trong khoảng 30 ngày ± 5 phút so với giờ thật.
- [ ] **Step 7: Chạy hết** — `mvn -o verify` → PASS.
- [ ] **Step 8: Thử reset trên local** — chạy API local với base seed (`db/seed`), reset lần lượt stage 0, A, B, C, D, E ở Admin › Demo data: stage nào cũng thành công. Bước này cần làm vì `DemoResetIT` không nạp stage trong CI.
- [ ] **Step 9: Commit** — `fix(plt): business timestamps come from the app clock, not the database`.

### Task 3: Tua tới mốc và chạy bù job (API)

**Files:**
- Create: `backend/src/main/java/vn/fpt/campusstay/common/job/CatchUpJob.java`
- Modify (implement `CatchUpJob`): `ApplicationExpiryJob`, `RenewalJobs`, `ResidenceJobs` (2 job: `asg.forfeit`, `asg.release`), `OverdueJob`, `PaymentReminderJob`, `MeterReminderJob`, `EscalationJob`, `SwapExpiryJob`, `InspectionJob`, `WeekScheduleService`, `RefundAccountRetention`
- Create: `backend/src/main/java/vn/fpt/campusstay/service/setting/DemoClockService.java`
- Create: `backend/src/main/java/vn/fpt/campusstay/common/DemoOffsetHeaderFilter.java`
- Modify: `controller/setting/DemoController.java`, `service/setting/DemoResetService.java` (đặt độ lệch về 0), `security/SecurityConfig.java:121` (expose `X-Demo-Offset`)
- Test: `backend/src/test/java/vn/fpt/campusstay/DemoClockIT.java`

**Interfaces:**
- Consumes: `DemoClock` (Task 1), `ScheduledJobs.run(String job, Runnable work)`.
- Produces:
  - `interface CatchUpJob { String name(); int order(); int runOnce(); }`. `runOnce` gọi `ScheduledJobs.run(name(), …)` và trả về số bản ghi đã xử lý. Mỗi `@Scheduled` hiện có gọi lại `runOnce()`. `order`: `asg.renewal` 10, `req.swap-expiry` 20, `app.expiry` 30, `asg.forfeit` 40, `asg.release` 50, `bil.overdue` 60, `bil.payment-reminder` 70, `bil.meter-reminder` 80, `req.escalation` 90, `mnt.inspection` 100, `auth.schedule-reminder` 110, `bil.refund-account-retention` 120.
  - `DemoClockService.Status status()` → `record Status(long offsetSeconds, Instant demoNow, Instant realNow, List<Milestone> milestones, LastJump last)`; `record Milestone(String key, String termCode, String label, String labelVi, Instant at, boolean passed)` — `key` = `<termId>:<column>` (vd `42:fees_due_at`).
  - `DemoClockService.Jump jump(String to, String confirm)` → `record Jump(Instant demoNow, List<JobResult> jobs)`; `record JobResult(String job, int processed, boolean ok, String error)`. `to` là key của mốc, `+1h` hoặc `+1d`.
  - `void resetOffset()` (gọi trong `DemoResetService.reset`).
  - API: `GET /admin/demo/clock` → `Status`; `POST /admin/demo/clock` với body `{to, confirm}` → `Jump`.
  - Mã lỗi: `DEMO_TOOLS_OFF` (409); `FieldErrors` `to` "Chọn một mốc chưa qua." / "Choose a milestone that has not passed.", `confirm` "Gõ TUA để xác nhận." / "Type TUA to confirm.".
  - Audit Log: action `DEMO_CLOCK_SET`, tone `WARNING`, change `{from, to, target}`.

- [ ] **Step 1: Viết IT thất bại** trong `DemoClockIT`:
  - `onlyAdminAndOnlyWithTools` — MANAGER_A → 403; ADMIN → 200, `$.offsetSeconds` = 0.
  - `toolsOffRefuses` — lớp lồng `@TestPropertySource(properties = "campusstay.demo.tools=false")`, `GET` → 409 `DEMO_TOOLS_OFF`.
  - `listsMilestonesOfPublishedTerms` — kỳ trong test seed có `fees_due_at` → có `Milestone` với key kết thúc bằng `:fees_due_at`, `labelVi` = "M7 Hạn phí kỳ sau".
  - `refusesPastMilestoneAndMissingConfirm` — `to` là mốc đã qua → 400, lỗi ở trường `to`; không có `confirm` → 400, lỗi ở trường `confirm`.
  - `jumpExpiresUnpaidApplication` — tạo đơn chưa cọc (`ApplyFlow`), đặt `deposit_due_at = :real + 1 hour`, `POST {to:"+1d", confirm:"TUA"}` → trạng thái `Expired`, kết quả có `{job:"app.expiry", processed:1, ok:true}`, header `X-Demo-Offset: 86400`.
  - `catchUpGoesThroughJobLocks` — sau khi tua, `sys_job_run` có một dòng cho mỗi job trong 12 tên trên.
  - `concurrentJumpsDoNotStack` — hai luồng cùng `POST {to:"+1h"}` → độ lệch cuối là 2 giờ (tuần tự), không phải 1 giờ (mất một lần) hay báo lỗi.
  - `resetPutsClockBack` — tua +1d, gọi `demoResetService.resetOffset()` (hàm mà reset gọi) → `offset()` = 0, bảng = 0.
  - `@AfterEach`: độ lệch về 0.
- [ ] **Step 2: Chạy, xác nhận thất bại** — `mvn -o -q test -Dtest=DemoClockIT` → FAIL (404 / chưa có class).
- [ ] **Step 3: Viết `CatchUpJob` và chuyển 11 class job** — bỏ phần thân trong `@Scheduled`, cho gọi `runOnce()`.
- [ ] **Step 4: Viết `DemoClockService`** — mốc lấy từ `cfg_term` có `status = 'PUBLISHED'` và `check_out_by >= :today`, đủ các cột của spec §5.3 (bỏ cột null), sắp theo `at`. Nhãn tiếng Việt theo spec (vd `requests_open_at` "M2 Mở yêu cầu kỳ sau", `requests_close_at` "M3 Đóng yêu cầu", `decisions_due_at` "M4 Hạn duyệt yêu cầu", `reconciliation_due_at` "M5 Hạn đối soát", `fees_issue_at` "M6 Phát hành phí kỳ sau", `fees_due_at` "M7 Hạn phí kỳ sau", `balance_due_at` "Hạn tiền phòng còn lại", `check_in_start` "Mở nhận phòng", `check_in_end` "Hết hạn nhận phòng", `stay_end` "Hết kỳ ở", `check_out_by` "Hạn trả phòng"). Builder đối chiếu `TermTimelines` để giờ của mốc trùng với giờ mà code nghiệp vụ coi là hạn. `jump`: lấy khóa `pg_advisory_xact_lock(hashtext('campusstay.demo-clock'))`, đọc lại độ lệch, kiểm tra, ghi bảng và Audit Log, rồi sau commit (`TransactionSynchronization.afterCommit`) gọi `DemoClock.apply` và chạy mọi `CatchUpJob` theo `order`, mỗi job bắt lỗi riêng.
- [ ] **Step 5: Viết `DemoOffsetHeaderFilter`, sửa controller, reset và CORS** — filter chỉ gắn header khi `offset ≠ 0`.
- [ ] **Step 6: Chạy hết** — `mvn -o -q test -Dtest='DemoClockIT,DemoResetIT'` → PASS; `mvn -o verify` → PASS.
- [ ] **Step 7: Commit** — `feat(plt): jump the demo clock to a Term milestone and catch the jobs up`.

### Task 4: Job xử lý dồn được khi tua xa

**Files:**
- Modify (nếu test chỉ ra lỗi): `service/billing/UtilityDebtService.java`, `service/billing/PaymentReminders.java`, cùng các job khác mà test chỉ ra
- Test: `backend/src/test/java/vn/fpt/campusstay/CatchUpIT.java`

**Interfaces:**
- Consumes: `CatchUpJob` và `DemoClockService.jump` (Task 3).

- [ ] **Step 1: Đọc từng job trong 12 job**, ghi vào đầu `CatchUpIT` một dòng Javadoc cho mỗi job: job đó xử lý "mọi thứ đã tới hạn" hay chỉ xét "hôm nay / một bậc mỗi lần".
- [ ] **Step 2: Viết test thất bại** cho mỗi job thuộc loại thứ hai. Ít nhất có hai test:
  - `debtReachesTerminationInOneCatchUp` — hóa đơn điện nước quá hạn đủ lâu để vượt mọi ngưỡng cảnh báo (lấy ngưỡng từ `cfg_parameter`), tua một lần `+Nd` → có thông báo chấm dứt.
  - `remindersFireOnceAfterLongJump` — tua +20d → mỗi hóa đơn nhận đúng một lời nhắc của mốc gần nhất, không phải 20 lời nhắc.
- [ ] **Step 3: Chạy, xác nhận thất bại** — `mvn -o -q test -Dtest=CatchUpIT`.
- [ ] **Step 4: Sửa** — ưu tiên cho job tự xử lý dồn (vòng lặp tới khi không còn bậc nào leo được). Nếu không sửa được, `DemoClockService` chạy job đó theo từng ngày bị bỏ qua (tối đa 60 lần). Cách nào được chọn thì ghi trong Javadoc của job.
- [ ] **Step 5: Chạy hết** — `mvn -o verify` → PASS.
- [ ] **Step 6: Commit** — `fix(bil): jobs catch up across days skipped by the demo clock`.

### Task 5: Web — giờ trình duyệt theo server

**Files:**
- Create: `web/src/lib/demoTime.js`, `web/src/lib/demoTime.test.js`
- Modify: `web/src/api/client.js` (đọc header sau mỗi `fetch`), `web/src/main.jsx` (import `./lib/demoTime.js` đầu tiên)

**Interfaces:**
- Produces: `setDemoOffset(seconds: number): void` (0 thì trả lại `Date` gốc), `demoOffset(): number`, `subscribeDemoOffset(fn): () => void`.

- [ ] **Step 1: Viết test thất bại** — `demoTime.test.js` (`node:test`): `patchesNoArgDate` (`setDemoOffset(86400)` → `Date.now() - realNow` ≈ 86.400.000 ± 1000; `new Date().getTime()` cũng vậy); `keepsExplicitDates` (`new Date('2026-12-01T00:00:00Z').toISOString()` không đổi, `Date.UTC(2026,0,1)` và `Date.parse(...)` không đổi, `new Date(0).getTime()` = 0); `dropsPatchWhenOffsetZero` (`setDemoOffset(0)` → `globalThis.Date` là `Date` gốc); `instanceofStillWorks` (`new Date() instanceof Date`).
- [ ] **Step 2: Chạy, xác nhận thất bại** — `npm test` → FAIL.
- [ ] **Step 3: Viết `demoTime.js`** — lớp con của `Date` gốc: constructor không đối số dùng `RealDate.now() + offset`, `static now()` tương tự; giữ nguyên `parse`, `UTC`.
- [ ] **Step 4: `client.js`** — sau mỗi response (cả lỗi): `setDemoOffset(Number(res.headers.get('X-Demo-Offset') ?? 0))`.
- [ ] **Step 5: Chạy** — `npm test` và `npm run build` → PASS.
- [ ] **Step 6: Commit** — `feat(web): the browser follows the demo clock`.

### Task 6: Web — banner và mục "Đồng hồ demo"

**Files:**
- Create: `web/src/components/layout/DemoClockBanner.jsx`
- Modify: `web/src/components/layout/BackOfficeLayout.jsx`, `web/src/components/layout/StudentLayout.jsx`, `web/src/pages/admin/DemoData.jsx`, `web/src/api/endpoints.js`, các file dịch trong `web/src/i18n`

**Interfaces:**
- Consumes: `demoOffset()`, `subscribeDemoOffset` (Task 5); `GET/POST /admin/demo/clock` (Task 3).

- [ ] **Step 1: Banner** — hiện khi `demoOffset() ≠ 0`, nội dung theo spec §5.4: "⏱ Giờ demo: Thứ 2, 14/12/2026 09:01 (+25 ngày so với giờ thật)". Bản tiếng Anh: "Demo time: Mon 14/12/2026 09:01 (+25 days ahead of real time)". Hiện ở đầu cả hai layout.
- [ ] **Step 2: Mục "Đồng hồ demo" ở `DemoData.jsx`** — bố cục theo spec §5.4: giờ thật, giờ demo, danh sách mốc theo kỳ (✓ cho mốc đã qua, → cho mốc kế tiếp), nút "Tới mốc" ở mốc chưa qua, nút "+1 giờ" và "+1 ngày". Hộp xác nhận ghi "Không lùi lại được. Muốn quay lại, hãy reset stage." và yêu cầu gõ `TUA`. Kết quả lần tua hiện số bản ghi của từng job; job lỗi tô đỏ. Sau khi tua, tải lại danh sách mốc.
- [ ] **Step 3: Kiểm tra trên trình duyệt** (local, `DEMO_TOOLS=true`): tua +1 ngày → banner hiện ở cả trang admin và trang sinh viên; đếm ngược đăng ký trên trang chủ sinh viên giảm đúng 1 ngày; reset stage A → banner tắt.
- [ ] **Step 4: Chạy** — `npm test` và `npm run build` → PASS.
- [ ] **Step 5: Commit** — `feat(web): demo clock banner and milestone jumps on Demo data`.

### Task 7: Mobile — `serverNow()`

**Files:**
- Modify: `mobile/lib/api.dart` (đọc header trong `_send`, quanh dòng 144–160), `mobile/lib/ui.dart` (thêm `serverNow()`), 9 chỗ gọi `DateTime.now()`: `common.dart:238`, `screens/account.dart:239`, `screens/checkout.dart:181`, `screens/home.dart:245`, `screens/notifications.dart:14`, `screens/payments.dart:910`, `screens/payments.dart:1335`, `screens/registration.dart:1066`, `screens/room.dart:1675`, cùng `ui.dart:266` và `ui.dart:284` (giá trị mặc định). Giữ `room.dart:35` (`allocationAt` là giờ lưu cục bộ, không phải mốc nghiệp vụ).
- Modify: `mobile/lib/screens/home.dart` (banner)
- Test: `mobile/test/server_now_test.dart`

**Interfaces:**
- Produces: `DateTime serverNow()`, `void setDemoOffset(int seconds)` trong `ui.dart`.

- [ ] **Step 1: Viết test thất bại** — `serverNowFollowsOffset` (`setDemoOffset(86400)` → `serverNow().difference(DateTime.now())` ≈ 1 ngày ± 1 giây); `zeroOffsetIsDeviceTime`.
- [ ] **Step 2: Chạy, xác nhận thất bại** — `flutter test test/server_now_test.dart` → FAIL.
- [ ] **Step 3: Viết hàm và thay các chỗ gọi**, đọc `X-Demo-Offset` trong `api.dart`, thêm banner ở Home khi độ lệch khác 0 (cùng nội dung với web).
- [ ] **Step 4: Chạy** — `flutter test` → PASS; `flutter analyze` → không có lỗi mới.
- [ ] **Step 5: Commit** — `feat(mobile): the app follows the demo clock`.

### Task 8: Bảng ngoại lệ và lộ trình demo trọn kỳ

**Files:**
- Create: `docs/demo/exceptions.md`
- Modify (chỉ khi cần): `backend/src/main/resources/db/demo/scenarios.csv` và script demo tương ứng; `backend/src/test/java/vn/fpt/campusstay/DemoResetIT.java` (số kịch bản `hasSize(25)`)

**Interfaces:**
- Consumes: các mốc của Task 3 (tên mốc dùng đúng `labelVi`).

- [ ] **Step 1: Lấy danh sách mã** — `grep -rhoE 'ApiException\.[a-zA-Z]+\("[A-Z_]+"' backend/src/main/java | sort -u`, cùng các `FieldErrors.check` có thông điệp. Ghi vào đầu file tổng số mã đếm được.
- [ ] **Step 2: Viết bảng** theo spec §5.6. Mỗi workflow một bảng, cột `Mã | Thông điệp (vi) | Loại | Cách tái hiện`. Loại là một trong: `nhập sai`, `sai quyền`, `thời gian-trạng thái`. Cách tái hiện viết dạng `stage X → tới mốc "<labelVi>" → <tài khoản> → <thao tác>`.
- [ ] **Step 3: Kiểm tra độ phủ** — đếm số mã trong bảng = số mã ở Step 1 (ghi cả hai số ở đầu file). Mã nào còn chưa có cách tái hiện thì ghi "chưa tái hiện được" và gom vào cuối file.
- [ ] **Step 4: Thêm dữ liệu cho mã loại thời gian-trạng thái còn thiếu** — chỉ khi tua không tạo ra được: thêm dòng `scenarios.csv`, script demo, rồi sửa `hasSize` trong `DemoResetIT`.
- [ ] **Step 5: Viết lộ trình demo trọn kỳ** ở cuối file: stage xuất phát, chuỗi mốc cần tua, và ở mỗi mốc là tài khoản cùng màn hình cần mở. Chạy thử toàn bộ lộ trình trên local; bước nào kết quả khác bảng thì sửa bảng, hoặc ghi lỗi vào cuối file.
- [ ] **Step 6: Chạy** — `mvn -o verify` → PASS (nếu đã sửa backend).
- [ ] **Step 7: Commit** — `docs: exception catalogue and a full-Term demo route`.
- [ ] **Step 8: Ship theo `CLAUDE.md`** — fast-forward `main`, push. Theo dõi GitHub Actions (`deploy` thành công), Vercel production (Ready), `GET /api/actuator/health` = UP. Trên production: Admin › Demo data hiện mục Đồng hồ demo với độ lệch +0.
