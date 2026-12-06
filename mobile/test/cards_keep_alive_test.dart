import 'package:campusstay_student/ui.dart';
// ignore: deprecated_member_use (MOB-26: material_ui would be a new dependency; the app still builds with 3.47)
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

/// A card holding what the student did on it (the photos of a check-out declaration, a typed note).
class _Counter extends StatefulWidget {
  const _Counter();

  @override
  State<_Counter> createState() => _CounterState();
}

class _CounterState extends State<_Counter> {
  int taps = 0;

  @override
  Widget build(BuildContext context) =>
      GestureDetector(onTap: () => setState(() => taps++), child: Text('taps $taps'));
}

// MOB: a card scrolled out of sight kept its state; the check-out declaration lost its photos (06/12/2026).
void main() {
  testWidgets('a card scrolled out of sight keeps what it holds', (tester) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: Cards(
            children: [
              _Counter(),
              SizedBox(height: 3000),
              SizedBox(height: 3000, child: Text('bottom')),
            ],
          ),
        ),
      ),
    );
    await tester.tap(find.text('taps 0'));
    await tester.pumpAndSettle();
    expect(find.text('taps 1'), findsOneWidget);

    await tester.scrollUntilVisible(find.text('bottom'), 500);
    await tester.scrollUntilVisible(find.byType(_Counter), -500);

    expect(find.text('taps 1'), findsOneWidget);
  });
}
