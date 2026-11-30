# Trang Demo data mới và đồng hồ trên header — kế hoạch triển khai

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Đồng hồ hệ thống trên header của mọi vai trò (web và app). Trang Demo data gồm timeline, lộ trình kèm bằng chứng, nhật ký tua, và tua chạy nền có tiến độ.

**Architecture:**
- Backend gửi `X-Demo-Offset` (cả giá trị `0`) khi bật công cụ demo.
- Lần tua chạy trên một executor riêng, ghi tiến độ và kết quả vào `sys_demo_jump`.
- `GET /admin/demo/clock` trả thêm `running`, `jumps`, `timeline`, `route` (lộ trình đọc từ `db/demo/route.csv`).
- Web và app hiện chip đồng hồ khi thấy header. Trang Demo data tự hỏi lại trạng thái mỗi giây trong lúc tua.

**Tech Stack:** Spring Boot, JdbcClient, Flyway, Testcontainers; React + Vite (`node --test`); Flutter.

**Spec:** `docs/superpowers/specs/2026-11-30-demo-page-redesign-design.md`

## Global Constraints

- Tắt `campusstay.demo.tools` thì không gửi header, không hiện đồng hồ, `/admin/demo/clock` trả `409 DEMO_TOOLS_OFF`.
- Lần tua thứ hai khi đang có lần tua `RUNNING`: `409 DEMO_JUMP_RUNNING`, thông điệp "A jump is running. Wait for it to end, then try again." (vi: "Đang tua, chờ xong rồi thử lại.").
- `POST /admin/demo/clock` hợp lệ trả `202 { "jumpId": "<id>" }`.
- Đặt lại stage xóa `sys_demo_jump`. Khi khởi động, các dòng `RUNNING` đổi thành `FAILED`.
- Migration mới: `V154__sys_demo_jump.sql`.
- Chữ trên trang Demo data tối thiểu 14px, tương phản đạt AA; dùng token của `DESIGN.md` (`primary`, `warning-*`).
- Chuỗi hiển thị mới có tiếng Việt: backend trong `messages_vi.txt`, web trong `vi-office.js` (trang Admin) hoặc `vi.js` (chip, dùng chung), qua `npm run i18n:check`.
- Kiểm tra: `mvn -o verify`, `npm test`, `npm run i18n:check`, `npm run build`, `flutter test`, `flutter analyze`. Commit trên `feat/demo-page-redesign`, có trailer Co-Authored-By. Không push `main`; mở PR ở cuối.

## Review Focus

1. Máy chủ khởi động lại giữa một lần tua: lần tua thành `FAILED`, tua mới được phép. Test ở Task 2: `restartMarksRunningJumpFailed`.
2. Admin rời trang rồi quay lại giữa lúc tua: trang phải tiếp tục hiện tiến độ (đọc `running` từ `GET`, không giữ trạng thái cục bộ). Kiểm tra bằng trình duyệt ở Task 6.
3. Tua bằng +1 giờ hoặc +1 ngày, đi qua một mốc của lộ trình: bước đó vẫn nhận bằng chứng (lần tua đầu tiên đi qua mốc). Test ở Task 3: `evidenceFromAJumpPassingTheMilestone`.
4. Chưa nạp stage nào (stage 0): `timeline` rỗng, các bước mốc hiện "Load stage A first", trang không lỗi. Test ở Task 3: `routeWithoutTerms`.
5. Nhiều mốc gần nhau trên timeline: nhãn không chồng lên nhau. Test ở Task 5: `placeMilestones keeps a minimum gap`.

---

### Task 1: Header luôn có khi bật công cụ; bảng nhật ký tua

**Files:**
- Create: `backend/src/main/resources/db/migration/V154__sys_demo_jump.sql`
- Modify: `backend/src/main/java/vn/fpt/campusstay/common/DemoOffsetHeaderFilter.java`, `service/setting/DemoClockLoader.java` (đổi `RUNNING` thành `FAILED` khi sẵn sàng), `service/setting/DemoResetService.java` (`DELETE FROM sys_demo_jump` trong reset)
- Test: `backend/src/test/java/vn/fpt/campusstay/DemoClockIT.java`, `DemoClockOffIT.java`

