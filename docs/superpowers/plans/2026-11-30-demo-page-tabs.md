# Trang Demo data: tab và trạng thái kịch bản trực tiếp — kế hoạch triển khai

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Trang Admin › Demo data có 3 tab (Lộ trình, Nhật ký tua, File mẫu). Mỗi bước lộ trình liệt kê các kịch bản D của nó, kèm trạng thái trực tiếp của từng tài khoản sinh viên. Nút nạp stage nằm ngay trong các bước stage.

**Architecture:**
- Backend thêm `GET /admin/demo/accounts`: đọc `scenarios.csv` (đã điền placeholder), tìm sinh viên theo mã, rồi hỏi mọi `StudentRecords` (APP, ASG, BIL, REQ).
- Web gom kịch bản theo bước bằng một hàm thuần, và dựng lại trang bằng `Tabs` (tab lưu trên URL `?tab=`).

**Tech Stack:** Spring Boot, JdbcClient; React + Vite (`node --test`).

**Spec:** `docs/superpowers/specs/2026-11-30-demo-page-tabs-design.md`

## Global Constraints
- `/admin/demo/accounts`: chỉ `Permission.CONFIGURE`; tắt `DEMO_TOOLS` thì trả `409 DEMO_TOOLS_OFF`.
- Số bản ghi mỗi section: `invoices` lấy 2, các section khác lấy 1.
- Không hỏi `/admin/demo/accounts` trong vòng hỏi lại mỗi giây lúc tua. Chỉ tải khi mở tab Lộ trình, sau mỗi lần tua xong và sau mỗi lần đặt lại stage.
- Chữ trên trang tối thiểu 14px; chuỗi mới có tiếng Việt trong `vi-office.js` (`npm run i18n:check`); nhãn trạng thái từ API dịch qua `tr()`.
- Kiểm tra: `mvn -o verify`, `npm test`, `npm run i18n:check`, `npm run build`. Commit trên `feat/demo-page-tabs`, có trailer Co-Authored-By.

## Review Focus
1. Placeholder chưa điền (ngoài stage D thì `{D1}` thành "(load stage D)"): không phải mã sinh viên, nên `records` rỗng và không lỗi. Test ở Task 1: `placeholdersAreNotStudents`.
2. Mã sinh viên không có tài khoản (dữ liệu nền thiếu): `records` rỗng, không lỗi 500. Test ở Task 1: `unknownStudentHasNoRecords`.
3. Kịch bản có ở nhiều bước (D03, D04, D10, D20): hiện ở mọi bước có nó. Test ở Task 2: `scenarioInSeveralSteps`.
4. Đang tua mà mở tab khác rồi quay lại: tiến độ vẫn hiện (trạng thái lấy từ `/clock`). Kiểm tra bằng trình duyệt ở Task 3.
5. Đặt lại stage từ một bước khi đang tua: nút bị tắt. Kiểm tra bằng trình duyệt ở Task 3.

---

### Task 1: `GET /admin/demo/accounts`

**Files:**
- Create: `backend/src/main/java/vn/fpt/campusstay/service/setting/DemoAccountsService.java`
- Modify: `service/setting/DemoResetService.java` (`withAccounts(scenarios())` thành hàm package-private `List<Scenario> scenariosWithAccounts()`, `status()` gọi hàm này), `controller/setting/DemoController.java`
- Test: `backend/src/test/java/vn/fpt/campusstay/DemoAccountsIT.java`

**Interfaces:**
- Produces:
  - `record Account(String scenario, String account, String role, List<StudentRecords.Item> records)`;
  - `record Accounts(List<Account> items)`;
  - `DemoAccountsService.accounts(): Accounts`;
  - `GET /admin/demo/accounts` → `Accounts`.
- Tách tài khoản: cột `account` của kịch bản tách theo `·` và `(@fpt.edu.vn)`; mỗi đoạn lấy phần trước `@`. Đoạn khớp `^[a-z]{2}\d{6}$` là sinh viên, đoạn còn lại là tài khoản back office. Ví dụ: "se220001 · se220003 · se220008 (@fpt.edu.vn) · manager01" cho ra 4 tài khoản.
- Sinh viên được tìm qua `SELECT user_id FROM auth_student WHERE lower(student_code) = :code`, theo đúng cách đọc của các phần demo. Không tìm thấy thì `records` rỗng.

