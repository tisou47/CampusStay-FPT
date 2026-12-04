import 'dart:async';

// ignore: deprecated_member_use (MOB-26: material_ui would be a new dependency; the app still builds with 3.47)
import 'package:flutter/material.dart';

import 'common.dart';

// The web's design system on the phone (web/src/index.css, components/ui): colours, tags, alerts, cards and rows.
// `common.dart` exports this file, so every screen has it.

// ---------------------------------------------------------------- design tokens

/// The web's colours: one action colour (orange 600), FPT orange for marks, warm greys, and the four tones.
class Tokens {
  Tokens._();

  static const primary = Color(0xFFC64F0E);
  static const accent = Color(0xFFF37021);
  static const brandSubtle = Color(0xFFFFF1E6);
  static const brandLine = Color(0xFFFECDAA);
  static const fgBrand = Color(0xFFB8490D);
  static const link = Color(0xFF0A5DA8);
  static const canvas = Color(0xFFF7F4F0);
  static const surface = Colors.white;
  static const subtle = Color(0xFFF3EDE6);
  static const fg = Color(0xFF1D1714);
  static const fgSecondary = Color(0xFF5C4F46);
  static const fgTertiary = Color(0xFF75665B);
  static const line = Color(0xFFEBE3DB);
  static const lineStrong = Color(0xFFD9CEC4);
}

/// A tag's or alert's tone, as on the web (`Tag tone`, `Alert type`).
enum Tone {
  neutral(Tokens.fgSecondary, Tokens.subtle, Tokens.lineStrong),
  success(Color(0xFF226B2D), Color(0xFFEEF8EF), Color(0xFF2E8A3C)),
  warning(Color(0xFF92400E), Color(0xFFFFFBEB), Color(0xFFF59E0B)),
  error(Color(0xFFA61B1B), Color(0xFFFEF2F2), Color(0xFFC81E1E)),
  info(Color(0xFF084A86), Color(0xFFEEF5FC), Color(0xFF0A5DA8)),
  brand(Tokens.fgBrand, Tokens.brandSubtle, Tokens.primary);

  const Tone(this.fg, this.bg, this.mark);

  final Color fg;
  final Color bg;
  final Color mark;
}

/// The tone of an API status (web `StatusTag`).
Tone toneOf(String? status) => switch (status) {
  'Paid' ||
  'Resident' ||
  'Resolved' ||
  'Closed' ||
  'Approved' ||
  'Continuing' ||
  'Ready' ||
  'Checked out' ||
  'Verified' ||
  'Allocated' ||
  'Accepted' ||
  'Agreed' ||
  'Open' ||
  'Submitted' ||
  'In use' => Tone.success,
  'Overdue' ||
  'Rejected' ||
  'Void' ||
  'Not continuing' ||
  'Notice sent' ||
  'Forfeited' ||
  'Final warning' ||
  'Broken' ||
  'Terminated' => Tone.error,
  'Unpaid' ||
  'Awaiting confirmation' ||
  'Awaiting Deposit' ||
  'Awaiting Roommate' ||
  'Awaiting extension' ||
  'Awaiting consent' ||
  'Waitlisted' ||
  'Pending' ||
  'Pending verification' ||
  'Assigned – unpaid' ||
  'Warning' ||
  'Invited' ||
  'In repair' ||
  'Claimed' => Tone.warning,
  'Under Review' ||
  'In progress' ||
  'Assigned' ||
  'Opens soon' ||
  'Paid – waiting for the door code' ||
  'Profile needed' ||
  'Refunded' => Tone.info,
  _ => Tone.neutral,
};

/// The app's theme: the web's colours on a warm canvas, 12 px radii, outlined fields.
ThemeData campusTheme() {
  final scheme = ColorScheme.fromSeed(
    seedColor: Tokens.accent,
    primary: Tokens.primary,
    onPrimary: Colors.white,
    primaryContainer: Tokens.brandSubtle,
    onPrimaryContainer: Tokens.fgBrand,
    secondaryContainer: Tokens.brandSubtle,
    onSecondaryContainer: Tokens.fgBrand,
    surface: Tokens.surface,
    onSurface: Tokens.fg,
    onSurfaceVariant: Tokens.fgSecondary,
    outline: Tokens.lineStrong,
    outlineVariant: Tokens.line,
    error: Tone.error.mark,
  );
  final radius = BorderRadius.circular(10);
  return ThemeData(
    fontFamily: 'Roboto',
    colorScheme: scheme,
    scaffoldBackgroundColor: Tokens.canvas,
    // The top bar is the web's band: solid FPT orange with ink text and icons (white on #F37021 fails contrast).
    appBarTheme: const AppBarTheme(
      backgroundColor: Tokens.accent,
      foregroundColor: Tokens.fg,
      surfaceTintColor: Colors.transparent,
      elevation: 0,
      scrolledUnderElevation: 0,
      centerTitle: true,
      titleTextStyle: TextStyle(
        fontFamily: 'Roboto',
        fontSize: 18,
        fontWeight: FontWeight.w700,
        color: Tokens.fg,
      ),
    ),
    navigationBarTheme: NavigationBarThemeData(
      backgroundColor: Tokens.surface,
      indicatorColor: Tokens.brandSubtle,
      surfaceTintColor: Colors.transparent,
      iconTheme: WidgetStateProperty.resolveWith(
        (s) => IconThemeData(
          color: s.contains(WidgetState.selected)
              ? Tokens.fgBrand
              : Tokens.fgSecondary,
        ),
      ),
      labelTextStyle: WidgetStateProperty.resolveWith(
        (s) => TextStyle(
          fontSize: 12,
          fontWeight: s.contains(WidgetState.selected)
              ? FontWeight.w600
              : FontWeight.w500,
          color: s.contains(WidgetState.selected)
              ? Tokens.fgBrand
              : Tokens.fgSecondary,
        ),
      ),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: Tokens.surface,
      border: OutlineInputBorder(
        borderRadius: radius,
        borderSide: const BorderSide(color: Tokens.lineStrong),
      ),
      enabledBorder: OutlineInputBorder(
        borderRadius: radius,
        borderSide: const BorderSide(color: Tokens.lineStrong),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: radius,
        borderSide: const BorderSide(color: Tokens.link, width: 2),
      ),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        minimumSize: const Size(0, 48),
        shape: RoundedRectangleBorder(borderRadius: radius),
        textStyle: const TextStyle(
          fontFamily: 'Roboto',
          fontWeight: FontWeight.w600,
          fontSize: 15,
        ),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(
        minimumSize: const Size(0, 48),
        foregroundColor: Tokens.fg,
        side: const BorderSide(color: Tokens.lineStrong),
        shape: RoundedRectangleBorder(borderRadius: radius),
        textStyle: const TextStyle(
          fontFamily: 'Roboto',
          fontWeight: FontWeight.w500,
          fontSize: 15,
        ),
      ),
    ),
    dividerTheme: const DividerThemeData(color: Tokens.line, space: 1),
    tabBarTheme: const TabBarThemeData(
      labelColor: Tokens.fgBrand,
      unselectedLabelColor: Tokens.fgSecondary,
      indicatorColor: Tokens.primary,
      dividerColor: Tokens.line,
    ),
    dialogTheme: const DialogThemeData(
      backgroundColor: Tokens.surface,
      surfaceTintColor: Colors.transparent,
    ),
    bottomSheetTheme: const BottomSheetThemeData(
      backgroundColor: Tokens.surface,
      surfaceTintColor: Colors.transparent,
    ),
    snackBarTheme: const SnackBarThemeData(
      backgroundColor: Tokens.fg,
      behavior: SnackBarBehavior.floating,
    ),
  );
}