**Interfaces:**
- Produces: bảng `sys_demo_jump(id BIGSERIAL PK, target VARCHAR(80), label_vi VARCHAR(200), label_en VARCHAR(200), from_at TIMESTAMPTZ, to_at TIMESTAMPTZ, status VARCHAR(8) CHECK IN ('RUNNING','DONE','FAILED'), stops_total INT, stops_done INT, current_job VARCHAR(60), results JSONB NOT NULL DEFAULT '[]', started_at TIMESTAMPTZ NOT NULL, finished_at TIMESTAMPTZ, started_by VARCHAR(120))`. Thêm index duy nhất một phần `WHERE status = 'RUNNING'` để chặn hai lần tua chạy cùng lúc ở tầng DB. `started_at` và `finished_at` do app ghi bằng giờ thật, không có default.

- [ ] **Step 1: Test thất bại.**
  - `DemoClockIT.headerAtRealTime`: chưa tua, `GET /admin/demo/clock` có header `X-Demo-Offset: 0`.
  - `DemoClockIT.resetClearsJumpLog`: chèn một dòng `DONE`, gọi `demoResetService` qua đường reset (`resetOffset()` không đủ, phải gọi phần xóa của reset; tách `DemoResetService.clearJumpLog()` package-private và gọi nó trong `reset`) → bảng rỗng.
  - `DemoClockIT.restartMarksRunningJumpFailed`: chèn dòng `RUNNING`, `loader.load()` → `FAILED`, `finished_at` khác null.
  - `DemoClockOffIT`: header không có (đã có test này).
- [ ] **Step 2: Chạy, xác nhận thất bại.** `mvn -o -q verify -Dit.test='DemoClockIT#headerAtRealTime+resetClearsJumpLog+restartMarksRunningJumpFailed' -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false` → FAIL.
- [ ] **Step 3: Cài đặt.**
  - Filter: `if (clock.enabled()) setHeader(...)`, kể cả khi bằng 0.
  - Migration.
  - Loader: chỉ đổi `RUNNING` khi bật công cụ.
  - `clearJumpLog()` trong reset.
- [ ] **Step 4: Chạy lại** → PASS. Test `refusedRequestsCarryTheOffset` và `DemoClockOffIT` vẫn xanh.
- [ ] **Step 5: Commit** — `feat(plt): demo offset header whenever the demo tools are on; demo jump log table`.

### Task 2: Tua chạy nền, có tiến độ và nhật ký

**Files:**
- Modify: `common/job/CatchUpJob.java` (thêm `labelVi`, `labelEn`), 11 class job (nhãn theo bảng dưới), `service/setting/DemoClockService.java`, `controller/setting/DemoController.java`, `resources/i18n/messages_vi.txt`
- Create: `backend/src/test/java/vn/fpt/campusstay/DemoJumps.java` (hàm trợ giúp test)
- Test: `DemoClockIT.java`, `CatchUpIT.java`

**Interfaces:**
- Consumes: `sys_demo_jump` (Task 1).
- Produces:
  - `record CatchUpJob(String name, int order, String labelVi, String labelEn, IntSupplier run)`.
  - `record JobResult(String job, String labelVi, String labelEn, int processed, boolean ok, String error)`.
  - `record JumpView(String id, String target, String labelVi, String labelEn, Instant fromAt, Instant toAt, String status, int stopsTotal, int stopsDone, String currentJob, List<JobResult> results, Instant startedAt, Instant finishedAt, String by)`. `status` là `Running`, `Done` hoặc `Failed`.
  - `Status` thêm `JumpView running` và `List<JumpView> jumps` (mới nhất trước, tối đa 50). Bỏ `LastJump last`.
  - `DemoClockService.Started jump(String to, String confirm)` với `record Started(String jumpId)`. Controller trả `ResponseEntity.status(202)`.
  - `DemoJumps.await(MockMvc mvc, String admin, String jumpId)` hỏi `GET /admin/demo/clock` mỗi 200 ms, tối đa 60 giây, cho tới khi không còn `running` có id đó. Trả về `JsonNode` của lần tua đó trong `jumps`.
