// ignore: deprecated_member_use (MOB-26: material_ui would be a new dependency; the app still builds with 3.47)
import 'package:flutter/material.dart';

export 'ui.dart';
import 'labels_vi.g.dart';
import 'ui.dart' show SkeletonList, serverNow;

// ---------------------------------------------------------------- language (spec §11.6)

/// The app follows the phone's language: Vietnamese, else English.
bool isVietnamese() => WidgetsBinding.instance.platformDispatcher.locale.languageCode == 'vi';

/// The text in the phone's language.
String t(String en, String vi) => isVietnamese() ? vi : en;

/// Status and type labels of the API (English, contract "Statuses"), in Vietnamese when the phone is.
String label(String? text) {
  if (text == null || text.isEmpty) return '';
  if (!isVietnamese()) return text;
  final known = _labels[text];
  if (known != null) return known;
  final sent = apiLabels[text];
  if (sent != null) return sent;
  final dotted = text.contains(' · ');
  // Like the web's tr(): a joined text matches only keys built the same way before it is cut into parts.
  for (final p in _patterns) {
    if (dotted && !p.dotted) continue;
    final m = p.re.firstMatch(text);
    if (m == null) continue;
    var out = p.vi;
    for (final (i, name) in p.names.indexed) {
      out = out.replaceAll('{$name}', label(m[i + 1]));
    }
    return out;
  }
  // API texts joined with " · " ("Balance · Spring 2027", "2-bed · Premium"): each part, like the web's tr().
  if (text.contains(' · ')) return text.split(' · ').map(label).join(' · ');
  final bed = RegExp(r'^(\d+)-bed$').firstMatch(text);
  if (bed != null) return '${bed[1]} giường';
  final block = RegExp(r'^(Reception, )?Block (\S+)$').firstMatch(text);
  if (block != null) return '${block[1] != null ? 'Lễ tân, ' : ''}Tòa ${block[2]}';
  return text;
}

typedef _Pattern = ({RegExp re, List<String> names, String vi, bool dotted});

/// The API texts with values ("Pay by {date}"), the longest fixed text first.
final List<_Pattern> _patterns = () {
  final placeholder = RegExp(r'\{(\w+)\}');
  final keys = apiLabels.keys.where(placeholder.hasMatch).toList()
    ..sort((a, b) => b.replaceAll(placeholder, '').length.compareTo(a.replaceAll(placeholder, '').length));
  return [
    for (final k in keys)
      (
        re: RegExp(
          '^${k.splitMapJoin(placeholder, onMatch: (_) => '(.+?)', onNonMatch: RegExp.escape)}\$',
          dotAll: true,
        ),
        names: [for (final m in placeholder.allMatches(k)) m[1]!],
        vi: apiLabels[k]!,
        dotted: k.contains(' · '),
      ),
  ];
}();