// ---------------------------------------------------------------- feedback and navigation

/// The app's snack bar host (set on the MaterialApp).
final messenger = GlobalKey<ScaffoldMessengerState>();

/// A short message at the bottom of the screen (the web's toast).
void toast(
  String text, {
  bool error = false,
  String? actionLabel,
  VoidCallback? onAction,
}) {
  messenger.currentState
    ?..hideCurrentSnackBar()
    ..showSnackBar(
      SnackBar(
        content: Text(text),
        backgroundColor: error ? Tone.error.mark : null,
        persist: false, // one with an action stayed until tapped, over the page's own buttons
        action: actionLabel == null || onAction == null
            ? null
            : SnackBarAction(label: actionLabel, onPressed: onAction),
      ),
    );
}

/// Opens [page] on top of the current screen; resolves when it is closed.
Future<T?> push<T>(BuildContext context, Widget page) =>
    Navigator.push<T>(context, MaterialPageRoute<T>(builder: (_) => page));

/// Asks before leaving a page with answers that are not saved yet.
class LeaveGuard extends StatelessWidget {
  const LeaveGuard({super.key, required this.dirty, required this.child});

  /// Asked when the student goes back: whether something would be lost.
  final bool Function() dirty;
  final Widget child;

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: false,
    onPopInvokedWithResult: (didPop, _) async {
      if (didPop) return;
      final leave =
          !dirty() ||
          await confirm(
            context,
            title: t('Leave without saving?', 'Thoát mà chưa lưu?'),
            body: t(
              'What you filled in here is lost.',
              'Nội dung bạn vừa nhập sẽ mất.',
            ),
            yes: t('Leave', 'Thoát'),
            no: t('Stay', 'Ở lại'),
          );
      if (leave && context.mounted) Navigator.pop(context);
    },
    child: child,
  );
}

/// A yes/no question; [danger] paints the confirm button red; [content] goes under the text.
Future<bool> confirm(
  BuildContext context, {
  required String title,
  String? body,
  String? yes,
  String? no,
  bool danger = false,
  Widget? content,
}) async {
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => AlertDialog(
      title: Text(title),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          spacing: 12,
          children: [if (body != null) Text(body), ?content],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context, false),
          child: Text(no ?? t('Cancel', 'Huỷ')),
        ),
        FilledButton(
          style: danger
              ? FilledButton.styleFrom(
                  backgroundColor: Tone.error.mark,
                  minimumSize: const Size(0, 40),
                )
              : FilledButton.styleFrom(minimumSize: const Size(0, 40)),
          onPressed: () => Navigator.pop(context, true),
          child: Text(yes ?? t('Confirm', 'Xác nhận')),
        ),
      ],
    ),
  );
  return ok == true;
}

/// Runs [action] and shows its error as a toast ([success] when it worked); returns the result, or null on error.
Future<T?> attempt<T>(Future<T> Function() action, {String? success}) async {
  try {
    final result = await action();
    if (success != null) toast(success);
    return result;
  } catch (e) {
    toast('$e', error: true);
    return null;
  }
}

// ---------------------------------------------------------------- demo clock

/// Seconds the server's demo clock runs ahead of real time (`X-Demo-Offset`, spec "demo clock" §5.5); 0 is real time.
int get demoOffsetSeconds => demoOffset.value;

/// Listened to by the system clock chip.
final ValueNotifier<int> demoOffset = ValueNotifier<int>(0);

/// Whether the API is a demo server: it sends `X-Demo-Offset` (0 at real time), so the app shows the system clock.
final ValueNotifier<bool> demoServerNotifier = ValueNotifier<bool>(false);

bool get demoServer => demoServerNotifier.value;

/// Set from every API answer: the header's seconds (0 when there is none) and whether it was there.
void setDemoOffset(int seconds, {bool demoServer = false}) {
  demoOffset.value = seconds > 0 ? seconds : 0;
  demoServerNotifier.value = demoServer;
}

/// "Now" for anything compared with the server's dates (deadlines, countdowns, today): device time plus the offset.
DateTime serverNow() => DateTime.now().add(Duration(seconds: demoOffset.value));

// ---------------------------------------------------------------- text helpers

/// "3 days" / "5 hours" until [iso]; null once it passed (web `timeLeft`).
String? timeLeft(String? iso, [DateTime? now]) {
  final at = iso == null ? null : DateTime.tryParse(iso);
  if (at == null) return null;
  final ms = at.difference(now ?? serverNow()).inMilliseconds;
  if (ms <= 0) return null;
  final hours = (ms / 3600000).ceil();
  if (hours < 24)
    return hours == 1 ? t('1 hour', '1 giờ') : t('$hours hours', '$hours giờ');
  final days = (ms / 86400000).ceil();
  return days == 1 ? t('1 day', '1 ngày') : t('$days days', '$days ngày');
}

/// "Due in 3 days", "Due today" or "Overdue" (web Student Home).
String? dueIn(String? iso, [DateTime? now]) {
  final at = iso == null ? null : DateTime.tryParse(iso);
  if (at == null) return null;
  // Calendar days on the campus clock (UTC+7), like the web's daysFromToday: 29 Nov 16:00 → 2 Dec 17:00 is 3 days.
  DateTime campusDay(DateTime x) {
    final c = x.toUtc().add(const Duration(hours: 7));
    return DateTime.utc(c.year, c.month, c.day);
  }

  final d = campusDay(at).difference(campusDay(now ?? serverNow())).inDays;
  if (d < 0) return t('Overdue', 'Quá hạn');
  if (d == 0) return t('Due today', 'Hạn hôm nay');
  return d == 1
      ? t('Due in 1 day', 'Còn 1 ngày')
      : t('Due in $d days', 'Còn $d ngày');
}

/// `5 Oct 2026 – 20 Oct 2026`, or `—`.
String range(String? from, String? to) =>
    from == null ? '—' : (to == null ? day(from) : '${day(from)} – ${day(to)}');

/// `A101 · Bed 2`.
String roomBed(String? room, String? bed) =>
    '${room ?? '—'} · ${t('Bed', 'Giường')} ${bed ?? '—'}';

/// Several parts joined with ` · `, blanks left out.
String joinDot(Iterable<String?> parts) =>
    parts.where((p) => p != null && p.isNotEmpty).join(' · ');

/// `1 Term` / `3 Terms`.
String terms(num? n) {
  final v = (n ?? 1).toInt();
  return v == 1 ? t('1 Term', '1 kỳ') : t('$v Terms', '$v kỳ');
}

/// A furniture type in the phone's language (`type`/`typeVi` of an item, `name`/`nameVi` of a catalogue line).
String furnitureName(Json f) =>
    (isVietnamese() ? (f.str('typeVi') ?? f.str('nameVi')) : null) ??
    f.str('type') ??
    f.text('name');

/// `4 × Bed, Desk` from catalogue lines `[{ name, quantity }]` or from items, one per piece.
String countLines(List<Json> items) {
  final counts = <String, int>{};
  for (final i in items) {
    final name = furnitureName(i);
    counts[name] = (counts[name] ?? 0) + (i.number('quantity')?.toInt() ?? 1);
  }
  return counts.entries
      .map((e) => e.value > 1 ? '${e.value} × ${e.key}' : e.key)
      .join(', ');
}

/// `+15%` of a surcharge rate `0.15`.
String surcharge(num? rate) => '+${((rate ?? 0) * 100).round()}%';