- Nhãn (vi / en):

| Job | Tiếng Việt | English |
|---|---|---|
| `asg.renewal` | Chuyển kỳ: tạo và hủy chỗ ở kỳ sau | Term transition: next-Term places |
| `req.swap-expiry` | Lời mời hoán đổi hết hạn | Swap invitations expired |
| `app.expiry` | Đơn và lựa chọn Vòng 2 hết hạn | Applications and Round-2 offers expired |
| `asg.forfeit` | Giải phóng giường chưa trả tiền phòng | Beds released: Balance not paid |
| `asg.release` | Phát mã cửa, chốt kiểm kê, chấm dứt quá hạn | Door codes, inventories, overdue terminations |
| `bil.overdue` | Hóa đơn quá hạn và nợ điện nước | Overdue Invoices and Utility debt |
| `bil.payment-reminder` | Nhắc thanh toán | Payment reminders |
| `bil.meter-reminder` | Nhắc chốt chỉ số điện nước | Meter reading reminders |
| `req.escalation` | Yêu cầu quá SLA được leo thang | Requests escalated past SLA |
| `mnt.inspection` | Mở đợt kiểm tra phòng, đóng yêu cầu đã sửa | Inspection runs, closed repairs |
| `auth.schedule-reminder` | Nhắc gửi lịch trực | Duty schedule reminders |
| `bil.refund-account-retention` | Xóa tài khoản hoàn tiền hết hạn lưu | Refund accounts cleared |

- [ ] **Step 1: Thêm `DemoJumps` và sửa các test có sẵn.** Mọi chỗ trong `DemoClockIT` và `CatchUpIT` đang chờ `status().isOk()` từ `POST /admin/demo/clock` đổi sang `isAccepted()` rồi gọi `DemoJumps.await`. Các khẳng định trên `$.jobs[...]` chuyển sang `results` của `JumpView`.
  - `concurrentJumpsDoNotStack` đổi tên thành `secondJumpWhileRunningIsRefused`: lần hai trả 409 `DEMO_JUMP_RUNNING`.
  - `sameMilestoneTwiceAtOnce`: một 202 và một 409.
- [ ] **Step 2: Thêm test mới.**
  - `jumpAnswersAtOnceAndReportsProgress`: dùng `SlowJob.on` và tua tới `registration_closes_at` (30 điểm dừng). `POST` trả 202 trong dưới 2 giây. Trong lúc chờ có ít nhất một `GET` thấy `running.stopsDone` nằm giữa 0 và `stopsTotal`. Cuối cùng `status` là `Done`, `stopsDone == stopsTotal`.
  - `jumpLogKeepsResultsWithLabels`: sau một lần tua +1d, `jumps[0].results` có phần tử `job == "app.expiry"` với `labelVi == "Đơn và lựa chọn Vòng 2 hết hạn"` (đọc body bằng UTF-8, xem cách làm ở `listsMilestonesOfPublishedTerms`).
- [ ] **Step 3: Chạy, xác nhận thất bại.** `mvn -o -q verify -Dit.test='DemoClockIT,CatchUpIT' …` → FAIL.
- [ ] **Step 4: Cài đặt.**
  - Kiểm tra đầu vào và đọc kế hoạch tua giữ trong transaction như hiện nay. Trong transaction đó, `INSERT` dòng `RUNNING`; vi phạm index duy nhất thì trả `ApiException.conflict("DEMO_JUMP_RUNNING", …)`.
  - Chạy phần các điểm dừng bằng `Executors.newSingleThreadExecutor` (luồng tên `demo-clock`, bean đóng khi tắt server). Khóa `jumping` lấy trong luồng đó, giữ tới khi xong.
  - Sau mỗi tác vụ, `UPDATE sys_demo_jump SET stops_done, current_job, results` trong transaction riêng. Xong: `DONE` và `finished_at`. Lỗi ngoài dự kiến: `FAILED` kèm lỗi trong `results`.
  - `label_vi` và `label_en` của lần tua: nhãn mốc, hoặc "+1 giờ" / "+1 day".
