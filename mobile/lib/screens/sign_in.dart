import 'package:flutter/material.dart';
import 'package:google_sign_in/google_sign_in.dart';

import '../api.dart';
import '../common.dart';
import '../files.dart';

/// Google sign-in asks for an ID token of the web's OAuth client (the API's GOOGLE_CLIENT_ID). The client id is
/// public (the web's bundle carries it), so it is the default; `--dart-define=GOOGLE_CLIENT_ID=…` overrides it and
/// a blank value hides the Google button. Google also checks the APK's signing key: the team's shared debug key
/// (android/app/debug.keystore) is registered as an Android OAuth client of the same Google Cloud project.
const googleClientId = String.fromEnvironment(
  'GOOGLE_CLIENT_ID',
  defaultValue: '267708858198-m8km0d4l34j7kikn69bh38h1ffb4lcp5.apps.googleusercontent.com',
);

/// Sign-in with the CampusStay password (`POST /auth/sign-in`) or with Google (`POST /auth/google` with the ID
/// token, spec §6.1: only `@fpt.edu.vn` accounts; an unknown one signs up as a student). Only students use the app.
class SignInScreen extends StatefulWidget {
  const SignInScreen({super.key, required this.onSignedIn, this.googleToken});

  final Future<void> Function(String token, Json user) onSignedIn;

  /// Tests: replaces Google's account picker (null token = cancelled) and shows the Google button without a client id.
  final Future<String?> Function()? googleToken;

  @override
  State<SignInScreen> createState() => _SignInScreenState();
}

class _SignInScreenState extends State<SignInScreen> {
  final _email = TextEditingController();
  final _password = TextEditingController();

  /// 'password' or 'google' while that sign-in runs (the web's `pending`).
  String? _pending;
  String? _error;

  bool get _busy => _pending != null;
  bool get _googleOn => widget.googleToken != null || googleClientId.isNotEmpty;

  @override
  void initState() {
    super.initState();
    _email.addListener(() => setState(() {}));
    _password.addListener(() => setState(() {}));
  }

  @override
  void dispose() {
    _email.dispose();
    _password.dispose();
    super.dispose();
  }

  Future<void> _finish(Json result) async {
    final user = result.obj('user') ?? {};
    if (user['role'] != 'student') {
      setState(
        () => _error = t(
          'This app is for students. Staff and Managers use the web.',
          'Ứng dụng dành cho sinh viên. Nhân viên và Quản lý dùng bản web.',
        ),
      );
      return;
    }
    await widget.onSignedIn(result.text('token'), user);
  }

  Future<void> _run(String kind, Future<void> Function() action) async {
    setState(() {
      _pending = kind;
      _error = null;
    });
    try {
      await action();
    } on ApiException catch (e) {
      _error = e.message;
    } on GoogleSignInException catch (e) {
      _error = googleErrorText(e);
    }
    if (mounted) setState(() => _pending = null);
  }

  Future<void> _signIn() => _run(
    'password',
    () async => _finish(
      await Api.post('/auth/sign-in', {'email': _email.text.trim(), 'password': _password.text, 'remember': true}),
    ),
  );