/// The `timeline` of `GET /registration-periods/{termId}` as rows (web `scheduleRows`): the registration opening and
/// closing become one window; the first row not over yet is current.
List<(String, String?, String)> scheduleRows(
  List<Json> timeline, [
  DateTime? now,
]) {
  final today = now ?? serverNow();
  final opens = timeline
      .where((m) => m.str('key') == 'registrationOpensAt')
      .firstOrNull;
  final closes = timeline
      .where((m) => m.str('key') == 'registrationClosesAt')
      .firstOrNull;
  final rows = <(String, String?, DateTime?)>[];
  if (opens != null || closes != null) {
    final text = opens != null && closes != null
        ? '${day(opens.str('at'))} – ${moment(closes.str('at'))}'
        : moment((opens ?? closes)!.str('at'));
    rows.add((
      t('Registration', 'Đăng ký'),
      text,
      DateTime.tryParse((closes ?? opens)!.text('at')),
    ));
  }
  for (final m in timeline) {
    if (identical(m, opens) || identical(m, closes)) continue;
    final at = m.str('at');
    final date = m.str('date');
    final until = m.str('until');
    if (at == null && date == null) continue;
    final text = at != null
        ? moment(at)
        : (until != null ? range(date, until) : day(date));
    final end = at != null
        ? DateTime.tryParse(at)
        : DateTime.tryParse(until ?? date!)?.add(const Duration(days: 1));
    rows.add((label(m.text('label')), text, end));
  }
  final current = rows.indexWhere((r) => r.$3 == null || r.$3!.isAfter(today));
  return [
    for (var i = 0; i < rows.length; i++)
      (
        rows[i].$1,
        rows[i].$2,
        i == current
            ? 'current'
            : (current == -1 || i < current)
            ? 'done'
            : 'upcoming',
      ),
  ];
}

// ---------------------------------------------------------------- pieces

/// A top bar title: with large text it shrinks to the room beside the demo clock and icons instead of being cut.
class BarTitle extends StatelessWidget {
  const BarTitle(this.text, {super.key});

  final String text;

  @override
  Widget build(BuildContext context) =>
      FittedBox(fit: BoxFit.scaleDown, child: Text(text));
}

/// A sub-page with its own top bar and back arrow.
class SubPage extends StatelessWidget {
  const SubPage({
    super.key,
    required this.title,
    required this.body,
    this.actions,
    this.bottom,
  });

  final String title;
  final Widget body;
  final List<Widget>? actions;

  /// Buttons or a message field pinned under the content (web wizard actions, the assistant's question); it rises
  /// above the keyboard while one is open.
  final Widget? bottom;

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(
      title: BarTitle(title),
      actions: [const DemoClockChip(), ...?actions],
    ),
    body: SafeArea(top: false, child: body),
    bottomNavigationBar: bottom == null
        ? null
        : Padding(
            // The Scaffold shrinks only its body for the keyboard; the bottom bar would stay under it.
            padding: EdgeInsets.only(
              bottom: MediaQuery.viewInsetsOf(context).bottom,
            ),
            child: SafeArea(
              child: Container(
                decoration: const BoxDecoration(
                  color: Tokens.surface,
                  border: Border(top: BorderSide(color: Tokens.line)),
                ),
                padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
                child: bottom,
              ),
            ),
          ),
  );
}

/// A list of cards with the screens' spacing.
class Cards extends StatelessWidget {
  const Cards({
    super.key,
    required this.children,
    this.bottom = 24,
    this.scrollKey,
  });

  final List<Widget> children;
  final double bottom;

  /// A PageStorageKey keeps the scroll offset when the screen is built again (Home after a page over it).
  final Key? scrollKey;

  @override
  Widget build(BuildContext context) {
    return ListView.separated(
      key: scrollKey,
      physics: const AlwaysScrollableScrollPhysics(),
      padding: EdgeInsets.fromLTRB(16, 12, 16, bottom),
      itemCount: children.length,
      separatorBuilder: (_, _) => const SizedBox(height: 12),
      itemBuilder: (_, i) => children[i],
    );
  }
}

/// A white card with a 1 px line and a 12 px radius (web `Card`).
class Panel extends StatelessWidget {
  const Panel({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(16),
    this.color,
    this.border,
  });

  final Widget child;
  final EdgeInsets padding;
  final Color? color;
  final Color? border;

  @override
  Widget build(BuildContext context) {
    // A Material, so the ink of rows and expansion tiles inside shows on the card.
    // A soft shadow lifts the white cards off the warm canvas; tinted cards (alerts, banners) stay flat.
    return Material(
      color: color ?? Tokens.surface,
      clipBehavior: Clip.antiAlias,
      elevation: color == null ? 1 : 0,
      shadowColor: const Color(0x331D1714),
      shape: RoundedRectangleBorder(
        side: BorderSide(color: border ?? Tokens.line.withValues(alpha: 0.7)),
        borderRadius: BorderRadius.circular(16),
      ),
      child: Padding(
        padding: padding,
        child: SizedBox(width: double.infinity, child: child),
      ),
    );
  }
}

/// A titled card; [trailing] sits right of the title (a tag, a count).
class Section extends StatelessWidget {
  const Section({
    super.key,
    required this.title,
    required this.children,
    this.trailing,
    this.subtitle,
  });

  final String title;
  final String? subtitle;
  final Widget? trailing;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    return Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 2,
                  children: [
                    Text(
                      title,
                      style: const TextStyle(
                        fontSize: 17,
                        fontWeight: FontWeight.w600,
                        color: Tokens.fg,
                      ),
                    ),
                    if (subtitle != null)
                      Text(
                        subtitle!,
                        style: const TextStyle(
                          fontSize: 13,
                          color: Tokens.fgTertiary,
                        ),
                      ),
                  ],
                ),
              ),
              if (trailing != null) ...[
                const SizedBox(width: 8),
                EndFit(child: trailing!),
              ],
            ],
          ),
          for (final child in children)
            Padding(padding: const EdgeInsets.only(top: 10), child: child),
        ],
      ),
    );
  }
}

/// A name and its value on one line (web `DetailRows`).
class Line extends StatelessWidget {
  const Line(this.name, this.value, {super.key, this.strong = false});

  final String name;
  final String value;
  final bool strong;

  @override
  Widget build(BuildContext context) {
    // Name left, value right-aligned: on a phone the two columns share the width, and long values wrap on the right.
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          flex: 2,
          child: Text(name, style: const TextStyle(color: Tokens.fgTertiary)),
        ),
        const SizedBox(width: 12),
        Expanded(
          flex: 3,
          child: Text(
            value,
            textAlign: TextAlign.end,
            style: TextStyle(
              fontWeight: strong ? FontWeight.w600 : FontWeight.w500,
              color: Tokens.fg,
            ),
          ),
        ),
      ],
    );
  }
}

/// A small coloured tag (web `Tag`).
class Tag extends StatelessWidget {
  const Tag(this.text, {super.key, this.tone = Tone.neutral, this.dot = true});