- [ ] **Step 5: Chạy** `mvn -o verify` → PASS.
- [ ] **Step 6: Commit** — `feat(plt): demo clock jumps run in the background with progress and a jump log`.

### Task 3: Timeline và lộ trình trong trạng thái

**Files:**
- Create: `backend/src/main/resources/db/demo/route.csv`, `service/setting/DemoRoute.java`
- Modify: `service/setting/DemoClockService.java`, `tools/demo/exceptions.mjs` (sinh bảng lộ trình từ `route.csv`), `tools/demo/demo-route.md` (chỉ còn phần lời mở đầu và "Lỗi phát hiện"), `docs/demo/exceptions.md` (sinh lại)
- Test: `DemoClockIT.java`, `backend/src/test/java/vn/fpt/campusstay/service/setting/DemoRouteTest.java`

**Interfaces:**
- Consumes: `Milestone`, `JumpView` (Task 2).
- Produces:
  - `record TermLine(String role, String code, String name, List<Milestone> milestones)`, với `role` là `N` hoặc `N1`.
  - `record RouteStep(int step, String kind, String stage, String milestoneKey, Instant at, String title, String titleVi, String happens, String happensVi, String see, String seeVi, String scenarios, boolean passed, boolean next, List<JobResult> evidence)`.
  - `Status` thêm `List<TermLine> timeline` và `List<RouteStep> route`.
  - `DemoRoute.read()` đọc `route.csv` (header `step|kind|term|column|stage|title|title_vi|happens|happens_vi|see|see_vi|scenarios`, phải đủ 12 cột) và trả `List<Row>`.
- Nội dung `route.csv`: 14 bước của bảng "Lộ trình demo trọn một kỳ" hiện có, cùng thứ tự.
  - Bước 1, 2 và 14 là `kind=stage` (stage `0`, `A`, `E`).
  - Các bước còn lại là `kind=milestone` với `term`/`column`: 3 `N1/requests_close_at`, 4 `N1/registration_closes_at`, 5 `N1/decisions_due_at`, 6 `N1/reconciliation_due_at`, 7 `N1/fees_issue_at`, 8 `N1/balance_due_at`, 9 `N1/fees_due_at`, 10 `N/stay_end`, 11 `N/check_out_by`, 12 `N1/check_in_start`, 13 `N1/check_in_end`.
  - Bản tiếng Anh viết ngắn từ bản tiếng Việt.
- Chọn kỳ: N1 là kỳ đã công bố có `requests_open_at` khác null và `stay_start` muộn nhất; N là kỳ đã công bố có `stay_start` muộn nhất mà sớm hơn N1.

- [ ] **Step 1: Test thất bại.**
  - `DemoRouteTest.readsFourteenSteps`: 14 dòng; bước 9 là `milestone/N1/fees_due_at`; dòng thiếu cột thì báo lỗi kèm số dòng.
  - `DemoClockIT.routeWithoutTerms`: ở stage 0 (xóa `cfg_term` của test nếu cần; dùng dữ liệu test seed), `route` có 14 bước, các bước mốc có `milestoneKey == null` và `passed == false`, không lỗi 500.
  - `DemoClockIT.evidenceFromAJumpPassingTheMilestone`: dựng kỳ TT31 qua `ApplyFlow`, rồi đặt `requests_open_at`… cho đủ ràng buộc `ck_term_renewal_complete` (đặt cả M2…M7 trong một `UPDATE`, M3 = now + 30 phút). Tua `+1h`. Bước 3 có `passed == true` và `evidence` không rỗng.
- [ ] **Step 2: Chạy, xác nhận thất bại.**
- [ ] **Step 3: Cài đặt** `DemoRoute`, `timeline` và `route` trong `status()`.
  - `next` là bước mốc đầu tiên chưa qua.
  - `evidence` lấy từ lần tua `DONE` có `target == milestoneKey`; nếu không có, lấy lần tua `DONE` đầu tiên có `from_at < at <= to_at`.
