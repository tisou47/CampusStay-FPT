import 'dart:convert';

import 'package:campusstay_student/api.dart';
import 'package:campusstay_student/common.dart';
import 'package:campusstay_student/screens/sign_in.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:google_sign_in/google_sign_in.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

// The test machine's language is English, so the English texts and formats are checked.
void main() {
  test('money, days and instants read like the web', () {
    expect(money(1200000), '1,200,000 VND');
    expect(money(null), '0 VND');
    expect(day('2026-10-28'), '28 Oct 2026');
    expect(day(null), '—');
    expect(moment('2026-10-28T17:05:00Z'), '29 Oct 2026 00:05');
    expect(label('Awaiting confirmation'), 'Awaiting confirmation');
  });

  test('JSON reading treats blanks and nulls alike', () {
    final Json json = {'a': '', 'b': null, 'c': 'x', 'd': {'e': 1}, 'f': [{'g': true}]};
    expect(json.str('a'), isNull);
    expect(json.str('b'), isNull);
    expect(json.text('c'), 'x');
    expect(json.obj('d')?.number('e'), 1);
    expect(json.objects('f').single.flag('g'), isTrue);
  });

  testWidgets('sign-in needs an email and a password', (tester) async {
    await tester.pumpWidget(MaterialApp(home: SignInScreen(onSignedIn: (_, _) async {})));
    expect(find.text('CampusStay FPT'), findsOneWidget);
    final button = find.widgetWithText(FilledButton, 'Sign in');
    expect(tester.widget<FilledButton>(button).onPressed, isNull);
    await tester.enterText(find.byType(TextField).at(0), 'student@fpt.edu.vn');
    await tester.enterText(find.byType(TextField).at(1), 'secret123');
    await tester.pump();
    expect(tester.widget<FilledButton>(button).onPressed, isNotNull);
    // The web's client id is built in, so the Google button shows.
    expect(find.text('Sign in with Google'), findsOneWidget);
  });

  group('Google sign-in', () {
    final calls = <String>[];
    late Map<String, Object?> sent;

    void answer(int status, Map<String, Object?> body) {
      calls.clear();
      Api.client = MockClient((request) async {
        final path = request.url.path.replaceFirst(RegExp(r'^/api'), '');
        calls.add('${request.method} $path');
        if (path == '/auth/google') sent = jsonDecode(request.body) as Map<String, Object?>;
        if (path == '/auth/sign-out') return http.Response('', 204);
        return http.Response.bytes(utf8.encode(jsonEncode(body)), status, headers: {'content-type': 'application/json'});
      });
    }

    Future<List<String>> open(WidgetTester tester, Future<String?> Function() token) async {
      final signedIn = <String>[];
      await tester.pumpWidget(
        MaterialApp(
          home: SignInScreen(googleToken: token, onSignedIn: (token, user) async => signedIn.add(token)),
        ),
      );
      return signedIn;
    }

    testWidgets('a student signs in with the ID token', (tester) async {
      answer(200, {'token': 'session-1', 'user': {'role': 'student', 'fullName': 'Test Student'}});
      final signedIn = await open(tester, () async => 'id-token');
      expect(find.text('Or sign in with'), findsOneWidget);
      expect(find.text('FPT University accounts (@fpt.edu.vn) only.'), findsOneWidget);
      await tester.tap(find.text('Sign in with Google'));
      await tester.pumpAndSettle();
      expect(calls, ['POST /auth/google']);
      expect(sent, {'credential': 'id-token', 'remember': true});
      expect(signedIn, ['session-1']);
    });

    testWidgets('closing the account picker sends nothing and shows no error', (tester) async {
      answer(200, {});
      final signedIn = await open(tester, () async => null);
      await tester.tap(find.text('Sign in with Google'));
      await tester.pumpAndSettle();
      expect(calls, isEmpty);
      expect(signedIn, isEmpty);
      expect(find.text('Could not sign in'), findsNothing);
    });

    testWidgets('a refused account shows the API message', (tester) async {
      answer(403, {'message': 'Sign in with your @fpt.edu.vn Google account.', 'code': 'GOOGLE_DOMAIN_NOT_ALLOWED'});
      final signedIn = await open(tester, () async => 'id-token');
      await tester.tap(find.text('Sign in with Google'));
      await tester.pumpAndSettle();
      expect(find.text('Could not sign in'), findsOneWidget);
      expect(find.text('Sign in with your @fpt.edu.vn Google account.'), findsOneWidget);
      expect(signedIn, isEmpty);
    });

    testWidgets('a staff account is sent to the web', (tester) async {
      answer(200, {'token': 'staff-session', 'user': {'role': 'staff'}});
      final signedIn = await open(tester, () async => 'id-token');
      await tester.tap(find.text('Sign in with Google'));
      await tester.pumpAndSettle();
      expect(calls.first, 'POST /auth/google');
      expect(find.text('This app is for students. Staff and Managers use the web.'), findsOneWidget);
      expect(signedIn, isEmpty);
    });

    testWidgets('a picker error is explained', (tester) async {
      answer(200, {});
      await open(
        tester,
        () async => throw const GoogleSignInException(code: GoogleSignInExceptionCode.uiUnavailable),
      );
      await tester.tap(find.text('Sign in with Google'));
      await tester.pumpAndSettle();
      expect(find.textContaining('Google Play services'), findsOneWidget);
    });

    test('picker errors read as plain sentences', () {
      String? text(GoogleSignInExceptionCode code) => googleErrorText(GoogleSignInException(code: code));
      expect(text(GoogleSignInExceptionCode.canceled), isNull);
      expect(text(GoogleSignInExceptionCode.clientConfigurationError), contains('not set up'));
      expect(text(GoogleSignInExceptionCode.unknownError), 'Google sign-in failed. Try again.');
    });
  });
}
