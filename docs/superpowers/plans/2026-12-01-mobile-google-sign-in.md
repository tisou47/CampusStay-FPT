# Mobile Google sign-in button Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every mobile build shows "Sign in with Google" without a `config.json`.

**Architecture:** The web OAuth client id becomes the `defaultValue` of the existing `GOOGLE_CLIENT_ID` compile-time
constant; `--dart-define`/`config.json` still override it. README follows.

**Tech Stack:** Flutter, `google_sign_in` 7.x.

**Spec:** `docs/superpowers/specs/2026-12-01-mobile-google-sign-in-design.md`

## Global Constraints

- Web client id: `267708858198-m8km0d4l34j7kikn69bh38h1ffb4lcp5.apps.googleusercontent.com`
- No new dependency; code, commits and README in English.

## Review Focus

- A build with `--dart-define=GOOGLE_CLIENT_ID=` (blank) still hides the button: expected, override wins; no test.
- Sign-in on a phone whose build key SHA-1 is not registered shows "Google sign-in is not available on this phone":
  existing error path, checked by the owner on a real phone.

---

### Task 1: Built-in client id, test, README

**Files:**
- Modify: `mobile/lib/screens/sign_in.dart:9-11`
- Test: `mobile/test/widget_test.dart`
- Modify: `mobile/README.md:63-74`

- [ ] **Step 1: Failing test** `sign-in offers Google` in `widget_test.dart`: pump `SignInScreen`, expect
  `find.widgetWithText(OutlinedButton, 'Sign in with Google (@fpt.edu.vn)')` findsOneWidget.
- [ ] **Step 2:** `flutter test test/widget_test.dart` → FAIL (button absent).
- [ ] **Step 3:** `const googleClientId = String.fromEnvironment('GOOGLE_CLIENT_ID', defaultValue: '<web client id>');`
  and update the doc comment above it.
- [ ] **Step 4:** `flutter analyze` → no issues; `flutter test` → all pass.
- [ ] **Step 5:** README: `config.json` optional (only to override `GOOGLE_CLIENT_ID` / `API_BASE_URL`); the Android
  OAuth client holds the SHA-1 of the build machine's `~/.android/debug.keystore` (keytool command); build commands
  without the mandatory `--dart-define-from-file`.
- [ ] **Step 6:** `flutter build apk --release` succeeds.
- [ ] **Step 7: Commit** `feat(mobile): built-in Google client id so the sign-in button always shows` with spec and plan.