const _labels = {
  'Unpaid': 'Chưa thanh toán',
  'Paid': 'Đã thanh toán',
  'Overdue': 'Quá hạn',
  'Awaiting confirmation': 'Chờ xác nhận',
  'Refunded': 'Đã hoàn tiền',
  'Void': 'Đã huỷ',
  'Upcoming': 'Sắp tới',
  'Assigned – unpaid': 'Đã xếp – chưa thanh toán',
  'Paid – waiting for the door code': 'Đã thanh toán – chờ mã cửa',
  'Resident': 'Đang ở',
  // Maintenance form (V193): categories and where the problem is.
  'Electrical': 'Điện',
  'Plumbing': 'Nước',
  'Air conditioning': 'Máy lạnh',
  'Furniture': 'Nội thất',
  'Internet': 'Internet',
  'Cleaning': 'Vệ sinh',
  'Other': 'Khác',
  'Sleeping and study area': 'Khu giường ngủ, bàn học',
  'Bathroom': 'Phòng tắm',
  'Balcony': 'Ban công',
  'Corridor': 'Hành lang',
  'Common area': 'Khu vực chung',
  'In your Room': 'Trong phòng của bạn',
  'Outside your Room': 'Ngoài phòng (khu chung)',
  'Submitted': 'Đã gửi',
  'Verifying': 'Đang kiểm tra',
  'Assigned': 'Đã giao',
  'In progress': 'Đang xử lý',
  'Resolved': 'Đã xử lý',
  'Closed': 'Đã đóng',
  'Pending': 'Đang chờ',
  'Approved': 'Đã duyệt',
  'Rejected': 'Bị từ chối',
  'Cancelled': 'Đã huỷ',
  'Continuing': 'Tiếp tục ở',
  'Awaiting extension': 'Chờ gia hạn',
  'Not continuing': 'Không tiếp tục',
  'Awaiting consent': 'Chờ đồng ý',
  'Waiting for Staff': 'Chờ nhân viên',
  'Ready': 'Sẵn sàng',
  'Not ready': 'Chưa sẵn sàng',
  'Not set': 'Chưa đặt',
  'In use': 'Đang dùng',
  'Broken': 'Hỏng',
  'In repair': 'Đang sửa',
  'Normal': 'Bình thường',
  'Urgent': 'Khẩn cấp',
  'Deposit': 'Tiền cọc',
  'Balance': 'Tiền phòng còn lại',
  'Utility Deposit (held until check-out)': 'Cọc điện nước (giữ đến khi trả phòng)',
  'Next-Term fee': 'Phí học kỳ sau',
  'Next-Term fee not paid': 'Chưa thanh toán phí học kỳ sau',
  'End of stay': 'Kết thúc hợp đồng ở',
  'Room change': 'Đổi phòng',
  'Basic': 'Cơ bản',
  'Standard': 'Tiêu chuẩn',
  'Premium': 'Cao cấp',
  'Utility': 'Điện nước',
  'Room fee': 'Phí phòng',
  'Damage': 'Bồi thường',
  'Notice sent': 'Đã gửi thông báo',
  'Checked out': 'Đã trả phòng',
  'Stay ended': 'Đã kết thúc hợp đồng ở',
  'Awaiting Deposit': 'Chờ đặt cọc',
  'Awaiting Roommate': 'Chờ bạn cùng phòng',
  'Under Review': 'Đang xét duyệt',
  'Waitlisted': 'Danh sách chờ',
  'Not placed': 'Chưa được xếp phòng',
  'Allocated': 'Đã xếp phòng',
  'Forfeited': 'Mất cọc',
  'Expired': 'Hết hạn',
  'Invited': 'Đã mời',
  'Accepted': 'Đã chấp nhận',
  'Declined': 'Đã từ chối',
  'Agreed': 'Đã đồng ý',
  'Opens soon': 'Sắp mở',
  'Open': 'Đang mở',
  'Verified': 'Đã xác minh',
  'Pending verification': 'Chờ xác minh',
  'Profile needed': 'Cần bổ sung hồ sơ',
  'Claimed': 'Đã báo chuyển khoản',
  'Warning': 'Cảnh báo',
  'Final warning': 'Cảnh báo cuối',
  'Terminated': 'Chấm dứt',
  'Registration': 'Đăng ký',
  'Finance': 'Tài chính',
  'Rules': 'Nội quy',
  'Operations': 'Vận hành',
  'Male': 'Nam',
  'Female': 'Nữ',
};

// ---------------------------------------------------------------- formats

/// `1.200.000 ₫` (VI) or `1,200,000 VND` (EN).
String money(num? amount) {
  final value = (amount ?? 0).round();
  final digits = value.abs().toString();
  final separator = isVietnamese() ? '.' : ',';
  final grouped = StringBuffer();
  for (var i = 0; i < digits.length; i++) {
    if (i > 0 && (digits.length - i) % 3 == 0) grouped.write(separator);
    grouped.write(digits[i]);
  }
  final sign = value < 0 ? '-' : '';
  return isVietnamese() ? '$sign$grouped ₫' : '$sign$grouped VND';
}

const _months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

String _two(int n) => n.toString().padLeft(2, '0');

String _dayOf(DateTime d) =>
    isVietnamese() ? '${_two(d.day)}/${_two(d.month)}/${d.year}' : '${d.day} ${_months[d.month - 1]} ${d.year}';

/// A calendar day `YYYY-MM-DD` as the user reads it; an instant (with a time) is the campus day it falls on (MOB-24).
String day(String? value) {
  if (value == null || value.isEmpty) return '—';
  if (value.length > 10) {
    final instant = DateTime.tryParse(value);
    if (instant != null) return _dayOf(instant.toUtc().add(const Duration(hours: 7)));
  }
  final parsed = DateTime.tryParse(value.length >= 10 ? value.substring(0, 10) : value);
  return parsed == null ? value : _dayOf(parsed);
}

/// Said for a reading [meterReading] cannot read.
String unclearReading() =>
    t('Enter a number such as 1360.5 (1.360 is unclear)', 'Hãy nhập một số như 1360,5 (1.360 không rõ nghĩa)');

/// A meter reading typed in Vietnamese (`1.360,5`, `12,5`) or English (`1,360.5`, `12.5`) style (MOB-29), the web's
/// `parseDecimal` rule: with both separators the last one is the decimal one; a lone one is the decimal one, except
/// with exactly three digits after it (`1.360` is ambiguous). Null when it is not a number.
num? meterReading(String text) {
  final s = text.trim().replaceAll(RegExp(r'\s'), '');
  final comma = s.lastIndexOf(',');
  final dot = s.lastIndexOf('.');
  if ((comma < 0) != (dot < 0) && RegExp(r'^-?\d+[.,]\d{3}$').hasMatch(s) && !RegExp(r'^-?0[.,]').hasMatch(s)) {
    return null;
  }
  final decimal = comma > dot ? ',' : '.';
  final thousands = decimal == ',' ? '.' : ',';
  final normal = (comma >= 0 && dot >= 0 ? s.replaceAll(thousands, '') : s).replaceFirst(decimal, '.');
  return RegExp(r'^-?\d+(\.\d+)?$').hasMatch(normal) ? num.parse(normal) : null;
}