- [ ] **Step 4: Sửa `exceptions.mjs`** để bảng lộ trình trong `docs/demo/exceptions.md` sinh từ `route.csv`, rồi chạy `node tools/demo/exceptions.mjs`.
- [ ] **Step 5: Chạy** `mvn -o verify` → PASS.
- [ ] **Step 6: Commit** — `feat(plt): demo route and Term timeline on the demo clock status`.

### Task 4: Chip đồng hồ trên header (web)

**Files:**
- Create: `web/src/components/layout/DemoClockChip.jsx`
- Delete: `web/src/components/layout/DemoClockBanner.jsx`
- Modify: `web/src/lib/demoTime.js`, `web/src/lib/demoTime.test.js`, `web/src/api/client.js`, `components/layout/BackOfficeLayout.jsx` (`BackOfficeTopBar`, bỏ banner), `components/layout/StudentLayout.jsx` (`StudentTopBar`, bỏ banner), `components/layout/MobileBar.jsx` (`MobileAppBar`), `i18n/vi.js`

**Interfaces:**
- Produces: trong `demoTime.js`:
  - `isDemoServer(): boolean`.
  - `setDemoOffset(seconds, { demoServer })`: `demoServer` là true khi header có mặt.
  - `subscribeDemoOffset(fn)` gọi `fn({ seconds, demoServer })`.
- `client.js`: `setDemoOffset(Number(h ?? 0), { demoServer: h != null })` với `h = res.headers.get('X-Demo-Offset')`.

- [ ] **Step 1: Test thất bại** trong `demoTime.test.js`.
  - `demoServerFollowsTheHeader`: `setDemoOffset(0, { demoServer: true })` thì `isDemoServer()` là true và `Date` vẫn là `Date` gốc; `setDemoOffset(0, { demoServer: false })` thì false.
  - Sửa test `subscribers hear changes only` theo dạng đối tượng mới.
- [ ] **Step 2: Chạy** `npm test` → FAIL.
- [ ] **Step 3: Cài đặt** `demoTime`, `client.js` và `DemoClockChip({ compact })`.
  - Không phải máy chủ demo thì trả `null`.
  - Dạng đầy đủ: `t('Demo time: {day} {time}')`; khi lệch thì thêm `t('+{days} days ahead of real time')`. Dạng gọn (`compact`): "05/12 17:01" và "+5n".
  - Nền: `bg-subtle` khi ở giờ thật, `bg-warning-bg text-warning-fg` khi lệch. Tự cập nhật mỗi 30 giây.
  - Với Admin, chip là liên kết tới `/admin/demo`.
- [ ] **Step 4: Gắn chip** vào ba thanh, đặt trước chuông thông báo; bỏ `DemoClockBanner`.
- [ ] **Step 5: Chạy** `npm test`, `npm run i18n:check`, `npm run build` → PASS.
- [ ] **Step 6: Commit** — `feat(web): system clock chip on every top bar of a demo server`.

### Task 5: Trang Demo data mới (web)

**Files:**
- Create: `web/src/lib/demoTimeline.js`, `web/src/lib/demoTimeline.test.js`, `web/src/pages/admin/demo/DemoTimeline.jsx`, `DemoProgress.jsx`, `DemoRoute.jsx`, `DemoJumpLog.jsx`, `DemoTools.jsx` (phần đặt lại stage, file mẫu và bảng kịch bản chuyển nguyên từ `DemoData.jsx`)
- Modify: `web/src/pages/admin/DemoData.jsx` (chỉ còn bố cục), `web/src/api/endpoints.js`, `web/src/i18n/vi-office.js`
- Delete: `web/src/pages/admin/DemoClockCard.jsx`

**Interfaces:**
- Consumes: `GET /admin/demo/clock` theo dạng `Status` của Task 2 và 3; `POST` trả `{ jumpId }` (202).
- Produces: `placeMilestones(milestones, minGapPct = 6): Array<{ key, label, at, passed, leftPct, row }>`.
  - Vị trí tỉ lệ theo thời gian giữa mốc đầu và mốc cuối.
  - Hai mốc cách nhau dưới `minGapPct` thì đẩy mốc sau sang phải. Nhãn so le hai hàng (`row` là 0 hoặc 1).
  - `nowPct(milestones, now)` trả vị trí của "Bây giờ", trong khoảng 0 đến 100.