  final String text;
  final Tone tone;
  final bool dot;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: tone.bg,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        spacing: 6,
        children: [
          if (dot)
            Container(
              width: 6,
              height: 6,
              decoration: BoxDecoration(
                color: tone.mark,
                shape: BoxShape.circle,
              ),
            ),
          Flexible(
            child: Text(
              text,
              style: TextStyle(
                color: tone.fg,
                fontWeight: FontWeight.w500,
                fontSize: 12.5,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// An API status as a tag in its tone (web `StatusTag`).
class StatusChip extends StatelessWidget {
  const StatusChip(this.status, {super.key, this.tone});

  final String? status;
  final Tone? tone;

  @override
  Widget build(BuildContext context) {
    final value = status;
    if (value == null || value.isEmpty) return const SizedBox.shrink();
    return Align(
      alignment: Alignment.centerLeft,
      widthFactor: 1,
      child: Tag(label(value), tone: tone ?? toneOf(value)),
    );
  }
}

/// A coloured message box with a title (web `Alert`); [action] sits under the text.
class Alert extends StatelessWidget {
  const Alert({
    super.key,
    required this.tone,
    required this.title,
    this.body,
    this.action,
  });

  final Tone tone;
  final String title;
  final String? body;
  final Widget? action;

  IconData get _icon => switch (tone) {
    Tone.success => Icons.check_circle_outline,
    Tone.warning => Icons.warning_amber_rounded,
    Tone.error => Icons.error_outline,
    _ => Icons.info_outline,
  };

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: tone.bg,
        border: Border.all(color: tone.mark.withValues(alpha: 0.35)),
        borderRadius: BorderRadius.circular(12),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 10,
        children: [
          Icon(_icon, size: 20, color: tone.mark),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 4,
              children: [
                Text(
                  title,
                  style: TextStyle(fontWeight: FontWeight.w600, color: tone.fg),
                ),
                if (body != null && body!.isNotEmpty)
                  Text(
                    body!,
                    style: const TextStyle(color: Tokens.fgSecondary),
                  ),
                // Full width, like every main button of a card.
                if (action != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 6),
                    child: SizedBox(width: double.infinity, child: action!),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

/// The "next action" banner of Student Home (web `NextAction`): deadline, title, text, full-width button.
class NextAction extends StatelessWidget {
  const NextAction({
    super.key,
    required this.icon,
    required this.title,
    this.body,
    this.deadline,
    this.action,
  });

  final IconData icon;
  final String title;
  final String? body;
  final String? deadline;
  final Widget? action;

  @override
  Widget build(BuildContext context) {
    return Panel(
      color: Tokens.brandSubtle,
      border: Tokens.brandLine,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 4,
        children: [
          Row(
            spacing: 12,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                width: 40,
                height: 40,
                decoration: const BoxDecoration(
                  color: Tokens.surface,
                  shape: BoxShape.circle,
                ),
                child: Icon(icon, size: 22, color: Tokens.fgBrand),
              ),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 2,
                  children: [
                    Text(
                      title,
                      style: const TextStyle(
                        fontSize: 17,
                        fontWeight: FontWeight.w600,
                        color: Tokens.fg,
                      ),
                    ),
                    if (deadline != null)
                      Text(
                        deadline!,
                        style: const TextStyle(
                          fontSize: 13,
                          color: Tokens.fgBrand,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    if (body != null && body!.trim().isNotEmpty)
                      Text(
                        body!,
                        style: const TextStyle(
                          fontSize: 13.5,
                          color: Tokens.fgSecondary,
                        ),
                      ),
                  ],
                ),
              ),
            ],
          ),
          if (action != null)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: SizedBox(width: double.infinity, child: action!),
            ),
        ],
      ),
    );
  }
}

/// One tappable line in a card: icon, text, a short note on the right and a chevron (a banner that leads somewhere).
class LinkBar extends StatelessWidget {
  const LinkBar({
    super.key,
    required this.icon,
    required this.text,
    this.note,
    required this.onTap,
    this.tone = Tone.neutral,
  });

  final IconData icon;
  final String text;
  final String? note;
  final VoidCallback onTap;
  final Tone tone;

  @override
  Widget build(BuildContext context) {
    final colored = tone != Tone.neutral;
    return Panel(
      padding: EdgeInsets.zero,
      color: colored ? tone.bg : null,
      border: colored ? tone.mark.withValues(alpha: 0.3) : null,
      child: InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          child: Row(
            spacing: 10,
            children: [
              Icon(
                icon,
                size: 20,
                color: colored ? tone.mark : Tokens.fgSecondary,
              ),
              Expanded(
                child: Text(
                  text,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontWeight: FontWeight.w500,
                    color: colored ? tone.fg : Tokens.fg,
                  ),
                ),
              ),
              if (note != null)
                Text(
                  note!,
                  style: TextStyle(
                    fontSize: 13,
                    fontWeight: FontWeight.w600,
                    color: colored ? tone.fg : Tokens.fgBrand,
                  ),
                ),
              Icon(
                Icons.chevron_right,
                size: 20,
                color: colored ? tone.fg : Tokens.fgTertiary,
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// A card of [StatusRow]s (web `StatusList`).
class StatusList extends StatelessWidget {
  const StatusList({super.key, required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    // One white card per row with an orange bar on its left edge, a little apart from the next.
    return Column(
      spacing: 10,
      children: [
        for (final child in children)
          Material(
            color: Tokens.surface,
            elevation: 1,
            shadowColor: const Color(0x261D1714),
            clipBehavior: Clip.antiAlias,
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(14),
            ),
            child: IntrinsicHeight(
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Container(width: 4, color: Tokens.accent),
                  Expanded(
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(8, 2, 8, 2),
                      child: child,
                    ),
                  ),
                ],
              ),
            ),
          ),
      ],
    );
  }
}

/// A list row: 40 px icon disc, title, note, then [trailing] or a chevron (web `StatusRow`); [below] sits under the
/// note (a status tag, small buttons).
class StatusRow extends StatelessWidget {
  const StatusRow({
    super.key,
    required this.icon,
    required this.title,
    this.note,
    this.trailing,
    this.below,
    this.onTap,
  });

  final IconData icon;
  final String title;
  final String? note;
  final Widget? trailing;
  final List<Widget>? below;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      borderRadius: BorderRadius.circular(8),
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 10),
        child: Row(
          crossAxisAlignment: below == null
              ? CrossAxisAlignment.center
              : CrossAxisAlignment.start,
          spacing: 12,
          children: [
            Container(
              width: 40,
              height: 40,
              decoration: const BoxDecoration(
                color: Tokens.subtle,
                shape: BoxShape.circle,
              ),
              child: Icon(icon, size: 20, color: Tokens.fgSecondary),
            ),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisAlignment: MainAxisAlignment.center,
                spacing: 2,
                children: [
                  Text(
                    title,
                    style: const TextStyle(
                      fontWeight: FontWeight.w500,
                      color: Tokens.fg,
                      fontSize: 15,
                    ),
                  ),
                  if (note != null && note!.isNotEmpty)
                    Text(
                      note!,
                      style: const TextStyle(
                        fontSize: 13,
                        color: Tokens.fgSecondary,
                      ),
                    ),
                  if (below != null && below!.isNotEmpty)
                    Padding(
                      padding: const EdgeInsets.only(top: 4),
                      child: Wrap(
                        spacing: 8,
                        runSpacing: 6,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: below!,
                      ),
                    ),
                ],
              ),
            ),
            if (trailing != null)
              EndFit(child: trailing!)
            else if (onTap != null)
              const Icon(Icons.chevron_right, color: Tokens.fgSecondary),
          ],
        ),
      ),
    );
  }
}

/// An empty list: icon, title, text and an action (web `EmptyBlock`).
class EmptyState extends StatelessWidget {
  const EmptyState({
    super.key,
    required this.icon,
    required this.title,
    this.body,
    this.action,
  });

  final IconData icon;
  final String title;
  final String? body;
  final Widget? action;

