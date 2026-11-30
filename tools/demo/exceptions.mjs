#!/usr/bin/env node
// Writes docs/demo/exceptions.md: every error code of the backend (ApiException), grouped by workflow, with its
// Vietnamese message, its kind and how to show it in a demo (spec "demo clock" §5.6).
//   node tools/demo/exceptions.mjs            (from the repository root)
// The codes, messages and files come from the code; the reproductions below are written by hand: a code without one
// gets the general way of its kind and is listed at the end, so the gaps stay visible.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const repo = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const src = path.join(repo, 'backend/src/main/java/vn/fpt/campusstay')
const vi = new Map()
for (const line of fs.readFileSync(path.join(repo, 'backend/src/main/resources/i18n/messages_vi.txt'), 'utf8').split(/\r?\n/)) {
  const i = line.indexOf(' ⟶ ')
  if (i > 0 && !line.startsWith('#')) vi.set(line.slice(0, i), line.slice(i + 3))
}

// ---------------------------------------------------------------------------------------------- reading the code
const call = /ApiException\.([a-zA-Z]+)\(\s*"([A-Z_0-9]+)"\s*,\s*((?:"(?:[^"\\]|\\.)*"\s*(?:\+\s*[^,;"]*\s*)?)*)/g
const literal = /"((?:[^"\\]|\\.)*)"/g
const codes = new Map()
function scan(file) {
  const text = fs.readFileSync(file, 'utf8')
  for (const m of text.matchAll(call)) {
    const en = [...m[3].matchAll(literal)].map((x) => x[1]).join('…') || '(thông điệp ghép lúc chạy)'
    const e = codes.get(m[2]) ?? { code: m[2], http: m[1], files: new Set(), en: new Set() }
    e.files.add(path.basename(file, '.java'))
    e.en.add(en)
    codes.set(m[2], e)
  }
}
;(function walk(dir) {
  for (const f of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, f.name)
    if (f.isDirectory()) walk(p)
    else if (p.endsWith('.java')) scan(p)
  }
})(src)

// ---------------------------------------------------------------------------------------------- workflows
// The first matching rule (by the file that throws the code) names the workflow.
const WORKFLOWS = [
  ['Đợt đăng ký và học kỳ (Manager đề nghị, Admin dựng kỳ)', /TermRequest|TermWizard|TermDrafts|AdminCatalog|AdminPolicy/],
  ['Công cụ demo', /DemoReset|DemoClock/],
  ['Tài khoản, đăng nhập và quyền riêng tư', /SignIn|Password|Google|AuthRateLimiter|AccountSetupGate|AdminUser|StaffAccount|StudentSignUp|StudentContact|Privacy|AuthController/],
  ['Danh sách sinh viên, xác minh và đối soát', /StudentImport|StudentVerification|StudentAccount|Reconciliation/],
  ['Staff, ca trực và phân việc', /BlockStaff|StaffWork|StaffShift|WeekSchedule|MaintenanceStaffWork|RoomChangeStaffWork/],
  ['Đơn đăng ký, đặt cọc và Vòng 2', /ApplicationService|ApplicationReview|Eligibility|Round2/],
  ['Xếp phòng (chạy thử, chạy chính thức, chốt)', /AssignmentService|Engine/],
  ['Thanh toán và hoàn tiền', /PaymentClaim|PaymentDesk|StudentInvoice|FinanceService|Refund/],
  ['Tiền phòng còn lại và nhận phòng muộn', /LateCheckIn/],
  ['Nhận phòng và kiểm kê', /HandoverDesk|StudentHandover|DeskService|DoorCodeRelease/],
  ['Trả phòng và tiền đền nội thất', /CheckOutFurniture|CheckOut/],
  ['Chấm dứt chỗ ở', /Termination/],
  ['Yêu cầu kỳ sau, phí kỳ sau và chuyển kỳ', /NextTerm|StayRequest|JdbcStays|Renewal|Turnover/],
  ['Đổi phòng và hoán đổi giường', /RoomChange|Swap|JdbcMoves|OperationalMove|Round2Placements/],
  ['Điện nước và nợ', /Meter|Utility/],
  ['Sửa chữa, SLA và leo thang', /Maintenance|Escalation/],
  ['Kiểm tra phòng', /Inspection|Checklist/],
  ['Phòng, hạng phòng, nội thất và mã cửa', /AdminBuilding|AdminFurniture|Furniture|Inventory|RoomClass|DoorCode/],
  ['Ngày thăm thân', /FamilyDay|Visitor|Registrations/],
  ['Thông báo, trợ lý AI và hệ thống chung', /.*/],
]