- [ ] **Step 1: Test thất bại** trong `demoTimeline.test.js`.
  - `placeMilestones keeps a minimum gap`: ba mốc cách nhau 1 phút thì `leftPct` tăng dần, mỗi khoảng ≥ 6.
  - `spreads by time`: mốc giữa đặt ở 50% khi thời gian nằm giữa.
  - `nowPct clamps`.
- [ ] **Step 2: Chạy** `npm test` → FAIL.
- [ ] **Step 3: Cài đặt** `demoTimeline.js`.
- [ ] **Step 4: Dựng trang theo sơ đồ §5.3 của spec.**
  - Thứ tự: `DemoTimeline` (thẻ kỳ N → N+1, trục, nút "Tới mốc kế: …", "+1 giờ", "+1 ngày"); `DemoProgress` (chỉ khi `running`: "Ngày {done}/{total}", thanh tiến độ, các tác vụ dạng "nhãn · số", tác vụ đang chạy); `DemoRoute` (14 bước; ●, ◉ "kế tiếp", ○; bằng chứng ✓ màu `success`; nút "Tới đây" ở các bước mốc chưa qua, "Nạp stage X" ở bước stage); `DemoJumpLog`; `DemoTools` thu gọn mặc định (`<details>`).
  - Xác nhận "Gõ TUA" trong hộp thoại dùng chung của dự án.
  - Khi `running` khác null: hỏi lại mỗi 1 giây, tắt các nút tua. Khi chuyển từ đang chạy sang không: gọi `invalidateAll()`, rồi cuộn tới bước có `passed` gần nhất.
- [ ] **Step 5: Chạy** `npm test`, `npm run i18n:check`, `npm run build` → PASS.
- [ ] **Step 6: Commit** — `feat(web): Demo data page with the Term timeline, demo route, live jump progress and jump log`.

### Task 6: Chip đồng hồ trên app; kiểm tra bằng trình duyệt

**Files:**
- Modify: `mobile/lib/ui.dart` (`DemoClockChip` thay cho `DemoClockBar`; `setDemoOffset(int seconds, {required bool demoServer})`, getter `demoServer`), `mobile/lib/api.dart` (header có mặt thì là máy chủ demo), `mobile/lib/main.dart` (`actions` của AppBar khung chính), `mobile/lib/screens/home.dart` (bỏ `DemoClockBar`), `mobile/test/server_now_test.dart`

**Interfaces:**
- Produces: `DemoClockChip` (StatelessWidget, nghe `demoOffset` và `demoServerNotifier`), đặt trong `actions` của hai `AppBar`.

- [ ] **Step 1: Test thất bại.**
  - `chipShowsOnADemoServerOnly`: pump `MaterialApp(home: Scaffold(appBar: AppBar(actions: [DemoClockChip()])))`. Không phải máy chủ demo thì không có chữ "⏱". `setDemoOffset(0, demoServer: true)` thì có. `setDemoOffset(86400, demoServer: true)` thì có "+1".
- [ ] **Step 2: Chạy** `flutter test test/server_now_test.dart` → FAIL.
- [ ] **Step 3: Cài đặt** chip, gắn vào `main.dart` và `ui.dart` (`Shell`), bỏ `DemoClockBar`.
- [ ] **Step 4: Chạy** `flutter test`, `flutter analyze` → PASS.
- [ ] **Step 5: Kiểm tra bằng trình duyệt** (API local trên cổng 8095, web trên cổng 5185):
  - Chip hiện ở trang Admin và trang sinh viên khi ở giờ thật.
  - Tua từ trang Demo data: tiến độ chạy; rời trang rồi quay lại vẫn thấy tiến độ; xong thì bằng chứng hiện ở bước đúng.
  - Đặt lại stage: nhật ký trống, chip về màu trung tính.
  - Chụp màn hình làm bằng chứng.
- [ ] **Step 6: Commit** — `feat(mobile): system clock chip on every screen of a demo server`; sau đó push nhánh và mở PR vào `main`.