/// An instant (fields ending in `At`) in campus time (Asia/Ho_Chi_Minh, UTC+7, no daylight saving) with the hour.
String moment(String? value) {
  if (value == null || value.isEmpty) return '—';
  final parsed = DateTime.tryParse(value);
  if (parsed == null) return value;
  final local = parsed.toUtc().add(const Duration(hours: 7));
  return '${_dayOf(local)} ${_two(local.hour)}:${_two(local.minute)}';
}

typedef Json = Map<String, dynamic>;

/// Reading the API's JSON: blank strings and nulls read as null.
extension JsonRead on Json {
  String? str(String name) {
    final value = this[name];
    if (value == null) return null;
    final text = '$value';
    return text.isEmpty ? null : text;
  }

  String text(String name) => str(name) ?? '';

  Json? obj(String name) {
    final value = this[name];
    return value is Map<String, dynamic> ? value : null;
  }

  List<Json> objects(String name) {
    final value = this[name];
    return value is List ? value.whereType<Map<String, dynamic>>().toList() : const [];
  }

  List<String> strings(String name) {
    final value = this[name];
    return value is List ? value.map((e) => '$e').toList() : const [];
  }

  num? number(String name) {
    final value = this[name];
    return value is num ? value : null;
  }

  bool flag(String name) => this[name] == true;
}

/// When registration of the round open now closes: Round 2 from the Round-1 results on (spec 2026-12-04 §4).
String? registrationCloses(Json? term) {
  if (term == null) return null;
  final results = DateTime.tryParse(term.str('resultsPublishedAt') ?? '');
  final round2 = term.str('round2ClosesAt') != null && results != null && !results.isAfter(serverNow());
  return round2 ? term.str('round2ClosesAt') : term.str('registrationClosesAt');
}

// ---------------------------------------------------------------- loading

/// Loads [fetch] once and shows the loading state, the error with Retry, or [builder] with the data and a reload.
class Loader<T> extends StatefulWidget {
  const Loader({super.key, required this.fetch, required this.builder});

  final Future<T> Function() fetch;
  final Widget Function(BuildContext context, T data, Future<void> Function() reload) builder;

  @override
  State<Loader<T>> createState() => _LoaderState<T>();
}

class _LoaderState<T> extends State<Loader<T>> {
  T? _data;
  Object? _error;
  bool _hasData = false;
  DateTime? _loadedAt;

  @override
  void initState() {
    super.initState();
    _reload();
  }

  Future<void> _reload() async {
    // a screen may close before its reload runs (a link that went back to a tab)
    if (!mounted) return;
    setState(() => _error = null);
    try {
      final data = await widget.fetch();
      if (mounted) {
        setState(() {
          _data = data;
          _hasData = true;
          _loadedAt = DateTime.now();
        });
      }
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = e);
      // A failed refresh keeps what is on screen, and says it is not fresh (MOB-07).
      final at = _loadedAt;
      if (_hasData && at != null) {
        final time = '${_two(at.hour)}:${_two(at.minute)}';
        ScaffoldMessenger.maybeOf(context)?.showSnackBar(
          SnackBar(
            content: Text(
              t(
                'Could not refresh: $e. Showing data from $time.',
                'Không làm mới được: $e. Đang hiện dữ liệu lúc $time.',
              ),
            ),
          ),
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_hasData) {
      return RefreshIndicator(onRefresh: _reload, child: widget.builder(context, _data as T, _reload));
    }
    if (_error != null) return ErrorBox(message: '$_error', retry: _reload);
    return const SkeletonList();
  }
}

/// One line in place of a card or row whose request failed: "Could not load [what] · Retry" (MOB-18, MOB-33).
class RetryRow extends StatelessWidget {
  const RetryRow({super.key, required this.what, required this.retry});

  /// What failed, e.g. "the door code".
  final String what;
  final VoidCallback retry;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Icon(Icons.error_outline, size: 18, color: Theme.of(context).colorScheme.error),
        const SizedBox(width: 8),
        Expanded(child: Text(t('Could not load $what.', 'Không tải được $what.'))),
        TextButton(onPressed: retry, child: Text(t('Retry', 'Thử lại'))),
      ],
    );
  }
}

class ErrorBox extends StatelessWidget {
  const ErrorBox({super.key, required this.message, this.retry});

  final String message;
  final VoidCallback? retry;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            message,
            style: TextStyle(color: Theme.of(context).colorScheme.error),
            textAlign: TextAlign.center,
          ),
          if (retry != null) ...[
            const SizedBox(height: 12),
            FilledButton(onPressed: retry, child: Text(t('Retry', 'Thử lại'))),
          ],
        ],
      ),
    );
  }
}