// ---------------------------------------------------------------------------------------------- kinds
const PERMISSION = /FORBIDDEN|NOT_YOURS|SCOPE|NOT_ALLOWED|DENIED|UNAUTHORIZED|PERMISSION|SHIFT|CREDENTIALS|OUT_OF_BLOCK|NOT_FOR_DEMO/
const TIMED = /EXPIRED|OVERDUE|CLOSED|PASSED|NOT_OPEN|DEADLINE|WINDOW|LATE|TOO_EARLY|TOO_LATE|NOT_YET|ENDED|STARTED|NOT_OVER|DUE|LOCKED|FINAL|ALREADY|BLOCKED|RUN_|OPEN$/
function kindOf(e) {
  if (e.http === 'forbidden' || e.http === 'unauthorized' || PERMISSION.test(e.code)) return 'sai quyền'
  if (e.http === 'tooManyRequests' || e.http === 'unavailable') return 'hệ thống'
  if (TIMED.test(e.code)) return 'thời gian/trạng thái'
  return e.http === 'badRequest' ? 'nhập sai' : 'trạng thái'
}

// ---------------------------------------------------------------------------------------------- reproductions
// stage → milestone of the demo clock (Admin › Demo data › Demo clock) → account → action. "✓" = tried on a local
// server (29–30/11/2026); the others follow the code and the stage's data but were not clicked through yet.
const HOW = {
  // Đơn đăng ký, đặt cọc, Vòng 2
  REGISTRATION_CLOSED: ['Stage A → tới mốc "Đóng đăng ký" → một sinh viên K22 chưa có đơn → Đăng ký › Đơn mới.'],
  ALREADY_DECIDED: ['Stage B → manager01 → Đăng ký › Đơn đăng ký → mở một đơn đã Allocated → Duyệt.'],
  INVITATION_CLOSED: ['Stage A → sinh viên nhận lời mời ở cùng phòng → tới mốc "Đóng đăng ký" → bấm Chấp nhận lời mời.'],
  OFFER_CLOSED: ['Stage C (D12) → se220013 từ chối lựa chọn Vòng 2 → bấm Nhận lại; hoặc +1 ngày cho tới khi lựa chọn hết hạn rồi bấm Nhận.'],
  // Xếp phòng
  RUN_CLOSED: ['Stage B → manager01 → Đăng ký › Xếp phòng → mở lượt chạy đã chốt → Sửa đề xuất.'],
  RENEWAL_REQUESTS_OPEN: ['Stage A → manager01 → Xếp phòng → Chạy chính thức khi yêu cầu kỳ sau (D04) chưa duyệt hết.'],
  // Thanh toán
  ALREADY_PAID: ['Stage A (D03) → se220001 báo chuyển khoản, manager01 xác nhận → se220001 bấm Báo chuyển khoản lần nữa.'],
  DEADLINE_PASSED: ['Stage A → se220003 (đơn chờ cọc) → tới mốc "Đóng đăng ký" (đơn hết hạn) → Thanh toán › Báo đã chuyển khoản.'],
  UTILITY_OVERDUE: ['Stage B (D07) → se200001 (nợ điện nước quá hạn) → Thanh toán › phí kỳ sau → Báo đã chuyển khoản.'],
  REFUND_CLOSED: ['Stage C → manager01 → Tài chính › Hoàn tiền → hoàn một khoản đã Paid lần thứ hai.'],
  ALREADY_REMINDED: ['Stage B → manager01 → Tài chính → nhắc cùng một sinh viên hai lần trong một ngày.'],
  // Tiền phòng còn lại, nhận phòng muộn
  LATE_REQUEST_EXISTS: ['Stage B (D09) → se220007 (đã được duyệt) → Phòng của tôi → Xin nhận phòng muộn lần hai.'],
  LATE_REQUEST_CLOSED: ['Stage B → tới mốc "Hết hạn nhận phòng" của kỳ sau → se220005 → Xin nhận phòng muộn.'],
  // Nhận phòng và kiểm kê
  CHECK_IN_BLOCKED: ['Stage D (D20) → se220007 (đến muộn đã duyệt, chưa trả tiền phòng) → Phòng của tôi → Bắt đầu kiểm kê.'],
  INVENTORY_STARTED: ['Stage D (D18) → {D2} (đã có bản nháp) → bấm Bắt đầu kiểm kê lần nữa.'],
  INVENTORY_NOT_STARTED: ['Stage D → {D1} → gửi biên bản khi chưa bấm Bắt đầu kiểm kê (gọi API trực tiếp).'],
  INVENTORY_FINAL: ['Stage D (D18) → {D6} (biên bản đã chốt) → staffa01 → Hủy biên bản.'],
  LATE_ALREADY_SENT: ['Stage D (D20) → {D7} → gửi báo cáo trễ hai lần.'],
  NO_LATE_REPORT: ['Stage D (D20) → staffa01 → chấp nhận một món "có từ trước" của {D8} (chưa gửi báo cáo trễ).'],
  ALREADY_CHECKED_IN: ['Stage D (D18) → {D6} → bấm Nhận phòng lần nữa.'],
  ALLOCATION_ENDED: ['Stage B → tới mốc "Hạn tiền phòng còn lại" (giường của se220004 bị giải phóng) → staffa01 → Quầy › Nhận phòng se220004.', '✓ phần giải phóng giường (chưa thử lỗi ở quầy)'],
  // Trả phòng, chấm dứt
  ALREADY_CHECKED_OUT: ['Stage C (D11) → staffa01 → trả phòng se210004 → trả phòng lần nữa.'],
  ALREADY_AGREED: ['Stage D (D21) → se210003 → Đồng ý tiền đền → bấm Đồng ý lần nữa.'],
  TERMINATION_OVERDUE: ['Stage A (D07) → se200004 (thông báo chấm dứt) → tới mốc quá ngày phải dọn đi → manager01 → hủy chấm dứt.'],
  TERMINATION_CLOSED: ['Stage C → manager01 → Chấm dứt → mở chấm dứt của se200004 sau khi trả phòng → Hủy.'],
  ALREADY_TERMINATED: ['Stage A (D07) → manager01 → chấm dứt se200004 lần nữa.'],
  // Yêu cầu kỳ sau
  WINDOW_NOT_OPEN: ['Stage 0 → Admin công bố kỳ có M2 sau hôm nay → sinh viên đang ở → Yêu cầu kỳ sau.'],
  REQUESTS_CLOSED: ['Stage A → tới mốc "M3 Đóng yêu cầu" → se210002 → gửi gia hạn.'],
  NO_WINDOW: ['Stage C → staffa01 → quyết định một yêu cầu đổi phòng vận hành như một yêu cầu kỳ sau (gọi API trực tiếp).'],
  OVERDUE_INVOICE: ['Stage A (D07) → se200001 (nợ điện nước quá hạn) → Yêu cầu › Đổi phòng.'],
  FEES_BLOCKED: ['Stage A → manager01 → Cư dân › Chuyển kỳ → Phát hành phí kỳ sau trước M4/M5 (yêu cầu chưa duyệt, danh sách chưa đối soát).'],
  // Điện nước
  PERIOD_NOT_ENDED: ['Stage A → staffa01 → Chỉ số điện nước → Chốt kỳ tháng này trước ngày 1 tháng sau; tua +1 ngày qua đầu tháng thì chốt được.'],
  PERIOD_CLOSED: ['Stage A → staffa01 → mở một kỳ chỉ số đã chốt → Nhập chỉ số.'],
  READINGS_MISSING: ['Stage A (D07) → staffa01 → chốt kỳ khi còn phòng thiếu chỉ số (chưa nhập file mẫu).'],
  // Sửa chữa, SLA
  REQUEST_CLOSED: ['Stage A (D06) → se200009 xác nhận đã sửa → staffa02 → Bắt đầu lại.'],
  NOT_STARTED: ['Stage A → staffa02 → bấm Đã xử lý một yêu cầu chưa giao.'],
  ITEM_CLOSED: ['Stage A → manager01 → Cư dân › Staff → chuyển việc của staffa02 trong lúc staffa02 vừa đóng việc đó.'],
  // Phòng, hạng phòng
  TERM_STARTED: ['Stage A → staffa01 → Phòng › A-509 → đổi hạng phòng từ kỳ đang ở.'],
  ROOM_CLASS_LOCKED: ['Stage B → staffa01 → đổi hạng phòng A-501 từ kỳ sau (giường đã giao cho kỳ sau).'],
  ROOM_ALREADY_OUT_OF_SERVICE: ['Stage A → Admin › Tòa nhà → đánh dấu ngừng dùng một phòng hai lần.'],
  // Đợt đăng ký
  TERM_CLOSED: ['Stage D → Admin → Học kỳ N (đã kết thúc) → sửa thông tin.'],
  PRICES_LOCKED: ['Stage A → Admin → Học kỳ N+1 (đã có hóa đơn cọc) → sửa giá.'],
  TERM_ALREADY_PUBLISHED: ['Stage A → Admin → Học kỳ N+1 → Công bố lần nữa.'],
  TERM_OVERLAP: ['Stage A → Admin → kỳ nháp mới có ngày ở trùng Học kỳ N+1 → Công bố.'],
  TERM_REQUEST_OPEN: ['Stage 0 (D01) → manager01 gửi đề nghị mở đợt → gửi đề nghị thứ hai khi đề nghị đầu còn mở.'],
  // Ngày thăm thân
  FAMILY_DAY_ENDED: ['Stage E (E04) → manager01 → "Ngày gia đình tháng trước" → Hủy.'],
  FAMILY_DAY_STARTED: ['Stage E (E02) → manager01 → "Ngày gia đình · đang diễn ra" → Hủy.'],
  FAMILY_DAY_NOT_OVER: ['Stage E (E02) → manager01 → "đang diễn ra" → Kết thúc trước khung giờ cuối; tua +1 giờ cho tới sau khung cuối thì kết thúc được.'],
  FAMILY_DAY_SLOT_STARTED: ['Stage E (E03) → se210012 → đăng ký vào khung giờ đã bắt đầu (tua tới giờ khung đầu).'],
  FAMILY_DAY_ALREADY_REGISTERED: ['Stage E (E03) → se200007 (đã đăng ký mẹ) → Đăng ký lần nữa.'],
  VISITOR_ALREADY_IN: ['Stage E (E02) → staffa01 → quét vé mẹ của se200003 (đã ở trong).'],
  FAMILY_DAY_NO_OVERDUE_GUESTS: ['Stage E (E02) → staffa01 → Nhắc khách quá giờ khi chưa ai quá giờ.'],
  // Tài khoản
  PASSWORD_ALREADY_SET: ['Bất kỳ stage → tài khoản đã có mật khẩu → gọi Đặt mật khẩu lần đầu.'],
  ALREADY_VERIFIED: ['Stage A → se220001 (đã xác minh) → gửi lại biểu mẫu xác minh.'],
  GENDER_LOCKED: ['Stage A → manager01 → Cư dân › se210001 (đang giữ giường) → đổi giới tính.'],
  INVALID_CREDENTIALS: ['Bất kỳ → đăng nhập sai mật khẩu.'],
  DEMO_TOOLS_OFF: ['Máy chủ tắt DEMO_TOOLS → Admin › Demo data → Đặt lại hoặc Tua.', '✓ (test tự động)'],
}