  @override
  Widget build(BuildContext context) {
    return Panel(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 28),
      child: Column(
        spacing: 8,
        children: [
          Container(
            width: 48,
            height: 48,
            decoration: const BoxDecoration(
              color: Tokens.subtle,
              shape: BoxShape.circle,
            ),
            child: Icon(icon, color: Tokens.fgSecondary),
          ),
          Text(
            title,
            textAlign: TextAlign.center,
            style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 16),
          ),
          if (body != null)
            Text(
              body!,
              textAlign: TextAlign.center,
              style: const TextStyle(color: Tokens.fgSecondary),
            ),
          if (action != null)
            Padding(padding: const EdgeInsets.only(top: 4), child: action!),
        ],
      ),
    );
  }
}

/// A short message under an action (web `Note`).
class Note extends StatelessWidget {
  const Note(this.text, {super.key, this.error = false});

  final String text;
  final bool error;

  @override
  Widget build(BuildContext context) => Text(
    text,
    style: TextStyle(
      color: error ? Tone.error.fg : Tokens.fgTertiary,
      fontSize: 13.5,
    ),
  );
}

/// A selectable card for one choice of a group (web `OptionCard`, `Radio`); disabled without [onTap].
class OptionTile extends StatelessWidget {
  const OptionTile({
    super.key,
    required this.selected,
    required this.title,
    required this.onTap,
    this.trailing,
    this.lines = const [],
  });

  final bool selected;
  final String title;
  final String? trailing;
  final List<String> lines;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final disabled = onTap == null;
    return Semantics(
      selected: selected,
      button: true,
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: onTap,
        child: Container(
          width: double.infinity,
          padding: EdgeInsets.all(selected ? 13 : 14),
          decoration: BoxDecoration(
            color: selected ? Tokens.brandSubtle : Tokens.surface,
            border: Border.all(
              color: selected ? Tokens.primary : Tokens.line,
              width: selected ? 2 : 1,
            ),
            borderRadius: BorderRadius.circular(12),
          ),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            spacing: 10,
            children: [
              Icon(
                selected
                    ? Icons.radio_button_checked
                    : Icons.radio_button_unchecked,
                size: 20,
                color: disabled
                    ? Tokens.lineStrong
                    : (selected ? Tokens.primary : Tokens.fgTertiary),
              ),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 2,
                  children: [
                    Text(
                      title,
                      style: TextStyle(
                        fontWeight: FontWeight.w500,
                        color: disabled ? Tokens.fgTertiary : Tokens.fg,
                      ),
                    ),
                    for (final line in lines)
                      Text(
                        line,
                        style: const TextStyle(
                          fontSize: 13,
                          color: Tokens.fgSecondary,
                        ),
                      ),
                  ],
                ),
              ),
              if (trailing != null)
                EndFit(
                  child: Text(
                    trailing!,
                    textAlign: TextAlign.end,
                    style: const TextStyle(
                      fontWeight: FontWeight.w600,
                      color: Tokens.fg,
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

/// A checkbox with a wrapping label (web `Checkbox`).
class Check extends StatelessWidget {
  const Check({
    super.key,
    required this.value,
    required this.label,
    required this.onChanged,
  });

  final bool value;
  final String label;
  final ValueChanged<bool> onChanged;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      onTap: () => onChanged(!value),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Checkbox(value: value, onChanged: (v) => onChanged(v ?? false)),
          Expanded(
            child: Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(label),
            ),
          ),
        ],
      ),
    );
  }
}

/// A list to choose one value from.
class Choice<V> extends StatelessWidget {
  const Choice({
    super.key,
    required this.name,
    required this.values,
    required this.text,
    required this.value,
    required this.onChanged,
    this.error,
    this.enabled = true,
  });

  final String name;
  final List<V> values;
  final String Function(V value) text;
  final V? value;
  final String? error;
  final bool enabled;
  final ValueChanged<V?> onChanged;

  @override
  Widget build(BuildContext context) {
    return DropdownButtonFormField<V>(
      key: ValueKey('$name|$value|${values.length}|$enabled'),
      initialValue: values.contains(value) ? value : null,
      isExpanded: true,
      decoration: InputDecoration(labelText: name, errorText: error),
      items: [
        for (final v in values)
          DropdownMenuItem(
            value: v,
            child: Text(text(v), overflow: TextOverflow.ellipsis),
          ),
      ],
      onChanged: enabled ? onChanged : null,
    );
  }
}

/// A text field with a label and an error (multi-line when [lines] > 1).
class Input extends StatefulWidget {
  const Input({
    super.key,
    required this.controller,
    required this.label,
    this.error,
    this.helper,
    this.lines = 1,
    this.keyboard,
    this.maxLength,
    this.hint,
    this.obscure = false,
    this.capitalize = false,
    this.onChanged,
  });

  final TextEditingController controller;
  final String label;
  final String? error;
  final String? helper;
  final String? hint;
  final int lines;
  final TextInputType? keyboard;
  final int? maxLength;
  final bool obscure;
  final bool capitalize;
  final ValueChanged<String>? onChanged;

  @override
  State<Input> createState() => _InputState();
}

class _InputState extends State<Input> {
  /// The first field with a new error of this frame is the one shown.
  static bool _revealing = false;

  @override
  void didUpdateWidget(covariant Input old) {
    super.didUpdateWidget(old);
    if (widget.error == null || old.error != null || _revealing) return;
    _revealing = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _revealing = false;
      if (mounted)
        Scrollable.ensureVisible(
          context,
          alignment: 0.2,
          duration: const Duration(milliseconds: 250),
        );
    });
  }

  @override
  Widget build(BuildContext context) {
    return TextField(
      controller: widget.controller,
      minLines: widget.lines,
      maxLines: widget.obscure ? 1 : (widget.lines > 1 ? widget.lines + 3 : 1),
      maxLength: widget.maxLength,
      obscureText: widget.obscure,
      keyboardType:
          widget.keyboard ??
          (widget.lines > 1 ? TextInputType.multiline : null),
      textCapitalization: widget.capitalize
          ? TextCapitalization.characters
          : TextCapitalization.none,
      onChanged: widget.onChanged,
      // The character counter only for long texts; a short field's limit needs no counter on a small screen.
      decoration: InputDecoration(
        labelText: widget.label,
        errorText: widget.error,
        helperText: widget.helper,
        hintText: widget.hint,
        helperMaxLines: 3,
        counterText: (widget.maxLength ?? 0) >= 500 ? null : '',
      ),
    );
  }
}

/// A full-width button that shows a spinner while [busy]; [outlined] for the secondary one, [danger] in red.
class BusyButton extends StatelessWidget {
  const BusyButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.busy = false,
    this.danger = false,
    this.outlined = false,
    this.icon,
  });

  final String label;
  final VoidCallback? onPressed;
  final bool busy;
  final bool danger;
  final bool outlined;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    final child = busy
        ? const SizedBox(
            width: 18,
            height: 18,
            child: CircularProgressIndicator(strokeWidth: 2),
          )
        : Row(
            mainAxisSize: MainAxisSize.min,
            spacing: 8,
            children: [
              if (icon != null) Icon(icon, size: 18),
              Flexible(child: Text(label, textAlign: TextAlign.center)),
            ],
          );
    return SizedBox(
      width: double.infinity,
      child: outlined
          ? OutlinedButton(
              style: danger
                  ? OutlinedButton.styleFrom(foregroundColor: Tone.error.mark)
                  : null,
              onPressed: busy ? null : onPressed,
              child: child,
            )
          : FilledButton(
              style: danger
                  ? FilledButton.styleFrom(backgroundColor: Tone.error.mark)
                  : null,
              onPressed: busy ? null : onPressed,
              child: child,
            ),
    );
  }
}

