# Late check-in (R9) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** PR 6 of the self-service check-out spec: R9. An approved late check-in moves the deadline to `checkInEnd` + `late_check_in.max_days`; nobody chooses the date.

**Architecture:** `LateCheckInService` alone: `requestOnline` and the desk's `create` no longer need `requestedFor` (stored as the latest day); `decide` approves to the latest day and ignores a sent `deadline`. The optional Balance deadline (`balanceDue`, up to the arrival deadline) stays. Web (student, desk, Manager) and mobile drop the date pickers and show the fixed day.

**Tech Stack:** Spring Boot 4 / Java 21, JdbcClient, React (web), Flutter (mobile), Testcontainers ITs.

**Spec:** `docs/superpowers/specs/2026-12-06-self-service-check-out-design.md` (R9).

## Global Constraints

- No migration: `asg_late_check_in.requested_for` (NOT NULL) and `suggested_deadline` hold the latest day.
- Old clients may still send `requestedFor` / `deadline`: accepted and ignored.
- One request per student per Term stays (already so).
- Test ids: TC-ASG-790… (grep before use).
- The students' assistant guide (`resources/assistant/guide_<vi|en>.md`) says the new rule if it mentions the arrival day.

## Review Focus

1. A Term without `checkInEnd`: an approval has no latest day; keep today's behaviour (deadline = the latest day, null → refuse with a message).
2. An old client sends a `deadline` earlier than the latest day: ignored, the latest day wins.
3. `balanceDue` after the latest day: still refused.
4. The student's screen and the desk show the fixed day before they send.
5. Notifications and the Manager's toast say the fixed day.

---

### Task 1: The deadline is fixed by the rule (R9)

**Files:** Modify `service/assignment/LateCheckInService.java`, `controller/assignment/*LateCheckIn*` if it requires the fields, `web/src/pages/manager/Approvals.jsx`, `web/src/pages/staff/CheckInDesk.jsx`, `web/src/pages/student/room/RoomAccessAndFinance.jsx`, `mobile/lib/screens/room.dart`, vi texts, assistant guides; Test the late check-in IT class.

- [ ] TC-ASG-790: a student asks online without a day → 200, `requested_for` = checkInEnd + max_days; a Manager approves without a deadline → Approved until that day; an approval sending an earlier `deadline` still gets that day.
- [ ] RED, implement, GREEN, build web, mobile `flutter test`, commit `feat(asg,web,mobile): an approved late check-in runs to the check-in end plus the allowed days`.
