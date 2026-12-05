import { download, http, recordExport, stream } from './client'

/*
 * CampusStay API endpoints used by the web app. Paths are relative to VITE_API_BASE_URL.
 * The expected request and response shapes are listed in tools/postman/api-contract.md (repository root).
 *
 * Conventions
 *  - Lists return { items: [...], total } and accept page, pageSize, q and filters as query parameters.
 *  - Term- and Block-scoped lists take termId and block.
 *  - Money is in VND (integer); dates are ISO 8601 strings.
 */

const g = (path) => (query, opts) => http.get(path, query, opts)

export const api = {
  /* ---------------------------------------------------------------- Session and shared */
  auth: {
    /** Account email and CampusStay password: { email, password, remember }. */
    signIn: (body) => http.post('/auth/sign-in', body, { newSession: true }),
    /**
     * Google authorization code: { code, remember } from the popup, or { code, redirectUri, remember } after the redirect
     * flow when the popup was blocked (A-22). The server only accepts @fpt.edu.vn accounts.
     */
    google: (body) => http.post('/auth/google', body, { newSession: true }),
    signOut: () => http.post('/auth/sign-out'),
    me: g('/auth/me'),
    /** { locale: 'vi' | 'en' } → 204: the account's language for notifications, push and emails (ADR-25). */
    setLocale: (body) => http.put('/auth/me/locale', body),
    /** { email } → 204 whether or not the account exists. */
    forgotPassword: (body) => http.post('/auth/password/forgot', body),
    /** { token, newPassword } from a reset or invitation link → 204; every session of the user is signed out. */
    resetPassword: (body) => http.post('/auth/password/reset', body),
    /** { token } → 204 while a reset or invitation link works, else 400 LINK_INVALID (QA B30); nothing is used. */
    checkLink: (body) => http.post('/auth/password/check-link', body),
    /** { newPassword } → 204: the first password of an account created by Google sign-up (ADR-26). */
    setFirstPassword: (body) => http.post('/auth/password/set', body),
    /** { currentPassword, newPassword } → 204; the user's other sessions are signed out. */
    changePassword: (body) => http.post('/auth/password/change', body),
  },
  terms: {
    list: (opts) => http.get('/terms', undefined, opts),
  },
  /** What students read about a registration period (A-29): the board's card and a published Term's details. */
  registrationPeriods: {
    current: g('/registration-periods/current'),
    details: (termId, opts) => http.get(`/registration-periods/${termId}`, undefined, opts),
  },
  notifications: {
    list: g('/notifications'),
    markAllRead: () => http.post('/notifications/read-all'),
    markRead: (id) => http.post(`/notifications/${id}/read`),
  },
  /* ---------------------------------------------------------------- Student */
  me: {
    home: g('/students/me/home'),
    profile: g('/students/me/profile'),
    applications: g('/students/me/applications'),
    invoices: g('/students/me/invoices'),
    allocation: g('/students/me/allocation'),
    requests: g('/students/me/requests'),
    roommateInvitation: g('/students/me/roommate-invitation'),
    round2Offer: g('/students/me/round2-offer'),
    /** The sign-up form and verification status: { status, locked, note, form, options }. */
    verification: g('/students/me/verification'),
    /** { studentCode, name, gender, dateOfBirth, major, cohort, phone } → 204; Pending verification. */
    sendVerification: (body) => http.put('/students/me/verification', body),
    /** { room, status (Ready, Not ready, Not set), note, changedAt }; the code itself only through revealDoorCode. */
    doorCode: g('/students/me/door-code'),
    /** My data (Decree 13/2023, W3-D3): { noticeVersion, consent, consentCurrent, erasure }. */
    privacy: g('/students/me/privacy'),
    acceptPrivacy: (version) => http.post('/students/me/privacy/consent', { version }),
    exportData: () => download('/students/me/privacy/export', { fallbackName: 'my-data.json' }),
    /** { reason? } → { id, status }; 409 ERASURE_PENDING. */
    requestErasure: (body) => http.post('/students/me/privacy/erasure', body),
    /** { room, code, changedAt }; every view is written to the Audit Log. */
    revealDoorCode: () => http.post('/students/me/door-code/reveal'),
    furniture: g('/students/me/furniture'),
    reportFurniture: (body) => http.put('/students/me/furniture/report', body),
    /** { request: { id, status, requestedFor, deadline, reason, decisionReason, createdAt, source } | null, canRequest, checkInEnd, latestDay }. */
    lateCheckIn: g('/students/me/late-check-in'),
    /** multipart: reason, requestedFor (YYYY-MM-DD), evidence (JPEG, PNG or PDF) → { id } (spec §6.9). */
    requestLateCheckIn: (formData) => http.post('/students/me/late-check-in', formData),
    /** The bank account refunds are paid to: { holder, number, bank, updatedAt } (null fields until entered; A-62). */
    refundAccount: g('/students/me/refund-account'),
    saveRefundAccount: (body) => http.put('/students/me/refund-account', body),
    /**
     * My profile contacts: { email, phone, personalEmail, emergencyContacts: [{ id, name, relationship,
     * relationshipLabel, phone, primary }], maxEmergencyContacts, relationships: [{ value, label }] }.
     * Every change below answers with the same shape.
     */
    contacts: g('/students/me/contacts'),
    /** { phone, personalEmail } */
    saveContacts: (body) => http.put('/students/me/contacts', body),
    /** { name, relationship, phone } */
    addEmergencyContact: (body) => http.post('/students/me/contacts/emergency', body),
    updateEmergencyContact: (id, body) => http.put(`/students/me/contacts/emergency/${id}`, body),
    primaryEmergencyContact: (id) => http.post(`/students/me/contacts/emergency/${id}/primary`),
    removeEmergencyContact: (id) => http.delete(`/students/me/contacts/emergency/${id}`),
    /** The student's refunds (R-24): { items: [{ id, reason, rule, percent, paid, amount, status, createdAt, decidedAt, note }], total, pendingAmount }. */
    refunds: g('/students/me/refunds'),
    /** The dormitory board: announcements shown to the student now, pinned first (A-30). */
    board: g('/students/me/board'),
    /** The AI assistant (ADR-28, A-68): { enabled } — false when no model server is configured. */
    assistant: g('/students/me/assistant'),
    /** { messages: [{ role: 'user' | 'assistant', content }] } ending with the question → { reply }. */
    askAssistant: (body) => http.post('/students/me/assistant/chat', body),
    /** D6: the same question answered as it is written: onEvent(delta {text} | reset | done {reply, signature} | error {code, message}). */
    streamAssistant: (body, opts) => stream('/students/me/assistant/chat/stream', body, opts),
    /** Family Days of the student's Block (ADR-29, A-69): { resident, items }. */
    familyDays: g('/students/me/family-days'),
    familyDay: (id, opts) => http.get(`/students/me/family-days/${id}`, undefined, opts),
    /** { slotId, guests: [{ fullName, relationship, birthYear }] } → the Family Day with the registration and passes. */
    registerFamily: (id, body) => http.post(`/students/me/family-days/${id}/registration`, body),
    cancelFamily: (id) => http.post(`/students/me/family-days/${id}/registration/cancel`),
    /** A-71: { note? } → the student confirms their guests still inside after the time slot are safe. */
    confirmFamilySafety: (id, body) => http.post(`/students/me/family-days/${id}/registration/safety-confirmation`, body),
  },
  catalog: {
    /** Room Types, Room Classes, Term prices, deposit rate, Utility Deposit and form options for a Term. */
    get: g('/catalog'),
  },
  applications: {
    eligibility: g('/applications/eligibility'),
    checkRoommate: (body) => http.post('/applications/roommate-check', body),
    create: (body) => http.post('/applications', body),
    get: (id, opts) => http.get(`/applications/${id}`, undefined, opts),
    cancel: (id, body) => http.post(`/applications/${id}/cancel`, body),
    /** A waitlisted Application: leave the waitlist → { applicationId, refund }; the whole Deposit is refunded (A-61). */
    withdraw: (id) => http.post(`/applications/${id}/withdraw`),
    toRound2: (id, body) => http.post(`/applications/${id}/round2`, body),
    // Back office
    list: g('/applications'),
    /** Staff decision on one Application: { decision: 'Approved'|'Rejected', note } (note required when rejecting). */
    review: (id, body) => http.post(`/applications/${id}/review`, body),
    /** A Manager takes a Submitted Application into review (QA B08) → the review detail. */
    startReview: (id) => http.post(`/applications/${id}/start-review`),
    /** Staff decision on several Applications: { ids, decision }. */
    bulkReview: (body) => http.post('/applications/bulk-review', body),
  },
  roommateInvitations: {
    respond: (id, body) => http.post(`/roommate-invitations/${id}/respond`, body),
  },
  round2Offers: {
    respond: (id, body) => http.post(`/round2-offers/${id}/respond`, body),
  },
  maintenance: {
    /** Form options (categories, locations, priorities, staff). */
    options: g('/maintenance-requests/options'),
    /** Admin-configured priority and severity levels with their Vietnamese names and colours. */
    levels: g('/maintenance-requests/levels'),
    /** Staff, Managers, Admins: every level with its criteria and what gives a request each one (read only). */
    levelGuide: g('/maintenance-requests/level-guide'),
    /** Student or Staff creates a request (multipart: fields + photos[]). */
    create: (formData) => http.post('/maintenance-requests', formData),
    get: (id, opts) => http.get(`/maintenance-requests/${id}`, undefined, opts),
    /** Student confirms the fix or reopens: { fixed, comment }. */
    confirm: (id, body) => http.post(`/maintenance-requests/${id}/confirm`, body),
    withdraw: (id) => http.post(`/maintenance-requests/${id}/withdraw`),
    // Back office
    list: g('/maintenance-requests'),
    update: (id, body) => http.patch(`/maintenance-requests/${id}`, body),
    addUpdate: (id, body) => http.post(`/maintenance-requests/${id}/updates`, body),
  },
  /* ---------------------------------------------------------------- Term transition (Change Spec v2 phase 6) */
  /** Extension and end of stay (spec §6.10). */
  stay: {
    /** { terms, reason } → { id, status, automatic, note }. */
    extend: (body) => http.post('/students/me/stay/extension', body),
    /** { reason } → { id, status, automatic, note }: the Bed kept for the next Term is released. */
    end: (body) => http.post('/students/me/stay/end', body),
    requests: g('/stay-requests'),
    decide: (id, body) => http.post(`/stay-requests/${id}/decision`, body),
  },
  /** Every open next-Term request of a window, decided in bulk: { items: [{ kind, id }], decision, reason }. */
  nextTermRequests: {
    list: g('/next-term-requests'),
    decide: (body) => http.post('/next-term-requests/decision', body),
  },
  renewals: {
    /** Terms with a requests window. */
    list: g('/renewals'),
    /** Milestones, counts, open requests, reconciliation, Beds of new students. */
    overview: g('/renewals/overview'),
    /** Manager: preview with blockers, then issue the next-Term fees: { termId }. */
    fees: g('/next-term-fees'),
    issueFees: (body) => http.post('/next-term-fees/issue', body),
    /** Leavers, movers and Rooms whose residents change between two Terms. */
    turnover: g('/turnover'),
  },
  /** Operational moves during a Term (spec §6.13): nothing is charged. */
  operationalMoves: {
    /** { allocationId } or { q: student code } → the student, free Beds, reasons. */
    options: g('/operational-moves/options'),
    move: (body) => http.post('/operational-moves', body),
    list: g('/operational-moves'),
  },
  /** Enrollment reconciliation of a Term (spec §6.12). */
  reconciliations: {
    overview: g('/reconciliations'),
    template: (kind) => download('/reconciliations/template', { query: { kind }, fallbackName: `${kind}-template.csv` }),
    /** Multipart: termId, kind (enrolled | leavers), file → the run with its items. */
    upload: (formData) => http.post('/reconciliations', formData),
    get: (id, opts) => http.get(`/reconciliations/${id}`, undefined, opts),
    /** { outcome: Not enrolled | Enrolled, note } → the item. */
    resolve: (id, itemId, body) => http.post(`/reconciliations/${id}/items/${itemId}/resolve`, body),
  },
  roomChanges: {
    /** Student form options: the next-Term Bed, Room Types/Classes, the next Term's prices, the window, reasons. */
    options: g('/room-changes/options'),
    create: (body) => http.post('/room-changes', body),
    // Back office
    list: g('/room-changes'),
    matchingBeds: (id, opts) => http.get(`/room-changes/${id}/matching-beds`, undefined, opts),
    decide: (id, body) => http.post(`/room-changes/${id}/decision`, body),
  },
  swaps: {
    /** Student: invite a specific Student to swap. Body { studentCode, reason }. */
    create: (body) => http.post('/swaps', body),
    board: g('/swap-board'),
    savePost: (body) => http.put('/swap-board/my-post', body),
    requestPost: (postId) => http.post(`/swap-board/posts/${postId}/request`),
    invitation: (id, opts) => http.get(`/swap-invitations/${id}`, undefined, opts),
    respond: (id, body) => http.post(`/swap-invitations/${id}/respond`, body),
    // Back office
    list: g('/swaps'),
    decide: (id, body) => http.post(`/swaps/${id}/decision`, body),
  },
  invoices: {
    get: (id, opts) => http.get(`/invoices/${id}`, undefined, opts),
    /** VietQR image (when a bank account is configured), the claim state and canClaim (ADR-22). */
    payment: (id, opts) => http.get(`/invoices/${id}/payment`, undefined, opts),
    refreshQr: (id) => http.post(`/invoices/${id}/payment/refresh`),
    receipt: (id) => download(`/invoices/${id}/receipt`, { fallbackName: `receipt-${id}.pdf` }),
    /** "I have transferred" { reference? } → { status, claimedAt, reference, rejected, lastRejection }. */
    claim: (id, body) => http.post(`/invoices/${id}/claim`, body),
  },

  /* ---------------------------------------------------------------- Back office */
  assignment: {
    runs: g('/assignment-runs'),
    start: (body) => http.post('/assignment-runs', body),
    /** Proposal of a run, one Block (or the waitlist) at a time. */
    proposal: (runId, query, opts) => http.get(`/assignment-runs/${runId}/proposal`, query, opts),
    conflict: (runId, applicationId, opts) => http.get(`/assignment-runs/${runId}/conflicts/${applicationId}`, undefined, opts),
    resolveConflict: (runId, applicationId, body) => http.post(`/assignment-runs/${runId}/conflicts/${applicationId}/resolve`, body),
    /** A Manager commits a Block: { block }. Allocations, Balance Invoices and notifications follow at once (ADR-19, C-38). */
    commit: (runId, body) => http.post(`/assignment-runs/${runId}/commit`, body),
    /** The Term's rounds (A-84): { items: [{ round, closesAt, deadline, publishedAt, runStatus }] }. */
    rounds: (termId, opts) => http.get('/assignment-rounds', { termId }, opts),
    /** A Manager publishes a round (A-84) → { placed, notPlaced, cancelled, late }. */
    publishRound: (termId, round) => http.post(`/assignment-rounds/${termId}/${round}/publish`, {}),
    /**
     * Who Round 2 reached (A-58): { termId, status (Pending, Accepted, Declined, Expired, Withdrawn, No offer), q, page,
     * pageSize } → { items: [{ id, applicationId, studentName, studentCode, requested, status, offeredAt, expiresAt,
     * respondedAt, options: [{ block, roomTypeName, roomClassName, termPrice, difference, chosen }] }], total, counts }.
     */
    round2Offers: g('/round2/offers'),
  },
  inventory: {
    structure: g('/inventory/structure'),
    /** Rooms and Beds on one floor. */
    floor: g('/inventory/rooms'),
    /** Every floor of a Block at once: { items: [{ floor, data }] }. */
    floors: g('/inventory/floors'),
    room: (code, opts) => http.get(`/inventory/rooms/${code}`, undefined, opts),
    setOutOfService: (code, body) => http.post(`/inventory/rooms/${code}/out-of-service`, body),
    backInService: (code) => http.post(`/inventory/rooms/${code}/back-in-service`),
    /** multipart file (CSV or XLSX, a column of Room codes) → { rooms: [{ code, block, floor }], unknown: [code] }. */
    roomCodes: (formData) => http.post('/inventory/room-codes', formData),
    /** The Room panel: its Room Class in the Term and the next one, furniture conformance, items, door code state. */
    details: (code, query, opts) => http.get(`/inventory/rooms/${code}/details`, query, opts),
    /** The Room hub: { details, sections: { residents, meterReadings, maintenance, inspections } } (spec §11.3). */
    hub: (code, query, opts) => http.get(`/inventory/rooms/${code}/hub`, query, opts),
    /** Room Classes per Term (ADR-24): { termId, block, floor, roomClassId, match, q, page, pageSize }. */
    roomClasses: g('/inventory/room-classes'),
    /** { termId, rooms: [code], roomClassId } → { changed, unchanged }; Managers, Terms not started only. */
    setRoomClass: (body) => http.put('/inventory/room-classes', body),
  },
  furniture: {
    list: g('/furniture'),
    get: (id, opts) => http.get(`/furniture/${id}`, undefined, opts),
    /** Managers: { typeId, block, room?, quantity, note? } → { assetCodes }. */
    register: (body) => http.post('/furniture', body),
    /** { status?, note?, reason? } → the item. */
    update: (id, body) => http.put(`/furniture/${id}`, body),
    moves: g('/furniture/moves'),
    /** ?block → { rows: [{ block, typeId, type, typeVi, category, use, unitPrice, inStore, inRooms, broken, plannedMoves, storeValue }], totals, blocks }. */
    stock: g('/furniture/stock'),
    /** { items: [id], toRoom? | toStore? (Block code), reason, planned } → { moved, planned }. */
    move: (body) => http.post('/furniture/moves', body),
    finishMove: (id) => http.post(`/furniture/moves/${id}/done`),
    cancelMove: (id) => http.post(`/furniture/moves/${id}/cancel`),
  },
  doorCodes: {
    list: g('/door-codes'),
    /** { code? } (6 digits; blank = random) → { room, code }. */
    propose: (room, body) => http.post(`/door-codes/${room}`, body),
    confirm: (room) => http.post(`/door-codes/${room}/confirm`),
    cancel: (room) => http.post(`/door-codes/${room}/cancel`),
    /** { room, active, proposed }; every view is written to the Audit Log. */
    reveal: (room) => http.post(`/door-codes/${room}/reveal`),
    /** multipart file (CSV room,code) → { proposed }. */
    import: (formData) => http.post('/door-codes/import', formData),
  },
  desk: {
    /** Today's check-in numbers and recent check-ins. */
    checkInToday: g('/check-in/today'),
    /** Find a student by code, name or QR pass payload. */
    checkInLookup: g('/check-in/lookup'),
    /** The student of an approved late check-in arrived early: { termId, studentCode } → { student }. */
    lateArrival: (body) => http.post('/check-in/late-arrival', body),
    checkIn: (body) => http.post('/check-in', body),
    // Reminds students to file the check-in inventory: studentCodes, or every one of the Blocks still to file.
    checkInReminders: (body) => http.post('/check-in/reminders', body),
    /** Multipart studentCode, reason, requestedFor (YYYY-MM-DD), termId?, evidence? → { id }; the Block Manager decides it. */
    recordLateCheckIn: (formData) => http.post('/late-check-ins', formData),
    checkOutList: g('/check-out'),
    /** By Allocation id: the student code is personal data and never goes into a URL. */
    checkOutDetail: (allocationId, opts) => http.get(`/check-out/${allocationId}`, undefined, opts),
    /** The same detail with the settlement estimated from readings typed at the desk ({ electricity, water }), not saved. */
    checkOutEstimate: (allocationId, readings, opts) => http.get(`/check-out/${allocationId}`, readings, opts),
    checkOut: (allocationId, body) => http.post(`/check-out/${allocationId}`, body),
    /** Final meter readings Room by Room (spec §6.16): { items: [{ room, students, electricity, water }] }. */
    roomReadings: g('/check-out/readings'),
    /** { readings: [{ room, electricity, water }] } → { rooms, students, problems: [{ line, room, message }] }. */
    saveRoomReadings: (scope, body) => http.put(`/check-out/readings?${new URLSearchParams(Object.entries(scope).filter(([, v]) => v != null && v !== ''))}`, body),
    roomReadingsTemplate: (scope) => download('/check-out/readings/template', { query: scope, fallbackName: 'check-out-readings.csv' }),
    /** multipart file (the template filled in, CSV or XLSX) → like saveRoomReadings. */
    uploadRoomReadings: (scope, formData) => http.post(`/check-out/readings?${new URLSearchParams(Object.entries(scope).filter(([, v]) => v != null && v !== ''))}`, formData),
  },
  meters: {
    periods: g('/meter-periods'),
    list: (periodId, query, opts) => http.get(`/meter-periods/${periodId}/readings`, query, opts),
    /** One Room with its split preview. */
    room: (periodId, room, opts) => http.get(`/meter-periods/${periodId}/readings/${room}`, undefined, opts),
    save: (periodId, room, body) => http.put(`/meter-periods/${periodId}/readings/${room}`, body),
    confirm: (periodId, room) => http.post(`/meter-periods/${periodId}/readings/${room}/confirm`),
    /** The period's Rooms with their previous values, to fill in Excel (A-59). */
    template: (periodId, label) => download(`/meter-periods/${periodId}/template`, { fallbackName: `meter-readings-${label ?? periodId}.csv` }),
    /** multipart file: the template filled in (XLSX or CSV) → { imported, skipped }; blank lines are Rooms read later. */
    import: (periodId, formData) => http.post(`/meter-periods/${periodId}/import`, formData),
    close: (periodId) => http.post(`/meter-periods/${periodId}/close`),
  },
  inspections: {
    /** ?block&room&q&page&pageSize → { items: [{ runId, room, block, floor, name, kind, status, inspectedAt, inspector, failed, submitted, submittedAt }], total }: every finished Room report. */
    reports: g('/inspection-reports'),
    // Staff runs
    current: g('/inspection-runs/current'),
    /** ?block → { items: [run view + status Open | Submitted, block, mine, overdue] }: open runs, then the ones sent lately. */
    runs: g('/inspection-runs'),
    /** One run by its code → { run: run view } (the Block's Staff may read another's run, read only). */
    run: (runId, opts) => http.get(`/inspection-runs/${runId}`, undefined, opts),
    /** multipart: photo, itemId ("furniture-<id>"; none = the meters) → { id, itemId, url }. */
    addPhoto: (runId, room, formData) => http.post(`/inspection-runs/${runId}/rooms/${room}/photos`, formData),
    upcoming: g('/inspection-runs/upcoming'),
    rooms: (runId, query, opts) => http.get(`/inspection-runs/${runId}/rooms`, query, opts),
    saveRoom: (runId, room, body) => http.put(`/inspection-runs/${runId}/rooms/${room}`, body),
    /** itemId "furniture-<id>" → { items: [{ id, assetCode, type, typeVi, condition, note, block }] }: free store items of its type. */
    spares: (runId, room, itemId, opts) => http.get(`/inspection-runs/${runId}/rooms/${room}/spares`, { itemId }, opts),
    unreachable: (runId, room) => http.post(`/inspection-runs/${runId}/rooms/${room}/unreachable`),
    reopenRoom: (runId, room) => http.post(`/inspection-runs/${runId}/rooms/${room}/reopen`),
    /** { confirmed: true } once the inspector reviewed the results and committed to them. */
    submit: (runId, body) => http.post(`/inspection-runs/${runId}/submit`, body),
    // Manager schedules
    schedules: g('/inspection-schedules'),
    createSchedule: (body) => http.post('/inspection-schedules', body),
    updateSchedule: (id, body) => http.put(`/inspection-schedules/${id}`, body),
    // A run of an active schedule now (its next date stays) → { runId, rooms }.
    runScheduleNow: (id) => http.post(`/inspection-schedules/${id}/run`, {}),
    // Admin checklists
    checklists: g('/inspection-checklists'),
    createChecklist: (body) => http.post('/inspection-checklists', body),
    publishChecklist: (id, body) => http.post(`/inspection-checklists/${id}/publish`, body),
    archiveChecklist: (id) => http.post(`/inspection-checklists/${id}/archive`),
    renameChecklist: (id, body) => http.put(`/inspection-checklists/${id}`, body),
    restoreChecklist: (id) => http.post(`/inspection-checklists/${id}/restore`),
    deleteChecklist: (id) => http.delete(`/inspection-checklists/${id}`),
  },
  approvals: {
    summary: g('/approvals/summary'),
    /** The Block proposal waiting for the Manager. */
    lateCheckIns: g('/late-check-ins'),
    decideLateCheckIn: (id, body) => http.post(`/late-check-ins/${id}/decision`, body),
  },
  finance: {
    summary: g('/finance/summary'),
    refunds: g('/refunds'),
    decideRefund: (id, body) => http.post(`/refunds/${id}/decision`, body),
    /** Approved → Paid after the bank transfer: { reference, note? } (BE-APP-BIL-03). */
    markRefundPaid: (id, body) => http.post(`/refunds/${id}/paid`, body),
    /** W3-D4: { refundId, amount, status, content, bank: { bin, name, holder, accountNumber }, qr: { image } }; 409 NO_REFUND_ACCOUNT, REFUND_CLOSED. */
    refundPayment: (id, opts) => http.get(`/refunds/${id}/payment`, undefined, opts),
    /** R-19: in-app and push reminder to enter the refund bank account → { remindedAt }. */
    remindAccount: (id) => http.post(`/refunds/${id}/account-reminder`),
    overdue: g('/finance/overdue'),
    remind: (body) => http.post('/finance/reminders', body),
    invoices: g('/invoices'),
    /** Admin Financial Report. */
    report: g('/reports/financial'),
  },
  students: {
    /** Manager › Students (Staff: residents of their Blocks): q, verification, enrollment, gender, cohort, resident, block. */
    list: g('/student-accounts'),
    /** The student hub: profile, account, verification, residence, sections, history, actions. */
    hub: (id, opts) => http.get(`/student-accounts/${id}`, undefined, opts),
    edit: (id, body) => http.put(`/student-accounts/${id}`, body),
    verify: (id) => http.post(`/student-accounts/${id}/verify`),
    /** { reason } → 204: the account is locked and the reason shown at sign-in. */
    reject: (id, body) => http.post(`/student-accounts/${id}/reject`, body),
    lock: (id, body) => http.post(`/student-accounts/${id}/lock`, body),
    unlock: (id) => http.post(`/student-accounts/${id}/unlock`),
  },
  /** Managers: erasure requests (W3-D3). */
  privacy: {
    requests: g('/privacy/erasure-requests'),
    /** { decision: 'Approved'|'Rejected', note } → 204; 409 ERASURE_HAS_ALLOCATION / ERASURE_OPEN_INVOICE / ERASURE_OPEN_REFUND. */
    decide: (id, body) => http.post(`/privacy/erasure-requests/${id}/decision`, body),
  },
  studentImports: {
    history: g('/student-imports'),
    template: () => download('/student-imports/template', { fallbackName: 'student-list-template.csv' }),
    /** Multipart file (CSV or XLSX) → the preview. */
    upload: (formData) => http.post('/student-imports', formData),
    get: (id, query, opts) => http.get(`/student-imports/${id}`, query, opts),
    /** { markMissingNotEnrolled } → the applied import with its result. */
    confirm: (id, body) => http.post(`/student-imports/${id}/confirm`, body),
  },
  staffAccounts: {
    list: g('/staff-accounts'),
    /** { name, email, title?, blocks: [codes] } → { id }; the invitation email is sent. */
    create: (body) => http.post('/staff-accounts', body),
    /** { name?, title?, blocks?, status? } → the updated item. */
    update: (id, body) => http.put(`/staff-accounts/${id}`, body),
    resendInvitation: (id) => http.post(`/staff-accounts/${id}/invitation`),
  },
  weekSchedule: {
    /** { block? } → { start, end, sentBlocks, pendingBlocks, sentAt, sentBy, reminderDay, reminderHour }: next week's handover. */
    next: g('/week-schedule'),
    /** { block? } → { start, notified, blocks }: tells every Staff member of the Blocks their shifts. */
    send: (body) => http.post('/week-schedule/send', body),
    /** { block?, week? (any day; default next week) } → { start, end, editable, nextWeek, staff: [{ id, name, title, blocks, shifts, planned }], sentBlocks, pendingBlocks, sentAt, sentBy, reminderDay, reminderHour }. */
    plan: g('/week-schedule/plan'),
    /** Plans one Staff member's week: { shifts } → { shifts }. */
    setWeek: (staffId, week, body) => http.put(`/week-schedule/plan/${staffId}`, body, { query: { week } }),
    /** The week follows the default weekly shifts again. */
    resetWeek: (staffId, week) => http.delete(`/week-schedule/plan/${staffId}`, { query: { week } }),
    /** Staff: { thisWeek: { start, end, sent, shifts }, nextWeek: { start, end, sent, shifts|null }, inShift, shiftToday }. */
    mine: g('/week-schedule/me'),
  },
  blockStaff: {
    /** The signed-in Staff member's or Manager's own { id, onDuty, handles, blocks, open, resolved7d } (A-60). */
    me: g('/block-staff/me'),
    list: g('/block-staff'),
    /** { shifts: [{ weekday 1-7, start 'HH:mm', end 'HH:mm' }] } → the same: replaces a Staff member's weekly shifts. */
    setShifts: (id, body) => http.put(`/block-staff/${id}/shifts`, body),
    /** { block?, staffId?, flagged?, from?, to?, page?, pageSize? } → { items, total, summary, staffOptions }. */
    activity: g('/staff-activity'),
    /** { handles }: what the person handles. Duty follows sign-in. */
    update: (id, body) => http.put(`/block-staff/${id}`, body),
    /** The person's open work → { items: [{ type, id, code, title, roomCode, status, openedAt, dueAt, overdue, link }], total }. */
    work: (id, opts) => http.get(`/block-staff/${id}/work`, undefined, opts),
    /** { items: [{ type, id }], toStaffId, note } → { moved }: all or none. */
    reassign: (id, body) => http.post(`/block-staff/${id}/work/reassign`, body),
  },
  routing: {
    get: g('/routing-rules'),
    save: (id, body) => http.put(`/routing-rules/${id}`, body),
    create: (body) => http.post('/routing-rules', body),
    saveTimers: (body) => http.put('/routing-rules/timers', body),
  },
  escalations: {
    list: g('/escalations'),
    act: (id, body) => http.post(`/escalations/${id}/actions`, body),
  },
  blockSettings: {
    get: g('/block-settings'),
    save: (body) => http.put('/block-settings', body),
  },
  reports: {
    /** Manager Block Reports (weekly check-ins). */
    block: g('/reports/block'),
    /** Admin Occupancy Report. */
    occupancy: g('/reports/occupancy'),
  },
  /** Payment claims (ADR-22): the Managers' queue; each Invoice is confirmed or rejected on its own. */
  paymentClaims: {
    list: g('/payment-claims'),
    /** The transfer receipt of an open claim (multipart: receipt) → { name, size, url } (R-23). */
    attachReceipt: (invoiceId, formData) => http.post(`/payment-claims/${invoiceId}/receipt`, formData),
    /** { invoiceIds } → { confirmed, amount, skipped: [{ invoiceId, reason }] }; claims without a receipt are skipped. */
    confirm: (body) => http.post('/payment-claims/confirm', body),
    /** { invoiceIds, reason } → { rejected, cancelled, skipped }. */
    reject: (body) => http.post('/payment-claims/reject', body),
  },
  /** Terminations of stays (spec §6.15): Managers start and cancel them, Staff read their Blocks'. */
  terminations: {
    list: g('/terminations'),
    /** { studentCode, reason: 'Manager decision' | 'Not enrolled', note } → { id, moveOutBy }. */
    start: (body) => http.post('/terminations', body),
    cancel: (id, body) => http.post(`/terminations/${id}/cancel`, body),
  },
  /** Family Day (ADR-29, A-69): Managers organise it for a Block; its Staff run the visitor desk. */
  familyDays: {
    list: g('/family-days'),
    get: (id, opts) => http.get(`/family-days/${id}`, undefined, opts),
    /** { block, title, description, area, registrationOpensAt, registrationClosesAt, maxGuests, slots: [{ startsAt, endsAt, capacity }] }. */
    create: (body) => http.post('/family-days', body),
    update: (id, body) => http.put(`/family-days/${id}`, body),
    publish: (id) => http.post(`/family-days/${id}/publish`),
    cancel: (id, body) => http.post(`/family-days/${id}/cancel`, body),
    close: (id, body) => http.post(`/family-days/${id}/close`, body),
    registrations: (id, query, opts) => http.get(`/family-days/${id}/registrations`, query, opts),
    cancelRegistration: (id, body) => http.post(`/family-day-registrations/${id}/cancel`, body),
    visitors: (id, query, opts) => http.get(`/family-days/${id}/visitors`, query, opts),
    /** { token } from the pass → { visitor, familyDayTitle, canCheckIn, canCheckOut, problem }; changes nothing. */
    verify: (body) => http.post('/family-day-visitors/verify', body),
    checkIn: (id, body) => http.post(`/family-day-visitors/${id}/check-in`, body),
    checkOut: (id, body) => http.post(`/family-day-visitors/${id}/check-out`, body),
    /** A-71: one notification to every student whose guests are inside after their time slot → { students, guests }. */
    remindOverdue: (id) => http.post(`/family-days/${id}/overdue-reminders`),
    /** A-71: Family Day statistics (Staff of the Block, Managers, Admin). */
    stats: (id, opts) => http.get(`/family-days/${id}/stats`, undefined, opts),
    /** A-71: Family Days that are over, with their figures and the totals: { totals, items }. */
    overview: g('/family-day-stats'),
  },
  payments: {
    list: g('/payments'),
    /** A Manager confirms one Invoice (multipart: reference?, receipt?): its claim, or a transfer not claimed yet. */
    confirm: (invoiceId, formData) => http.post(`/payments/${invoiceId}/confirm`, formData),
    /** A transfer that does not pay the Invoice is refunded in full (multipart: received, reference, receipt): { refundId }. */
    returnTransfer: (invoiceId, formData) => http.post(`/payments/${invoiceId}/return`, formData),
  },
  /** Vietnamese banks a refund can go to (R-22): [{ bin, shortName, name }]. */
  banks: g('/banks'),
  /** The work waiting for the caller, most urgent first: { at, items: [{ kind, link, count, overdue, dueSoon, oldestAt }] }. */
  workSummary: (opts) => http.get('/work/summary', undefined, opts),
  dashboards: {
    staff: g('/dashboards/staff'),
    manager: g('/dashboards/manager'),
    admin: g('/dashboards/admin'),
    /** A published Term: milestones, Applications by status, places, Deposits and Balances (A-32). */
    term: g('/dashboards/term'),
  },
  /** Registration-period requests (A-28): Managers send them; Managers and the Admin read and comment; the Admin answers. */
  termRequests: {
    list: g('/term-requests'),
    defaults: g('/term-requests/defaults'),
    get: (id, opts) => http.get(`/term-requests/${id}`, undefined, opts),
    create: (body) => http.post('/term-requests', body),
    update: (id, body) => http.put(`/term-requests/${id}`, body),
    comment: (id, body) => http.post(`/term-requests/${id}/comments`, body),
    /** { status: In progress | Needs changes | Rejected, note } */
    decide: (id, body) => http.post(`/term-requests/${id}/decision`, body),
  },
  /** Announcements to students (A-30): Staff for the residents of their Blocks, Managers and the Admin for anyone. */
  announcements: {
    list: g('/announcements'),
    options: g('/announcements/options'),
    create: (body) => http.post('/announcements', body),
    /** { pinned?, shownUntil?, end? } */
    change: (id, body) => http.put(`/announcements/${id}`, body),
  },

  /* ---------------------------------------------------------------- Admin configuration */
  admin: {
    terms: {
      list: g('/admin/terms'),
      publish: (id, body) => http.post(`/admin/terms/${id}/publish`, body),
      /** The wizard (A-27): { name, stayStart, stayEnd, requestId? } → { id } (a Draft, or the request's Draft). */
      createDraft: (body) => http.post('/admin/terms/drafts', body),
      wizard: (id, opts) => http.get(`/admin/terms/${id}/wizard`, undefined, opts),
      /** step: general | timeline | rooms | prices | rules | information. */
      saveStep: (id, step, body) => http.put(`/admin/terms/${id}/wizard/${step}`, body),
    },
    roomTypes: {
      list: g('/admin/room-types'),
      create: (body) => http.post('/admin/room-types', body),
      update: (id, body) => http.put(`/admin/room-types/${id}`, body),
    },
    roomClasses: {
      list: g('/admin/room-classes'),
      create: (body) => http.post('/admin/room-classes', body),
      update: (id, body) => http.put(`/admin/room-classes/${id}`, body),
    },
    /** Deposit, refund rules and penalties. */
    fees: { get: g('/admin/fees'), save: (body) => http.put('/admin/fees', body) },
    /** Utility billing and Utility Deposit. */
    utility: { get: g('/admin/utility'), save: (body) => http.put('/admin/utility', body) },
    eligibility: { get: g('/admin/eligibility'), save: (body) => http.put('/admin/eligibility', body) },
    matching: {
      get: g('/admin/matching'),
      save: (body) => http.put('/admin/matching', body),
      /** Dry run with unsaved settings; nothing is allocated. */
      preview: (body) => http.post('/admin/matching/preview', body),
    },
    system: { get: g('/admin/system-parameters'), save: (body) => http.put('/admin/system-parameters', body) },
    /** D2: { checkedAt, jobs: [{ job, lastStartedAt, lastFinishedAt, ok, running, errorClass, errorCode, failedLast24h }], serverErrorsLastHour, uploads: { files, bytes }, emailOutbox: { pending, failed, oldestPendingAt } }. */
    health: g('/admin/system/health'),
    /** Demo servers only (DEMO_TOOLS=true): reset to a stage, sample files made from the stage loaded now. */
    demo: {
      status: g('/admin/demo'),
      reset: (body) => http.post('/admin/demo/reset', body),
      /** Demo clock: GET status and milestones; POST { to, confirm: 'TUA' } moves it forward and runs the jobs. */
      clock: g('/admin/demo/clock'),
      jump: (body) => http.post('/admin/demo/clock', body),
      /** The scenario accounts with their live records: { items: [{ scenario, account, role, records }] }. */
      accounts: g('/admin/demo/accounts'),
      file: (kind, name) => download(`/admin/demo/files/${kind}`, { fallbackName: name }),
    },
    /** Settings grouped by subject (A-31): deadlines, refunds, stay. PUT { values: { key: value } }. */
    settings: (group) => ({
      get: (query, opts) => http.get(`/admin/settings/${group}`, query, opts),
      save: (body) => http.put(`/admin/settings/${group}`, body),
    }),
    templates: {
      list: g('/admin/notification-templates'),
      save: (key, body) => http.put(`/admin/notification-templates/${key}`, body),
      test: (key, body) => http.post(`/admin/notification-templates/${key}/test`, body),
    },
    emails: {
      options: g('/admin/emails/options'),
      /** Recipient count and a preview for the first recipient. */
      preview: (body) => http.post('/admin/emails/preview', body),
      send: (body) => http.post('/admin/emails', body),
    },
    buildings: {
      list: g('/admin/buildings'),
      createBlock: (body) => http.post('/admin/buildings', body),
      updateBlock: (id, body) => http.put(`/admin/buildings/${id}`, body),
      bulkRooms: (id, body) => http.post(`/admin/buildings/${id}/rooms/bulk`, body),
      floorRooms: (id, floor, opts) => http.get(`/admin/buildings/${id}/floors/${floor}/rooms`, undefined, opts),
    },
    /** Admin › Maintenance levels: priority levels, severity levels and priority rules. */
    maintenanceLevels: {
      get: g('/admin/maintenance-levels'),
      setPriorities: (body) => http.put('/admin/maintenance-levels/priorities', body),
      setSeverities: (body) => http.put('/admin/maintenance-levels/severities', body),
      setRules: (body) => http.put('/admin/maintenance-levels/rules', body),
      setSigns: (body) => http.put('/admin/maintenance-levels/signs', body),
    },
    furnitureTypes: {
      list: g('/admin/furniture-types'),
      create: (body) => http.post('/admin/furniture-types', body),
      update: (id, body) => http.put(`/admin/furniture-types/${id}`, body),
    },
    /** The share of the real price each condition level is still worth: PUT { items: [{ code, percent }] }. */
    furnitureConditions: {
      save: (body) => http.put('/admin/furniture-conditions', body),
    },
    /** What furniture each Room Class requires: PUT { items: [{ typeId, quantity }] } replaces a class's list. */
    requirements: {
      list: g('/admin/room-class-requirements'),
      save: (roomClassId, body) => http.put(`/admin/room-class-requirements/${roomClassId}`, body),
    },
    users: {
      list: g('/admin/users'),
      invite: (body) => http.post('/admin/users', body),
      update: (id, body) => http.put(`/admin/users/${id}`, body),
      permissions: g('/admin/permissions'),
    },
    auditLog: g('/admin/audit-log'),
  },

  /* ---------------------------------------------------------------- Room handover (check-in inventory, check-out furniture) */
  handover: {
    /** The student's check-in inventory: { status, checks, items, dueAt, toAgree, … } (never the Room's record). */
    mine: g('/students/me/handover'),
    start: () => http.post('/students/me/handover/start'),
    /** { items: [{ itemId, condition, note }], electricity, water } → the view. */
    save: (body) => http.put('/students/me/handover', body),
    /** multipart: photo, itemId (none = the meters) → { id, url }. */
    addPhoto: (formData) => http.post('/students/me/handover/photos', formData),
    removePhoto: (id) => http.delete(`/students/me/handover/photos/${id}`),
    submit: (body) => http.post('/students/me/handover/submit', body),
    agree: (body) => http.post('/students/me/handover/agree', body),
    late: (body) => http.post('/students/me/handover/late', body),
    /** Staff: inventories of their Blocks (status To review, Verifying, Draft, Final, Late report, All). */
    list: g('/handovers'),
    detail: (id, opts) => http.get(`/handovers/${id}`, undefined, opts),
    confirm: (id, body) => http.post(`/handovers/${id}/confirm`, body),
    visit: (id, body) => http.post(`/handovers/${id}/visit`, body),
    verification: (id, body) => http.put(`/handovers/${id}/verification`, body),
    cancel: (id, body) => http.post(`/handovers/${id}/cancel`, body),
    acceptLate: (id, body) => http.post(`/handovers/${id}/late`, body),
    /** → { items: [{ id, assetCode, type, typeVi, condition, note, block, planned }] }: the Block store's spares of the item's type. */
    spares: (id, itemId, opts) => http.get(`/handovers/${id}/items/${itemId}/spares`, undefined, opts),
    /** { spareId } → detail: Staff bring the spare into the Room in the Missing (Damaged) item's place; the item gets a request. */
    replace: (id, itemId, body) => http.post(`/handovers/${id}/items/${itemId}/replace`, body),
  },
  checkOutFurniture: {
    view: (allocationId, opts) => http.get(`/check-outs/${allocationId}/furniture`, undefined, opts),
    /** { items: [{ itemId, condition, note, amount, overrideReason, managerReview }], studentPresent }. */
    record: (allocationId, body) => http.put(`/check-outs/${allocationId}/furniture`, body),
    /** Staff answer a student's disagreement after checking again: { answer }; the student is asked to agree. */
    answerDispute: (allocationId, body) => http.post(`/check-outs/${allocationId}/dispute/answer`, body),
    reviews: g('/check-out-reviews'),
    decide: (allocationId, itemId, body) => http.post(`/check-out-reviews/${allocationId}/${itemId}`, body),
    /** Shared damage the student declined (owner decision 25/11/2026): { keep, note }. */
    decideClaim: (claimId, body) => http.post(`/check-out-reviews/claims/${claimId}`, body),
    mine: g('/students/me/check-out'),
    agree: () => http.post('/students/me/check-out/agree'),
    /** The student's meter readings before check-out: { electricity, water } (a photo of the meters first, taken in the app). */
    saveMeters: (body) => http.put('/students/me/check-out/meters', body),
    /** Submits the check-out declaration: every item and the meters with a photo; final after this. */
    submit: () => http.post('/students/me/check-out/submit'),
    /** The student does not agree: { itemIds, reason }; the Staff member who recorded the charges answers. */
    dispute: (body) => http.post('/students/me/check-out/dispute', body),
    answerClaim: (id, body) => http.post(`/students/me/damage-claims/${id}`, body),
  },

  exports: {
    /** Server-side exports (CSV/XLSX). `report` names the export, e.g. "maintenance", "occupancy". */
    download: (report, query, fallbackName) => download(`/exports/${report}`, { query, fallbackName }),
    /** Records an export the browser builds itself (an XLSX workbook): same permission check and Audit Log entry. */
    record: (report, query) => recordExport(`/exports/${report}`, { query }),
  },
}
