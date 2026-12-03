# Mobile: Google sign-in button always present (design)

## Intent

Students should be able to sign in with Google (@fpt.edu.vn) in the Android app, like on the web. The code already
exists (`mobile/lib/screens/sign_in.dart`, `POST /auth/google` with `credential`), but the button only shows when the
build gets `GOOGLE_CLIENT_ID` from a git-ignored `config.json`. No machine had that file, so every APK built so far
shipped without the button.

## Goals / non-goals

- Goal: every build shows the Google button without extra build files.
- Non-goal: a dedicated release keystore (the owner builds on one fixed machine; its debug key signs the APK).
- Non-goal: restyling the button.

## Approaches

1. Config only: recreate `config.json` on the build machine. No code, but forgetting the file hides the button again.
2. **Chosen:** the web OAuth client id as `defaultValue` of `String.fromEnvironment('GOOGLE_CLIENT_ID')`;
   `config.json` / `--dart-define` can still override it. The id is public (the web ships it in its bundle).
   Changing the OAuth client later means a code change.

## Design

- `sign_in.dart`: `defaultValue: '267708858198-m8km0d4l34j7kikn69bh38h1ffb4lcp5.apps.googleusercontent.com'`
  (the web client, which the API checks as the audience).
- `mobile/README.md`: the client id is built in; `config.json` is optional; the Android OAuth client
  ("CampusStay FPT Android", package `vn.fpt.campusstay.student`) carries the SHA-1 of the build machine's
  `~/.android/debug.keystore`, and how to read it with `keytool`.

## Outside the code (done by the owner, 01/12/2026)

- New debug keystore on the build machine; its SHA-1 replaced the old machine's in the Android OAuth client.
- An APK signed by the old key must be uninstalled once before installing a new one.

## Verification

`flutter analyze`, `flutter test`, build the APK; the Google sign-in itself is checked on a real phone by the owner.