/// A text button aligned left, in the link colour (web `Button variant="text"`).
class LinkButton extends StatelessWidget {
  const LinkButton(this.label, {super.key, required this.onPressed, this.icon});

  final String label;
  final VoidCallback? onPressed;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    return Align(
      alignment: Alignment.centerLeft,
      child: TextButton.icon(
        style: TextButton.styleFrom(
          padding: const EdgeInsets.symmetric(horizontal: 4),
          foregroundColor: Tokens.link,
        ),
        onPressed: onPressed,
        icon: Icon(icon ?? Icons.chevron_right, size: 18),
        iconAlignment: icon == null ? IconAlignment.end : IconAlignment.start,
        label: Text(label),
      ),
    );
  }
}

/// A small text action in a card's header (Change, Edit).
class SmallAction extends StatelessWidget {
  const SmallAction(this.label, {super.key, required this.onPressed});

  final String label;
  final VoidCallback? onPressed;

  @override
  Widget build(BuildContext context) => TextButton(
    style: TextButton.styleFrom(
      padding: const EdgeInsets.symmetric(horizontal: 8),
      minimumSize: const Size(48, 48),
    ),
    onPressed: onPressed,
    child: Text(label),
  );
}

/// A row of filter chips (a second-level choice under a segmented switch).
class Filters extends StatelessWidget {
  const Filters({
    super.key,
    required this.items,
    required this.value,
    required this.onChanged,
  });

  final List<(String, String)> items;
  final String value;
  final ValueChanged<String> onChanged;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      spacing: 8,
      children: [
        for (final (key, text) in items)
          ChoiceChip(
            label: Text(text),
            selected: key == value,
            showCheckmark: false,
            selectedColor: Tokens.brandSubtle,
            labelStyle: TextStyle(
              color: key == value ? Tokens.fgBrand : Tokens.fgSecondary,
              fontWeight: FontWeight.w500,
            ),
            side: BorderSide(
              color: key == value ? Tokens.brandLine : Tokens.lineStrong,
            ),
            onSelected: (_) => onChanged(key),
          ),
      ],
    );
  }
}

/// The one "create" button of a list screen (New application, New request): the same pill at the bottom right on every
/// tab, so the main action of each list looks and sits alike.
class CreateButton extends StatelessWidget {
  const CreateButton({super.key, required this.label, required this.onPressed});

  final String label;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    return FloatingActionButton.extended(
      heroTag: label,
      backgroundColor: Tokens.primary,
      foregroundColor: Colors.white,
      elevation: 2,
      highlightElevation: 4,
      shape: const StadiumBorder(),
      onPressed: onPressed,
      icon: const Icon(Icons.add),
      label: Text(
        label,
        style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 15),
      ),
    );
  }
}

/// A list with its [CreateButton] floating at the bottom right (or none).
class WithCreate extends StatelessWidget {
  const WithCreate({super.key, required this.child, this.button});

  final Widget child;
  final Widget? button;

  @override
  Widget build(BuildContext context) => Stack(
    children: [
      Positioned.fill(child: child),
      if (button != null) Positioned(right: 16, bottom: 16, child: button!),
    ],
  );
}

/// The top card of a tab (Home, My Room, Payments): white text on solid deep orange, flat like the web cards.
class HeroCard extends StatelessWidget {
  const HeroCard({super.key, required this.child});

  final Widget child;

  /// Text on the card: white, and a lighter white for secondary lines.
  static const TextStyle strong = TextStyle(
    color: Colors.white,
    fontWeight: FontWeight.w700,
  );
  static TextStyle get soft =>
      TextStyle(color: Colors.white.withValues(alpha: 0.85), fontSize: 13);

  /// A white button on the card (its main action).
  static ButtonStyle get button => FilledButton.styleFrom(
    backgroundColor: Colors.white,
    foregroundColor: Tokens.primary,
    minimumSize: const Size(double.infinity, 48),
  );

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.fromLTRB(18, 18, 18, 16),
      decoration: BoxDecoration(
        // Solid deep orange: white text holds 4.9:1 on it (not on FPT orange), and cards stay flat like the web's.
        borderRadius: BorderRadius.circular(16),
        color: Tokens.primary,
      ),
      child: child,
    );
  }
}

/// A group of features on Home under a sentence-case heading: one white card of rows, like the web's student
/// Home list (icon, name, note, count, chevron), so the phone and the web read the same.
class FeatureSection extends StatelessWidget {
  const FeatureSection({super.key, required this.title, required this.tiles});

  final String title;
  final List<FeatureTile> tiles;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 8,
      children: [
        Padding(
          padding: const EdgeInsets.only(left: 4, top: 6),
          child: Text(
            title,
            style: const TextStyle(
              fontSize: 15,
              fontWeight: FontWeight.w600,
              color: Tokens.fg,
            ),
          ),
        ),
        Material(
          color: Tokens.surface,
          clipBehavior: Clip.antiAlias,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
            side: const BorderSide(color: Tokens.line),
          ),
          child: Column(
            children: [
              for (var i = 0; i < tiles.length; i++) ...[
                if (i > 0) const Divider(height: 1, indent: 68),
                tiles[i],
              ],
            ],
          ),
        ),
      ],
    );
  }
}

/// One feature on Home: an orange-wash icon square, its name, an optional short note and count, and a chevron.
class FeatureTile extends StatelessWidget {
  const FeatureTile({
    super.key,
    required this.icon,
    required this.label,
    required this.onTap,
    this.badge,
    this.note,
  });

  final IconData icon;
  final String label;
  final VoidCallback onTap;
  final int? badge;
  final String? note;

  @override
  Widget build(BuildContext context) {
    final count = badge ?? 0;
    return InkWell(
      onTap: onTap,
      child: ConstrainedBox(
        constraints: const BoxConstraints(minHeight: 64),
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
          child: Row(
            spacing: 14,
            children: [
              Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(
                  color: Tokens.brandSubtle,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Icon(icon, size: 22, color: Tokens.fgBrand),
              ),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 2,
                  children: [
                    Text(
                      label,
                      style: const TextStyle(
                        fontSize: 16,
                        fontWeight: FontWeight.w600,
                        color: Tokens.fg,
                      ),
                    ),
                    if (note != null)
                      Text(
                        note!,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          fontSize: 13,
                          color: Tokens.fgSecondary,
                        ),
                      ),
                  ],
                ),
              ),
              if (count > 0)
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 8,
                    vertical: 2,
                  ),
                  decoration: BoxDecoration(
                    color: Tone.error.mark,
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    '$count',
                    style: const TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: Colors.white,
                    ),
                  ),
                ),
              const Icon(Icons.chevron_right_rounded, color: Tokens.fgTertiary),
            ],
          ),
        ),
      ),
    );
  }
}

/// The phone's bottom bar: white, rounded on top, icon and label, the current one orange on a light orange pill.
class BottomBar extends StatelessWidget {
  const BottomBar({
    super.key,
    required this.items,
    required this.index,
    required this.onTap,
  });