- [ ] **Step 1: Test thất bại** (`DemoAccountsIT`, `@TestPropertySource(properties = "campusstay.demo.tools=true")`):
  - `onlyAdmin`: MANAGER_A → 403; ADMIN → 200, `$.items` không rỗng.
  - `backOfficeAccountsHaveNoRecords`: có phần tử với `account == "manager01"` và `records` rỗng.
  - `placeholdersAreNotStudents`: không phần tử nào có `account` chứa `{` hay `(`.
  - `unknownStudentHasNoRecords`: phần tử `se220001` (không có trong test seed) có `records` rỗng.
  - `studentRecordsAreRead`: gọi trực tiếp `DemoAccountsService.recordsOf("se190031")` sau khi sinh viên này nộp đơn qua `ApplyFlow` → có một `Item` với `kind == "application"`.
  - Lớp `DemoAccountsOffIT` (không bật tools): 409 `DEMO_TOOLS_OFF`.
- [ ] **Step 2: Chạy, xác nhận thất bại.**
- [ ] **Step 3: Cài đặt.** `recordsOf(String code): List<StudentRecords.Item>` là hàm package-private, nối các section theo thứ tự `applications`, `allocations`, `invoices`, `requests`.
- [ ] **Step 4: Chạy** `mvn -o verify` → PASS.
- [ ] **Step 5: Commit** — `feat(cfg): live states of the demo scenario accounts`.

### Task 2: Gom kịch bản theo bước (web)

**Files:**
- Create: `web/src/lib/demoScenarios.js`, `web/src/lib/demoScenarios.test.js`
- Modify: `web/src/api/endpoints.js` (thêm `api.admin.demo.accounts`)

**Interfaces:**
- Produces: `groupScenarios(route, accounts): { steps: Map<number, Array<{ scenario, accounts }>>, ongoing: Array<{ scenario, accounts }> }`.
  - `route[i].scenarios` là chuỗi mã cách nhau bằng dấu cách (vd "D10 D12").
  - `accounts` là `items` của Task 1.
  - Kịch bản không thuộc bước nào thì vào `ongoing`, theo thứ tự mã.

- [ ] **Step 1: Test thất bại.**
  - `scenarioInSeveralSteps`: D03 hiện ở bước 2 và bước 4.
  - `ongoingCollectsTheRest`: `ongoing` gồm D02, D06.
  - `accountsKeepTheirOrder`.
- [ ] **Step 2: Chạy** `npm test` → FAIL.
- [ ] **Step 3: Cài đặt.**
- [ ] **Step 4: Chạy** `npm test` → PASS.
- [ ] **Step 5: Commit** — `feat(web): group the demo scenarios by route step`.

### Task 3: Trang chia tab

**Files:**
- Modify: `web/src/pages/admin/DemoData.jsx` (header kèm dòng "đặt lại gần nhất"; `Tabs` với key `route`, `log`, `files`; tab lấy từ `useSearchParams`, mặc định `route`)
- Modify: `web/src/pages/admin/demo/DemoClockPanel.jsx` (chỉ còn phần dùng cho tab Lộ trình; nhận thêm `accounts`, `onReset`); `DemoRoute.jsx` (dưới mỗi bước là danh sách kịch bản; bước stage có nút "Nạp stage X"); thêm nhóm "Chạy suốt kỳ"
- Create: `web/src/pages/admin/demo/DemoScenarioLine.jsx` (một tài khoản: mã D, tài khoản, nhãn vai trò, các bản ghi dạng "Tiêu đề: trạng thái"); `web/src/pages/admin/demo/DemoStageReset.jsx` (hộp thoại "Gõ RESET", lấy phần reset từ `DemoTools.jsx`); `web/src/pages/admin/demo/DemoFiles.jsx` (lấy phần file mẫu từ `DemoTools.jsx`)
- Delete: `web/src/pages/admin/demo/DemoTools.jsx`
- Modify: `web/src/i18n/vi-office.js`

- [ ] **Step 1: Dựng trang theo sơ đồ của spec.**
  - Tab Lộ trình: `DemoTimeline`, `DemoProgress`, `DemoRoute` kèm kịch bản.
  - Tab Nhật ký tua: `DemoJumpLog`.
  - Tab File mẫu: `DemoFiles`.
  - Nút "Nạp stage X" bị tắt khi đang có `running`.
  - Sau khi đặt lại stage hoặc tua xong: gọi `invalidate('admin')`.
- [ ] **Step 2: Chạy** `npm test`, `npm run i18n:check`, `npm run build` → PASS.
- [ ] **Step 3: Kiểm tra bằng trình duyệt** (API local trên cổng 8095, web trên cổng 5185):
  - Nạp stage B; dòng của se220004 có hóa đơn tiền phòng chưa trả.
  - Tua tới "Hạn tiền phòng còn lại"; dòng của se220004 đổi sang đơn "Forfeited" và hóa đơn "Void".
  - Đổi tab rồi quay lại khi đang tua vẫn thấy tiến độ.
  - Nút nạp stage bị tắt khi đang tua.
  - `?tab=log` mở đúng tab.
- [ ] **Step 4: Commit** — `feat(web): Demo data in tabs; scenario accounts and stage loads inside the route`.