// The general way of each kind, for codes without a written reproduction.
const GENERAL = {
  'nhập sai': 'Gửi dữ liệu như thông điệp mô tả (ô trống, số âm, mã không tồn tại…) ở màn hình của workflow.',
  'sai quyền': 'Đăng nhập vai trò khác, hoặc Staff của Block khác, rồi mở đúng màn hình hoặc gọi API đó.',
  'trạng thái': 'Thao tác lên một bản ghi chưa ở trạng thái thông điệp yêu cầu (xem dữ liệu của stage A–E).',
  'thời gian/trạng thái': 'Nạp stage có bản ghi liên quan, tua tới mốc vừa qua hạn trong thông điệp, rồi thao tác.',
  'hệ thống': 'Xảy ra khi máy chủ quá tải hoặc dịch vụ ngoài (trợ lý AI, Google) không trả lời; không cần dữ liệu demo.',
}

// ---------------------------------------------------------------------------------------------- writing
const rows = [...codes.values()].map((e) => {
  const file = [...e.files][0]
  const workflow = WORKFLOWS.find(([, re]) => re.test(file))[0]
  const en = [...e.en][0]
  const how = HOW[e.code]
  return { ...e, file, workflow, en, vi: vi.get(en) ?? en, kind: kindOf(e), how }
})
const groups = new Map(WORKFLOWS.map(([w]) => [w, []]))
rows.forEach((r) => groups.get(r.workflow).push(r))
const esc = (s) => String(s).replace(/\|/g, '\\|').replace(/\\"/g, '"')
const count = (k) => rows.filter((r) => r.kind === k).length
const written = rows.filter((r) => r.how).length

let md = `# Ngoại lệ của từng workflow và cách demo

> Sinh tự động bởi \`node tools/demo/exceptions.mjs\` từ mã nguồn backend (${new Date().toISOString().slice(0, 10)}). Đừng sửa tay: sửa phần cách tái hiện trong script rồi chạy lại.

**Tổng số mã lỗi:** ${rows.length} (đếm \`ApiException\` có mã trong \`backend/src/main/java\`). Theo loại: nhập sai ${count('nhập sai')} · sai quyền ${count('sai quyền')} · trạng thái ${count('trạng thái')} · thời gian/trạng thái ${count('thời gian/trạng thái')} · hệ thống ${count('hệ thống')}. Có cách tái hiện viết riêng: ${written}; còn lại dùng cách chung của loại.

Ngoài các mã này, mỗi form còn kiểm tra từng ô (\`FieldErrors\`): gõ sai ô nào thì thông báo hiện ngay dưới ô đó, không cần dữ liệu demo.

**Đọc cột "Cách tái hiện":** \`stage X\` = Admin › Demo data › Đặt lại về giai đoạn X; \`tới mốc "…"\` = Đồng hồ demo › Tới mốc (tua đi và chạy bù các tác vụ định kỳ theo từng ngày); \`(Dxx)\` = kịch bản cùng số trong bảng kịch bản của trang Demo data; \`{D1}\`… = tài khoản trang Demo data điền sẵn sau khi nạp stage D. Mật khẩu mọi tài khoản demo: \`123\`. "✓" = đã thử trên máy chủ local.

**Loại:** *nhập sai* — dữ liệu gửi lên không hợp lệ · *sai quyền* — vai trò hoặc phạm vi Block không cho phép · *trạng thái* — bản ghi chưa/không còn ở trạng thái cho phép · *thời gian/trạng thái* — phụ thuộc mốc thời gian, cần tua đồng hồ hoặc stage phù hợp · *hệ thống* — quá tải hoặc dịch vụ ngoài.

`
for (const [workflow, list] of groups) {
  if (list.length === 0) continue
  list.sort((a, b) => a.kind.localeCompare(b.kind) || a.code.localeCompare(b.code))
  md += `\n## ${workflow}\n\n| Mã | Thông điệp | Loại | Cách tái hiện | Đã thử |\n|---|---|---|---|---|\n`
  for (const r of list) {
    md += `| \`${r.code}\` | ${esc(r.vi)} | ${r.kind} | ${esc(r.how ? r.how[0] : `*Cách chung:* ${GENERAL[r.kind]}`)} | ${r.how?.[1] ?? ''} |\n`
  }
}
md += `\n## Mã chưa có cách tái hiện riêng\n\n${rows.filter((r) => !r.how).length} mã dùng cách chung của loại. Nhóm *thời gian/trạng thái* là nhóm nên viết cách riêng trước:\n\n`
md += rows.filter((r) => !r.how && r.kind === 'thời gian/trạng thái').map((r) => `- \`${r.code}\` (${r.workflow})`).join('\n') + '\n'
// The demo route: the same steps as Admin › Demo data (db/demo/route.csv), as a table.
const route = fs
  .readFileSync(path.join(repo, 'backend/src/main/resources/db/demo/route.csv'), 'utf8')
  .split(/\r?\n/)
  .slice(1)
  .filter((l) => l.trim())
  .map((l) => l.split('|'))
const routeTable =
  '| # | Xuất phát / tua tới | Chuyện xảy ra | Mở màn hình nào | Kịch bản |\n|---|---|---|---|---|\n' +
  route
    .map((f) => {
      const where = f[1] === 'stage' ? `**Stage ${f[4]}**: ${f[6]}` : `Tới **${f[6]}** (kỳ ${f[2] === 'N' ? 'N' : 'N+1'})`
      return `| ${f[0]} | ${where} | ${esc(f[8])} | ${esc(f[10])} | ${f[11]} |`
    })
    .join('\n') +
  '\n'
md += fs
  .readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), 'demo-route.md'), 'utf8')
  .replace(/<!-- route:[^>]*-->/, routeTable)

const out = path.join(repo, 'docs/demo/exceptions.md')
fs.mkdirSync(path.dirname(out), { recursive: true })
fs.writeFileSync(out, md)
console.log(`${out}: ${rows.length} codes, ${written} with a written reproduction`)
