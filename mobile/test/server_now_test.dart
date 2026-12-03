// ignore: deprecated_member_use (MOB-26: material_ui would be a new dependency; the app still builds with 3.47)
import 'package:flutter/material.dart';
import 'package:campusstay_student/ui.dart';
import 'package:flutter_test/flutter_test.dart';

/// Spec "demo clock" §5.5: on a demo server the app's "now" runs ahead with the server (X-Demo-Offset, seconds).
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  tearDown(() => setDemoOffset(0));

  test('serverNowFollowsOffset', () {
    setDemoOffset(86400);
    final ahead = serverNow().difference(DateTime.now());
    expect((ahead - const Duration(days: 1)).abs() < const Duration(seconds: 1), isTrue);
    expect(demoOffsetSeconds, 86400);
  });

  test('zeroOffsetIsDeviceTime', () {
    setDemoOffset(0);
    expect(serverNow().difference(DateTime.now()).abs() < const Duration(seconds: 1), isTrue);
  });

  testWidgets('chipShowsOnADemoServerOnly', (tester) async {
    Future<void> pump() => tester.pumpWidget(
      MaterialApp(home: Scaffold(appBar: AppBar(actions: const [DemoClockChip()]))),
    );
    setDemoOffset(0);
    await pump();
    expect(find.textContaining('⏱'), findsNothing);
    setDemoOffset(0, demoServer: true);
    await tester.pump();
    expect(find.textContaining('⏱'), findsOneWidget);
    setDemoOffset(86400, demoServer: true);
    await tester.pump();
    expect(find.byTooltip('System time, +1d ahead of real time'), findsOneWidget);
  });

  test('countdowns use the server time', () {
    setDemoOffset(2 * 86400);
    final due = DateTime.now().add(const Duration(days: 3)).toUtc().toIso8601String();
    expect(timeLeft(due), anyOf('1 day', '1 ngày'));
  });
}