  Future<void> _google() => _run('google', () async {
    final idToken = await (widget.googleToken ?? googleIdToken)();
    if (idToken != null) await _finish(await Api.post('/auth/google', {'credential': idToken, 'remember': true}));
  });

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              spacing: 16,
              children: [
                Text(
                  'CampusStay FPT',
                  textAlign: TextAlign.center,
                  style: theme.textTheme.headlineMedium?.copyWith(
                    fontWeight: FontWeight.bold,
                    color: theme.colorScheme.primary,
                  ),
                ),
                Text(
                  t('Dormitory of FPT University, Tân Uyên Campus', 'Ký túc xá Đại học FPT, cơ sở Tân Uyên'),
                  textAlign: TextAlign.center,
                  style: TextStyle(color: theme.colorScheme.onSurfaceVariant),
                ),
                // Like the web: the error above the fields, with a title.
                if (_error != null) Alert(tone: Tone.error, title: t('Could not sign in', 'Không thể đăng nhập'), body: _error),
                TextField(
                  controller: _email,
                  keyboardType: TextInputType.emailAddress,
                  autocorrect: false,
                  autofillHints: const [AutofillHints.email],
                  decoration: const InputDecoration(
                    labelText: 'Email',
                    hintText: 'name@fpt.edu.vn',
                    border: OutlineInputBorder(),
                  ),
                ),
                TextField(
                  controller: _password,
                  obscureText: true,
                  autofillHints: const [AutofillHints.password],
                  onSubmitted: (_) => _signIn(),
                  decoration: InputDecoration(labelText: t('Password', 'Mật khẩu'), border: const OutlineInputBorder()),
                ),
                FilledButton(
                  onPressed: _busy || _email.text.trim().isEmpty || _password.text.isEmpty ? null : _signIn,
                  child: _pending == 'password'
                      ? const SizedBox.square(dimension: 20, child: CircularProgressIndicator(strokeWidth: 2))
                      : Text(t('Sign in', 'Đăng nhập')),
                ),
                // The reset email and page live on the web (MOB-09).
                TextButton(
                  onPressed: _busy ? null : () => openUrl('$webBaseUrl/forgot-password'),
                  child: Text(t('Forgot password?', 'Quên mật khẩu?')),
                ),
                if (_googleOn) ...[
                  const _OrDivider(),
                  _GoogleButton(waiting: _pending == 'google', onPressed: _busy ? null : _google),
                  Text(
                    t('FPT University accounts (@fpt.edu.vn) only.', 'Chỉ dùng tài khoản Đại học FPT (@fpt.edu.vn).'),
                    textAlign: TextAlign.center,
                    style: const TextStyle(color: Tokens.fgTertiary, fontSize: 13),
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// "Or sign in with" between two lines (web SignIn `DividerLine`).
class _OrDivider extends StatelessWidget {
  const _OrDivider();

  @override
  Widget build(BuildContext context) {
    return Row(
      spacing: 8,
      children: [
        const Expanded(child: Divider(color: Tokens.line)),
        Text(
          t('Or sign in with', 'Hoặc đăng nhập bằng'),
          style: const TextStyle(color: Tokens.fgTertiary, fontSize: 13, fontWeight: FontWeight.w600),
        ),
        const Expanded(child: Divider(color: Tokens.line)),
      ],
    );
  }
}

/// The web's Google button: white, Google's "G", "Waiting for Google…" while the account picker is open.
class _GoogleButton extends StatelessWidget {
  const _GoogleButton({required this.waiting, required this.onPressed});

  final bool waiting;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) {
    return OutlinedButton(
      onPressed: onPressed,
      style: OutlinedButton.styleFrom(
        backgroundColor: Tokens.surface,
        side: const BorderSide(color: Tokens.line),
        textStyle: const TextStyle(fontFamily: 'Roboto', fontWeight: FontWeight.w600, fontSize: 15),
      ),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.center,
        spacing: 12,
        children: [
          waiting
              ? const SizedBox.square(dimension: 20, child: CircularProgressIndicator(strokeWidth: 2))
              : Image.asset('assets/google_logo.png', width: 20, height: 20, excludeFromSemantics: true),
          Flexible(
            child: Text(
              waiting ? t('Waiting for Google…', 'Đang chờ Google…') : t('Sign in with Google', 'Đăng nhập bằng Google'),
              overflow: TextOverflow.ellipsis,
            ),
          ),
        ],
      ),
    );
  }
}

/// What to tell the student when Google's account picker fails; null when they closed it themselves.
String? googleErrorText(GoogleSignInException e) => switch (e.code) {
  GoogleSignInExceptionCode.canceled => null,
  GoogleSignInExceptionCode.interrupted => t(
    'Google sign-in was interrupted. Try again.',
    'Đăng nhập Google bị gián đoạn. Hãy thử lại.',
  ),
  GoogleSignInExceptionCode.clientConfigurationError || GoogleSignInExceptionCode.providerConfigurationError => t(
    'Google sign-in is not set up for this app yet. Use your email and password.',
    'Ứng dụng chưa được thiết lập đăng nhập Google. Hãy dùng email và mật khẩu.',
  ),
  GoogleSignInExceptionCode.uiUnavailable => t(
    'Google sign-in cannot open on this phone. Check that Google Play services is installed and up to date.',
    'Không mở được đăng nhập Google trên máy này. Hãy kiểm tra Google Play services đã được cài và cập nhật.',
  ),
  _ => t('Google sign-in failed. Try again.', 'Đăng nhập Google không thành công. Hãy thử lại.'),
};

bool _googleReady = false;

/// A Google ID token for the web's OAuth client (the API checks its audience); null when the student cancels.
Future<String?> googleIdToken() async {
  final google = GoogleSignIn.instance;
  if (!_googleReady) {
    await google.initialize(serverClientId: googleClientId, hostedDomain: 'fpt.edu.vn');
    _googleReady = true;
  }
  final account = await google.authenticate();
  return account.authentication.idToken;
}

/// The first password of an account made by Google sign-up (spec §6.1 step 3, `POST /auth/password/set`): until it
/// is set, the API answers every other call with `403 PASSWORD_REQUIRED`. Same rule as the web: 8–64 characters with
/// a letter and a number, not containing the email name.
class SetPasswordScreen extends StatefulWidget {
  const SetPasswordScreen({super.key, required this.email, required this.onDone, required this.onSignOut});

  final String email;
  final VoidCallback onDone;
  final VoidCallback onSignOut;

  @override
  State<SetPasswordScreen> createState() => _SetPasswordScreenState();
}

class _SetPasswordScreenState extends State<SetPasswordScreen> {
  final _password = TextEditingController();
  final _again = TextEditingController();
  bool _busy = false;
  String? _error;

  @override
  void dispose() {
    _password.dispose();
    _again.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    if (_password.text != _again.text) {
      setState(() => _error = t('The two passwords differ.', 'Hai mật khẩu không khớp.'));
      return;
    }
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      await Api.post('/auth/password/set', {'newPassword': _password.text});
      widget.onDone();
    } on ApiException catch (e) {
      if (e.code == 'PASSWORD_ALREADY_SET') {
        widget.onDone();
      } else {
        _error = e.fields['newPassword'] ?? e.message;
      }
    }
    if (mounted) setState(() => _busy = false);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: SingleChildScrollView(
            padding: const EdgeInsets.all(24),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              spacing: 16,
              children: [
                Text(
                  t('Set your CampusStay password', 'Đặt mật khẩu CampusStay'),
                  style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w600),
                ),
                Text(
                  t(
                    'You signed up with Google as ${widget.email}. Choose a password to use CampusStay.',
                    'Bạn đã đăng ký bằng Google với ${widget.email}. Hãy chọn mật khẩu để dùng CampusStay.',
                  ),
                ),
                TextField(
                  controller: _password,
                  obscureText: true,
                  decoration: InputDecoration(
                    labelText: t('New password', 'Mật khẩu mới'),
                    border: const OutlineInputBorder(),
                  ),
                ),
                TextField(
                  controller: _again,
                  obscureText: true,
                  decoration: InputDecoration(
                    labelText: t('Repeat the password', 'Nhập lại mật khẩu'),
                    border: const OutlineInputBorder(),
                  ),
                ),
                if (_error != null) Note(_error!, error: true),
                FilledButton(onPressed: _busy ? null : _save, child: Text(t('Save the password', 'Lưu mật khẩu'))),
                OutlinedButton(onPressed: widget.onSignOut, child: Text(t('Sign out', 'Đăng xuất'))),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