  /// (icon, label for screen readers)
  final List<(IconData, String)> items;
  final int index;
  final ValueChanged<int> onTap;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: const BoxDecoration(
        color: Tokens.surface,
        borderRadius: BorderRadius.vertical(top: Radius.circular(24)),
        boxShadow: [
          BoxShadow(
            color: Color(0x1A1D1714),
            blurRadius: 12,
            offset: Offset(0, -2),
          ),
        ],
      ),
      child: SafeArea(
        top: false,
        child: SizedBox(
          // Grows with the phone's text size (M2).
          height: 48 + MediaQuery.textScalerOf(context).scale(20),
          child: Row(
            children: [
              for (var i = 0; i < items.length; i++)
                Expanded(
                  child: Semantics(
                    button: true,
                    selected: i == index,
                    label: items[i].$2,
                    child: InkWell(
                      onTap: () => onTap(i),
                      child: Center(
                        child: AnimatedContainer(
                          duration: const Duration(milliseconds: 200),
                          padding: const EdgeInsets.symmetric(
                            horizontal: 6,
                            vertical: 6,
                          ),
                          decoration: BoxDecoration(
                            color: i == index
                                ? Tokens.brandSubtle
                                : Colors.transparent,
                            borderRadius: BorderRadius.circular(14),
                          ),
                          // The label shows under the icon: icons alone are guesswork (ui-ux-pro-max nav rule).
                          child: ExcludeSemantics(
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(
                                  items[i].$1,
                                  size: 26,
                                  color: i == index
                                      ? Tokens.primary
                                      : Tokens.fgTertiary,
                                ),
                                Text(
                                  items[i].$2,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    fontSize: 12,
                                    fontWeight: i == index
                                        ? FontWeight.w600
                                        : FontWeight.w500,
                                    color: i == index
                                        ? Tokens.fgBrand
                                        : Tokens.fgSecondary,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

/// A heading between cards.
class Heading extends StatelessWidget {
  const Heading(this.text, {super.key, this.trailing});

  final String text;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(top: 4),
      child: Row(
        children: [
          Expanded(
            child: Text(
              text,
              style: const TextStyle(
                fontSize: 17,
                fontWeight: FontWeight.w600,
                color: Tokens.fg,
              ),
            ),
          ),
          ?trailing,
        ],
      ),
    );
  }
}

/// Milestones with done / current / upcoming dots (web `ProgressTimeline`, the rows of `TermSchedule`).
class Timeline extends StatelessWidget {
  const Timeline({super.key, required this.items});

  /// (title, time text, state: done|current|upcoming)
  final List<(String, String?, String)> items;

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        for (var i = 0; i < items.length; i++)
          IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              spacing: 12,
              children: [
                Column(
                  children: [
                    Container(
                      margin: const EdgeInsets.only(top: 3),
                      width: 14,
                      height: 14,
                      decoration: BoxDecoration(
                        shape: BoxShape.circle,
                        color: switch (items[i].$3) {
                          'done' => Tone.success.mark,
                          'current' => Tokens.primary,
                          _ => Tokens.surface,
                        },
                        border: Border.all(
                          color: items[i].$3 == 'upcoming'
                              ? Tokens.lineStrong
                              : Colors.transparent,
                          width: 2,
                        ),
                      ),
                    ),
                    if (i < items.length - 1)
                      Expanded(child: Container(width: 2, color: Tokens.line)),
                  ],
                ),
                Expanded(
                  child: Padding(
                    padding: const EdgeInsets.only(bottom: 12),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      spacing: 2,
                      children: [
                        Text(
                          items[i].$1,
                          style: TextStyle(
                            fontWeight: items[i].$3 == 'current'
                                ? FontWeight.w600
                                : FontWeight.w500,
                            color: items[i].$3 == 'upcoming'
                                ? Tokens.fgSecondary
                                : Tokens.fg,
                          ),
                        ),
                        if (items[i].$2 != null)
                          Text(
                            items[i].$2!,
                            style: const TextStyle(
                              fontSize: 13,
                              color: Tokens.fgTertiary,
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }
}

/// One tab of a [TabStrip]: its key, text, icon, an optional count and an attention dot.
typedef TabItem = ({
  String key,
  String text,
  IconData icon,
  int? count,
  bool dot,
});

/// The web's segmented tabs (My Room, Invoices) sized for a phone: equal cells in a white strip, the icon over the
/// text, the selected cell orange with white text; a count after the text, a dot when the tab needs attention.
class TabStrip extends StatelessWidget {
  const TabStrip({
    super.key,
    required this.items,
    required this.value,
    required this.onChanged,
  });

  final List<TabItem> items;
  final String value;
  final ValueChanged<String> onChanged;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(5),
      decoration: BoxDecoration(
        color: Tokens.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: Tokens.line),
      ),
      child: IntrinsicHeight(
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          spacing: 5,
          children: [
            for (final item in items)
              Expanded(
                child: Semantics(
                  selected: item.key == value,
                  button: true,
                  child: Material(
                    color: item.key == value
                        ? Tokens.primary
                        : Colors.transparent,
                    borderRadius: BorderRadius.circular(10),
                    child: InkWell(
                      borderRadius: BorderRadius.circular(10),
                      onTap: () => onChanged(item.key),
                      child: Padding(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 6,
                          vertical: 8,
                        ),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          spacing: 4,
                          children: [
                            Badge(
                              isLabelVisible: item.dot && item.key != value,
                              smallSize: 8,
                              backgroundColor: Tone.warning.mark,
                              child: Icon(
                                item.icon,
                                size: 20,
                                color: item.key == value
                                    ? Colors.white
                                    : Tokens.fgTertiary,
                              ),
                            ),
                            Text(
                              item.count == null
                                  ? item.text
                                  : '${item.text} (${item.count})',
                              textAlign: TextAlign.center,
                              maxLines: 2,
                              style: TextStyle(
                                fontSize: 12.5,
                                height: 1.25,
                                fontWeight: item.key == value
                                    ? FontWeight.w600
                                    : FontWeight.w500,
                                color: item.key == value
                                    ? Colors.white
                                    : Tokens.fgSecondary,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

/// An icon, a small name and its value under it (web `InfoRow`).
class InfoRow extends StatelessWidget {
  const InfoRow({
    super.key,
    required this.icon,
    required this.name,
    required this.value,
  });

  final IconData icon;
  final String name;
  final String value;

  @override
  Widget build(BuildContext context) {
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 10,
      children: [
        Padding(
          padding: const EdgeInsets.only(top: 2),
          child: Icon(icon, size: 17, color: Tokens.fgSecondary),
        ),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            spacing: 1,
            children: [
              Text(
                name,
                style: const TextStyle(fontSize: 13, color: Tokens.fgTertiary),
              ),
              Text(
                value,
                style: const TextStyle(
                  fontWeight: FontWeight.w500,
                  color: Tokens.fg,
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

/// One step of [Milestones]: its title, the text under it, a time, and whether it is done or the current one.
typedef Milestone = ({
  String title,
  String text,
  String? time,
  bool done,
  bool current,
});

/// Steps on a rail (web `StayActivityLogCard`): a green tick when done, an orange ring on the current one, a grey dot
/// for those ahead; the rail is green after a done step.
class Milestones extends StatelessWidget {
  const Milestones({super.key, required this.items});

  final List<Milestone> items;

  @override
  Widget build(BuildContext context) {
    return Column(
      children: [
        for (var i = 0; i < items.length; i++)
          IntrinsicHeight(
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              spacing: 12,
              children: [
                Column(
                  children: [
                    Container(
                      width: 24,
                      height: 24,
                      decoration: BoxDecoration(
                        shape: BoxShape.circle,
                        color: items[i].done
                            ? Tone.success.mark
                            : items[i].current
                            ? Tokens.brandSubtle
                            : Tokens.subtle,
                        border: items[i].done
                            ? null
                            : Border.all(
                                color: items[i].current
                                    ? Tokens.primary
                                    : Tokens.lineStrong,
                                width: 2,
                              ),
                      ),
                      child: items[i].done
                          ? const Icon(
                              Icons.check,
                              size: 15,
                              color: Colors.white,
                            )
                          : items[i].current
                          ? Center(
                              child: Container(
                                width: 8,
                                height: 8,
                                decoration: const BoxDecoration(
                                  color: Tokens.primary,
                                  shape: BoxShape.circle,
                                ),
                              ),
                            )
                          : null,
                    ),
                    if (i < items.length - 1)
                      Expanded(
                        child: Container(
                          width: 2,
                          margin: const EdgeInsets.symmetric(vertical: 3),
                          color: items[i].done
                              ? Tone.success.mark.withValues(alpha: 0.5)
                              : Tokens.line,
                        ),
                      ),
                  ],
                ),
                Expanded(
                  child: Padding(
                    padding: const EdgeInsets.only(bottom: 14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      spacing: 2,
                      children: [
                        Text(
                          items[i].title,
                          style: TextStyle(
                            fontWeight: items[i].done || items[i].current
                                ? FontWeight.w600
                                : FontWeight.w500,
                            color: items[i].current
                                ? Tokens.fgBrand
                                : (items[i].done
                                      ? Tokens.fg
                                      : Tokens.fgSecondary),
                          ),
                        ),
                        if (items[i].time != null)
                          Text(
                            items[i].time!,
                            style: const TextStyle(
                              fontSize: 12,
                              color: Tokens.fgTertiary,
                            ),
                          ),
                        if (items[i].text.isNotEmpty)
                          Text(
                            items[i].text,
                            style: const TextStyle(
                              fontSize: 13.5,
                              color: Tokens.fgSecondary,
                            ),
                          ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }
}

/// A segmented switch (web `Tabs` on a phone, Activity › Segmented).
class Segments extends StatelessWidget {
  const Segments({
    super.key,
    required this.items,
    required this.value,
    required this.onChanged,
  });

  final List<(String, String)> items;
  final String value;
  final ValueChanged<String> onChanged;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: double.infinity,
      child: SegmentedButton<String>(
        showSelectedIcon: false,
        style: SegmentedButton.styleFrom(
          selectedBackgroundColor: Tokens.brandSubtle,
          selectedForegroundColor: Tokens.fgBrand,
          foregroundColor: Tokens.fgSecondary,
          side: const BorderSide(color: Tokens.lineStrong),
        ),
        segments: [
          for (final (key, text) in items)
            ButtonSegment(value: key, label: Text(text)),
        ],
        selected: {value},
        onSelectionChanged: (s) => onChanged(s.first),
      ),
    );
  }
}

// ---------------------------------------------------------------- loading

/// First load of data: grey bars shaped like the cards that are coming (the web's skeleton), never a spinner in the
/// middle of the screen. Pulses softly; stays still when the phone asks for reduced motion.
class SkeletonList extends StatefulWidget {
  const SkeletonList({
    super.key,
    this.cards = 3,
    this.padding = const EdgeInsets.all(16),
  });

  final int cards;
  final EdgeInsets padding;

  @override
  State<SkeletonList> createState() => _SkeletonListState();
}

class _SkeletonListState extends State<SkeletonList>
    with SingleTickerProviderStateMixin {
  late final AnimationController _pulse = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 900),
  )..repeat(reverse: true);

  @override
  void dispose() {
    _pulse.dispose();
    super.dispose();
  }

  Widget _bar(double widthFactor, double height) => FractionallySizedBox(
    alignment: Alignment.centerLeft,
    widthFactor: widthFactor,
    child: Container(
      height: height,
      decoration: BoxDecoration(
        color: Tokens.line,
        borderRadius: BorderRadius.circular(6),
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final still = MediaQuery.maybeDisableAnimationsOf(context) ?? false;
    final body = ListView(
      padding: widget.padding,
      physics: const NeverScrollableScrollPhysics(),
      children: [
        for (var i = 0; i < widget.cards; i++)
          Container(
            margin: const EdgeInsets.only(bottom: 12),
            padding: const EdgeInsets.all(16),
            decoration: BoxDecoration(
              color: Tokens.surface,
              borderRadius: BorderRadius.circular(16),
              border: Border.all(color: Tokens.line),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 10,
              children: [
                _bar(0.45, 16),
                _bar(0.9, 12),
                _bar(i.isEven ? 0.7 : 0.6, 12),
              ],
            ),
          ),
      ],
    );
    return Semantics(
      label: t('Loading…', 'Đang tải…'),
      liveRegion: true,
      child: still
          ? body
          : FadeTransition(
              opacity: Tween(begin: 0.55, end: 1.0).animate(_pulse),
              child: body,
            ),
    );
  }
}

/// Spec "demo page redesign" §5.4: on a demo server every app bar shows the system clock (campus time), amber with
/// "+N d" while the server's clock runs ahead of real time.
class DemoClockChip extends StatefulWidget {
  const DemoClockChip({super.key});

  @override
  State<DemoClockChip> createState() => _DemoClockChipState();
}

class _DemoClockChipState extends State<DemoClockChip> {
  Timer? _tick;

  @override
  void initState() {
    super.initState();
    _tick = Timer.periodic(
      const Duration(seconds: 30),
      (_) => mounted ? setState(() {}) : null,
    );
  }

  @override
  void dispose() {
    _tick?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: Listenable.merge([demoOffset, demoServerNotifier]),
      builder: (context, _) {
        if (!demoServer) return const SizedBox.shrink();
        final seconds = demoOffset.value;
        final c = serverNow().toUtc().add(const Duration(hours: 7));
        String two(int n) => n.toString().padLeft(2, '0');
        final days = seconds ~/ 86400;
        final hours = (seconds % 86400 / 3600).round();
        final shift = days > 0
            ? t('+${days}d', '+${days}n')
            : t('+${hours < 1 ? 1 : hours}h', '+${hours < 1 ? 1 : hours}g');
        final ahead = seconds > 0;
        // No '· +45d' after the time: it cut page titles on a 360 dp phone. The amber chip says the clock runs ahead, and
        // a long press (and screen readers) say by how much.
        final text =
            '⏱ ${two(c.day)}/${two(c.month)} ${two(c.hour)}:${two(c.minute)}';
        final said = ahead
            ? t(
                'System time, $shift ahead of real time',
                'Giờ hệ thống, chạy trước giờ thật $shift',
              )
            : t('System time (real time)', 'Giờ hệ thống (giờ thật)');
        return Padding(
          padding: const EdgeInsets.symmetric(horizontal: 6),
          child: Tooltip(
            message: said,
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
              decoration: BoxDecoration(
                color: ahead ? const Color(0xFFFFF3E0) : Colors.white,
                borderRadius: BorderRadius.circular(999),
              ),
              child: Text(
                text,
                // A demo aid: it keeps its size so large text leaves room for the title.
                textScaler: TextScaler.noScaling,
                style: TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                  color: ahead
                      ? const Color(0xFF92400E)
                      : const Color(0xFF1F2328),
                  fontFeatures: const [FontFeature.tabularFigures()],
                ),
              ),
            ),
          ),
        );
      },
    );
  }
}

/// The end item of a row whose start is Expanded (a count, a tag, an amount, an action): it may shrink and wrap on a
/// narrow phone instead of overflowing, and it stays against the end. A bare Flexible split the row in two halves and
/// left the item in the middle ("0/1" beside "Roommates", "Mark all read").
class EndFit extends StatelessWidget {
  const EndFit({super.key, required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) => Flexible(
    child: Align(alignment: AlignmentDirectional.centerEnd, child: child),
  );
}
