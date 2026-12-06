// ignore: deprecated_member_use (MOB-26: material_ui would be a new dependency; the app still builds with 3.47)
import 'package:flutter/material.dart';

import '../api.dart';
import '../common.dart';
import '../files.dart';
import 'handover.dart';

/// Check-out (the student's side of the check-out at the desk, mirroring the check-in inventory): the check-out period
/// (the stay's end and the day to check out by), the student's check-out declaration of each item of the Bed and the
/// shared items (Good by default; worn, damaged or missing with a note) with a photo of each meter, Staff's check of
/// the Room, and the end (checked out: the furniture charges and the Utility Deposit settlement, read-only).
/// `GET /students/me/allocation`, `GET /students/me/furniture`, `PUT /students/me/furniture/report`,
/// `GET /students/me/check-out`, `POST /students/me/check-out/meters/photos`, `POST /students/me/check-out/submit`.
class CheckOutScreen extends StatelessWidget {
  const CheckOutScreen({super.key});

  static Future<Json?> _optional(String path) async {
    try {
      return await Api.get(path);
    } on ApiException {
      return null;
    }
  }

  @override
  Widget build(BuildContext context) {
    return SubPage(
      title: t('Check-out', 'Trả phòng'),
      body: Loader<List<Json?>>(
        fetch: () => Future.wait([
          _optional('/students/me/allocation'),
          _optional('/students/me/furniture'),
          _optional('/students/me/check-out'),
        ]),
        builder: (context, d, reload) => _CheckOut(allocation: d[0], furniture: d[1], charges: d[2], reload: reload),
      ),
    );
  }
}

class _CheckOut extends StatefulWidget {
  const _CheckOut({required this.allocation, required this.furniture, required this.charges, required this.reload});

  final Json? allocation;
  final Json? furniture;
  final Json? charges;
  final Future<void> Function() reload;

  @override
  State<_CheckOut> createState() => _CheckOutState();
}

class _CheckOutState extends State<_CheckOut> {
  /// The Room's items, replaced by the API's answer after a declaration.
  late List<Json> _items = widget.furniture?.objects('items') ?? const [];

  /// Bumped after a save, so the declaration starts again from what the API now holds.
  int _version = 0;

  /// What the declaration and the meter card hold now (they report it), for the Submit card.
  _DeclStatus? _decl;
  _MeterStatus? _meters;

  @override
  void didUpdateWidget(covariant _CheckOut old) {
    super.didUpdateWidget(old);
    if (!identical(old.furniture, widget.furniture)) {
      _items = widget.furniture?.objects('items') ?? const [];
      _version++;
    }
  }

  @override
  Widget build(BuildContext context) {
    final a = widget.allocation;
    final c = widget.charges;
    if (a == null && c == null) {
      return Cards(
        children: [
          EmptyState(
            icon: Icons.logout_rounded,
            title: t('No stay to check out of', 'Chưa có phòng để trả'),
            body: t(
              'Check-out opens when your stay ends or your contract is terminated.',
              'Thủ tục trả phòng mở khi kỳ ở kết thúc hoặc hợp đồng bị chấm dứt.',
            ),
          ),
        ],
      );
    }
    final termination = a?.obj('termination');
    final next = a?.obj('nextTerm');
    // A mover (next-Term Bed in another Room) checks out of this Room too (spec 2026-12-06 R4).
    final leaving = termination != null || next?.str('state') == 'Not continuing' || (next?.flag('moving') ?? false);
    final saved = c?.flag('saved') ?? false;
    final checkedOut = termination?.str('status') == 'Checked out' || c?.str('checkedOutAt') != null;
    final declared = _items.where((i) => i.str('reportedCondition') != null).length;
    final submittedAt = c?.str('declarationSubmittedAt');
    final locked = saved || checkedOut || submittedAt != null;

    final form = Cards(
      children: [
        if (checkedOut) _Done(charges: c),
        _Period(allocation: a, leaving: leaving, checkedOut: checkedOut),
        _Steps(declared: declared, submittedAt: submittedAt, checkedOut: checkedOut),
        if (!checkedOut) _StaffCheck(declared: declared, submittedAt: submittedAt),
        if (c != null && checkedOut) FurnitureCharges(data: c),
        if (_items.isNotEmpty)
          _Declaration(
            key: ValueKey(_version),
            items: _items,
            levels: c?.objects('conditionLevels') ?? const [],
            locked: locked,
            changed: (items) => setState(() {
              _items = items;
              _version++;
            }),
            status: (v) {
              if (v != _decl) setState(() => _decl = v);
            },
          ),
        if (c != null &&
            (!locked ||
                c.obj('studentMeters')?.obj('electricity') != null ||
                c.obj('studentMeters')?.obj('water') != null))
          _Meters(
            key: const ValueKey('meters'),
            data: c.obj('studentMeters') ?? const {},
            locked: locked,
            status: (v) {
              if (v != _meters) setState(() => _meters = v);
            },
          ),
        if (c != null && !locked) _Submit(declaration: _decl, meters: _meters, reload: widget.reload),
      ],
    );
    return LeaveGuard(dirty: () => !locked && (_decl?.unsaved ?? 0) > 0, child: form);
  }
}

/// The check-out period: when the stay ends, the day to check out by and how long is left, and why the stay ends.
class _Period extends StatelessWidget {
  const _Period({required this.allocation, required this.leaving, required this.checkedOut});

  final Json? allocation;
  final bool leaving;
  final bool checkedOut;

  @override
  Widget build(BuildContext context) {
    final a = allocation;
    final term = a?.obj('term');
    final termination = a?.obj('termination');
    final next = a?.obj('nextTerm');
    final by = termination?.str('moveOutBy') ?? next?.obj('window')?.str('checkOutBy') ?? next?.str('checkOutBy');
    final byDay = by == null ? null : DateTime.tryParse(by.length >= 10 ? by.substring(0, 10) : by);
    final now = serverNow();
    final left = byDay?.difference(DateTime(now.year, now.month, now.day)).inDays;
    final reason = termination != null
        ? joinDot([label(termination.str('reason')), termination.str('note')])
        : (next?.str('endReason') == null ? null : label(next!.str('endReason')));

    final (String tag, Tone tone) = checkedOut
        ? (t('Checked out', 'Đã trả phòng'), Tone.success)
        : left != null && left < 0
        ? (t('Overdue', 'Quá hạn'), Tone.error)
        : leaving
        ? (t('Check-out period', 'Đang trong kỳ trả phòng'), Tone.warning)
        : (t('Not yet', 'Chưa đến kỳ'), Tone.neutral);

    return Panel(
      border: left != null && left < 0 && !checkedOut ? Tone.error.mark.withValues(alpha: 0.5) : null,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 12,
        children: [
          Row(
            spacing: 10,
            children: [
              Container(
                width: 36,
                height: 36,
                decoration: BoxDecoration(color: Tokens.brandSubtle, borderRadius: BorderRadius.circular(9)),
                child: const Icon(Icons.logout_rounded, size: 19, color: Tokens.fgBrand),
              ),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 2,
                  children: [
                    Text(
                      t('Check-out period', 'Kỳ trả phòng'),
                      style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
                    ),
                    if (a?.str('room') != null)
                      Text(
                        roomBed(a!.str('room'), a.str('bed')),
                        style: const TextStyle(fontSize: 13, color: Tokens.fgSecondary),
                      ),
                  ],
                ),
              ),
              EndFit(child: Tag(tag, tone: tone)),
            ],
          ),
          if (term?.str('stayEnd') != null)
            InfoRow(
              icon: Icons.event_busy_outlined,
              name: t('Stay ends', 'Kỳ ở kết thúc'),
              value: day(term!.str('stayEnd')),
            ),
          if (by != null && !checkedOut)
            InfoRow(
              icon: Icons.event_outlined,
              name: t('Check out at the desk by', 'Trả phòng tại quầy trước'),
              value: left == null
                  ? day(by)
                  : '${day(by)} · ${left < 0
                        ? t('${-left} days late', 'trễ ${-left} ngày')
                        : left == 0
                        ? t('today', 'hôm nay')
                        : t('$left days left', 'còn $left ngày')}',
            ),
          if (reason != null && reason.isNotEmpty)
            InfoRow(icon: Icons.info_outline, name: t('Reason', 'Lý do'), value: reason),
          if (!leaving && !checkedOut)
            Text(
              t(
                'Your check-out period has not started. You can still declare an item that got worse during your stay.',
                'Chưa đến kỳ trả phòng. Bạn vẫn có thể kê khai món đồ bị xấu đi trong kỳ ở.',
              ),
              style: const TextStyle(fontSize: 13.5, color: Tokens.fgSecondary),
            ),
        ],
      ),
    );
  }
}

/// The four steps of a check-out, like the check-in inventory's.
class _Steps extends StatelessWidget {
  const _Steps({required this.declared, required this.submittedAt, required this.checkedOut});

  final int declared;
  final String? submittedAt;
  final bool checkedOut;

  @override
  Widget build(BuildContext context) {
    return Section(
      title: t('Check-out steps', 'Các bước trả phòng'),
      children: [
        const SizedBox(height: 12),
        Milestones(
          items: [
            (
              title: t('Your furniture declaration', 'Bạn kê khai nội thất'),
              text: declared > 0
                  ? t(
                      '$declared items declared worn, damaged or missing.',
                      'Đã kê khai $declared món hao mòn, hư hỏng hoặc mất.',
                    )
                  : t(
                      'Photograph every item, declare what is not Good, take a photo of each meter and submit.',
                      'Chụp ảnh mọi món, kê khai món không còn nguyên vẹn, chụp ảnh đồng hồ điện, nước rồi nộp.',
                    ),
              time: submittedAt == null ? null : moment(submittedAt),
              done: submittedAt != null || checkedOut,
              current: submittedAt == null && !checkedOut,
            ),
            (
              title: t('You are checked out', 'Bạn hoàn tất trả phòng'),
              text: t(
                'Submitting with your meter readings checks you out at once; Staff verify the Room afterwards.',
                'Nộp kê khai kèm chỉ số đồng hồ là hoàn tất trả phòng ngay; nhân viên kiểm tra phòng sau.',
              ),
              time: null,
              done: checkedOut,
              current: submittedAt != null && !checkedOut,
            ),
            (
              title: t('Settlement sent to you', 'Gửi kết quả quyết toán'),
              text: t(
                'You get the settlement right away: furniture damage, final utilities and the deposit refund (paid after the next Term\'s check-in ends) or an Invoice.',
                'Bạn nhận kết quả quyết toán ngay: khoản hư hỏng, tiền điện nước cuối và khoản hoàn cọc (trả sau khi hết hạn nhận phòng của học kỳ sau) hoặc hóa đơn.',
              ),
              time: null,
              done: checkedOut,
              current: false,
            ),
            (
              title: t('Checked out', 'Hoàn tất trả phòng'),
              text: t(
                'The rest of the deposit is refunded to your refund account.',
                'Phần cọc còn lại được hoàn vào tài khoản nhận hoàn tiền.',
              ),
              time: null,
              done: checkedOut,
              current: false,
            ),
          ],
        ),
      ],
    );
  }
}

/// The check-out declaration: every item of the student's Bed and the shared items, Good by default; a worn, damaged
/// or missing item with a note. Saves only what changed; read-only once Staff have checked the Room.
class _Declaration extends StatefulWidget {
  const _Declaration({
    super.key,
    required this.items,
    required this.levels,
    required this.locked,
    required this.changed,
    required this.status,
  });

  final List<Json> items;
  final List<Json> levels;
  final bool locked;
  final ValueChanged<List<Json>> changed;

  /// What it holds now: items with a photo, items, unsaved changes.
  final ValueChanged<_DeclStatus> status;

  @override
  State<_Declaration> createState() => _DeclarationState();
}

class _DeclarationState extends State<_Declaration> {
  late final List<Json> _reportable = widget.items
      .where((i) => i.str('itemId') != null && i['reportable'] != false)
      .toList();
  late final Map<String, String> _conditions = {
    for (final i in _reportable) i.text('itemId'): i.str('reportedCondition') ?? 'Good',
  };
  late final Map<String, TextEditingController> _notes = {
    for (final i in _reportable) i.text('itemId'): TextEditingController(text: i.text('reportedNote')),
  };

  /// What the API holds for each item: its condition and note.
  late final Map<String, (String, String)> _base = {
    for (final i in _reportable) i.text('itemId'): (i.str('reportedCondition') ?? 'Good', i.text('reportedNote')),
  };
  late final Map<String, List<Json>> _photos = {
    for (final i in _reportable) i.text('itemId'): [...i.objects('reportedPhotos')],
  };
  bool _busy = false;

  /// A submitted declaration is folded: it opens on request.
  bool _open = false;

  /// The item whose photo is uploading.
  String? _uploading;
  Map<String, String> _errors = const {};

  @override
  void dispose() {
    for (final n in _notes.values) {
      n.dispose();
    }
    super.dispose();
  }

  String _place(Json i) => i.flag('personal') && i.str('bed') != null
      ? t('Bed ${i.text('bed')}', 'Giường ${i.text('bed')}')
      : t('Shared', 'Dùng chung');

  bool _changed(Json i) {
    final id = i.text('itemId');
    final (was, wasNote) = _base[id]!;
    final now = _conditions[id]!;
    if (now != was) return true;
    return now != 'Good' && _notes[id]!.text.trim() != wasNote;
  }

  /// A worn, damaged or missing item without a photo (photos are required at check-out).
  bool _needsPhoto(Json i) {
    final id = i.text('itemId');
    return _conditions[id] != 'Good' && _photos[id]!.isEmpty;
  }

  /// Saves one item's declaration; resolves to the Room's items.
  Future<List<Json>> _put(String id) async {
    final note = _notes[id]!.text.trim();
    final condition = _conditions[id]!;
    final mine = await Api.put('/students/me/furniture/report', {
      'itemId': id,
      'condition': condition,
      if (condition != 'Good' && note.isNotEmpty) 'note': note,
    });
    _base[id] = (condition, condition == 'Good' ? '' : note);
    return mine.objects('items');
  }

  /// Takes a photo with the camera and adds it to the item's declaration (saved first when it changed).
  Future<void> _takePhoto(Json i) async {
    final id = i.text('itemId');
    final shot = await takePhotoFor('checkout-item|$id');
    if (shot != null && mounted) await _upload(id, shot);
  }

  /// A photo taken just before Android ended the app behind the camera.
  @override
  void initState() {
    super.initState();
    recoverPhoto('checkout-item').then((lost) {
      if (lost != null && mounted && _photos.containsKey(lost.$1)) _upload(lost.$1, lost.$2);
    });
  }

  Future<void> _upload(String id, Picked shot) async {
    setState(() => _uploading = id);
    final photo = await attempt(
      () => Api.multipart('/students/me/furniture/report/photos', {'itemId': id}, [('photo', shot.path)]),
      success: t('Photo added', 'Đã thêm ảnh'),
    );
    if (!mounted) return;
    setState(() {
      _uploading = null;
      if (photo != null) _photos[id]!.add(photo);
    });
  }

  Future<void> _removePhoto(String id, String photoId) async {
    final ok = await confirm(
      context,
      title: t('Remove this photo?', 'Xoá ảnh này?'),
      yes: t('Remove', 'Xoá'),
      no: t('Back', 'Quay lại'),
      danger: true,
    );
    if (!ok) return;
    final done = await attempt(
      () => Api.delete('/students/me/furniture/report/photos/${Uri.encodeComponent(photoId)}'),
    );
    if (done != null && mounted) setState(() => _photos[id]!.removeWhere((p) => p.text('id') == photoId));
  }

  Future<void> _save() async {
    final changed = _reportable.where(_changed).toList();
    if (changed.isEmpty) return;
    setState(() {
      _busy = true;
      _errors = const {};
    });
    List<Json>? latest;
    try {
      for (final i in changed) {
        latest = await _put(i.text('itemId'));
      }
      toast(
        t(
          'Check-out declaration saved. Staff check it at the desk.',
          'Đã lưu kê khai trả phòng. Nhân viên sẽ đối chiếu tại quầy.',
        ),
      );
      if (latest != null) widget.changed(latest);
    } on ApiException catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _errors = e.fields;
      });
      if (e.fields.isEmpty) toast(e.message, error: true);
      if (latest != null) widget.changed(latest);
    }
  }

  Widget _item(Json i) {
    final id = i.text('itemId');
    final condition = _conditions[id]!;
    final locked = widget.locked;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: condition == 'Good' ? Tokens.surface : conditionTone(condition).bg.withValues(alpha: 0.5),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(
          color: condition == 'Good' ? Tokens.line : conditionTone(condition).mark.withValues(alpha: 0.4),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 10,
        children: [
          Row(
            spacing: 8,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 2,
                  children: [
                    Text(furnitureName(i), style: const TextStyle(fontWeight: FontWeight.w600)),
                    Text(
                      joinDot([_place(i), i.str('assetCode')]),
                      style: const TextStyle(fontSize: 12.5, color: Tokens.fgSecondary),
                    ),
                  ],
                ),
              ),
              if (locked) Tag(conditionName(condition, widget.levels), tone: conditionTone(condition)),
            ],
          ),
          if (!locked)
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (final c in furnitureConditions)
                  ChoiceChip(
                    label: Text(conditionName(c, widget.levels)),
                    selected: condition == c,
                    showCheckmark: false,
                    selectedColor: conditionTone(c).bg,
                    side: BorderSide(color: condition == c ? conditionTone(c).mark : Tokens.line),
                    labelStyle: TextStyle(
                      color: condition == c ? conditionTone(c).fg : Tokens.fg,
                      fontWeight: condition == c ? FontWeight.w600 : FontWeight.w400,
                    ),
                    onSelected: (_) => setState(() => _conditions[id] = c),
                  ),
              ],
            ),
          if (condition != 'Good' && !locked)
            Input(
              controller: _notes[id]!,
              label: t('Note', 'Ghi chú'),
              hint: t('e.g. Broken chair leg, missing locker key…', 'Ví dụ: Gãy chân ghế, mất chìa khóa tủ…'),
              maxLength: 300,
              error: _errors['note'],
              onChanged: (_) => setState(() {}),
            )
          else if (condition != 'Good' && i.str('reportedNote') != null)
            Text(i.text('reportedNote'), style: const TextStyle(fontSize: 13, color: Tokens.fgSecondary)),
          if (_photos[id]!.isNotEmpty)
            PhotoThumbs(photos: _photos[id]!, onRemove: locked ? null : (photoId) => _removePhoto(id, photoId)),
          if (!locked)
            OutlinedButton.icon(
              onPressed: _uploading == null ? () => _takePhoto(i) : null,
              icon: _uploading == id
                  ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.photo_camera_outlined, size: 18),
              label: Text(
                _photos[id]!.isEmpty ? t('Take a photo', 'Chụp ảnh') : t('Take another photo', 'Chụp thêm ảnh'),
                semanticsLabel: '${t('Take a photo', 'Chụp ảnh')}: ${furnitureName(i)}',
              ),
            ),
          if (!locked && _photos[id]!.isEmpty)
            Note(t('Take at least one photo of this item.', 'Cần chụp ít nhất 1 ảnh cho món này.')),
        ],
      ),
    );
  }

  /// A small figure of the submitted declaration.
  Widget _stat(IconData icon, String value, String name, {Tone? tone}) => Expanded(
    child: Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
      decoration: BoxDecoration(color: tone?.bg ?? Tokens.subtle, borderRadius: BorderRadius.circular(12)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 4,
        children: [
          Icon(icon, size: 18, color: tone?.fg ?? Tokens.fgSecondary),
          Text(
            value,
            style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700, color: tone?.fg ?? Tokens.fg),
          ),
          Text(name, style: const TextStyle(fontSize: 12, color: Tokens.fgSecondary)),
        ],
      ),
    ),
  );

  /// Opens or folds the items of the submitted declaration.
  Widget _toggle() => InkWell(
    borderRadius: BorderRadius.circular(10),
    onTap: () => setState(() => _open = !_open),
    child: Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Row(
        children: [
          Expanded(
            child: Text(
              _open ? t('Hide the items', 'Thu gọn') : t('See each item and its photos', 'Xem từng món và ảnh'),
              style: const TextStyle(fontWeight: FontWeight.w600, color: Tokens.fgBrand),
            ),
          ),
          Icon(_open ? Icons.expand_less : Icons.expand_more, color: Tokens.fgBrand),
        ],
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final mine = _reportable.where((i) => i.flag('personal')).toList();
    final shared = _reportable.where((i) => !i.flag('personal')).toList();
    final pending = _reportable.where(_changed).length;
    final missing = _reportable.where(_needsPhoto).length;
    final declared = _conditions.values.where((c) => c != 'Good').length;
    final status = (
      photographed: _reportable.where((i) => _photos[i.text('itemId')]!.isNotEmpty).length,
      total: _reportable.length,
      unsaved: pending,
    );
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) widget.status(status);
    });

    Widget group(String title, List<Json> items) => Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 8,
      children: [
        Text(
          title,
          style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600, color: Tokens.fgSecondary),
        ),
        for (final i in items) _item(i),
      ],
    );

    return Section(
      title: t('Check-out furniture report', 'Kê khai nội thất trả phòng'),
      subtitle: widget.locked
          ? t(
              'Your declaration is submitted and kept with the check-out record.',
              'Kê khai của bạn đã nộp và được lưu kèm biên bản trả phòng.',
            )
          : t(
              'Take a photo of every item before you leave. Leave it Good, or choose its condition and add a note.',
              'Chụp ảnh từng món trước khi rời đi. Để Nguyên vẹn, hoặc chọn tình trạng và ghi chú.',
            ),
      trailing: widget.locked
          ? Tag(
              declared > 0
                  ? t('$declared not Good', '$declared món không nguyên vẹn')
                  : t('All Good', 'Tất cả nguyên vẹn'),
              tone: declared > 0 ? Tone.warning : Tone.success,
            )
          : (declared > 0 ? Tag('$declared', tone: Tone.warning) : null),
      children: [
        const SizedBox(height: 12),
        if (widget.locked) ...[
          Row(
            spacing: 8,
            children: [
              _stat(Icons.inventory_2_outlined, '${_reportable.length}', t('Items', 'Món')),
              _stat(
                Icons.report_gmailerrorred_outlined,
                '$declared',
                t('Not Good', 'Không nguyên vẹn'),
                tone: declared > 0 ? Tone.warning : null,
              ),
              _stat(Icons.photo_camera_outlined, '${status.photographed}/${status.total}', t('With a photo', 'Có ảnh')),
            ],
          ),
          const SizedBox(height: 8),
          _toggle(),
        ],
        if (!widget.locked || _open)
          Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            spacing: 16,
            children: [
              if (mine.isNotEmpty) group(t('Your Bed', 'Giường của bạn'), mine),
              if (shared.isNotEmpty) group(t('Shared items', 'Đồ dùng chung'), shared),
              if (_reportable.isEmpty)
                Text(
                  t('No items to declare.', 'Không có món nào để kê khai.'),
                  style: const TextStyle(color: Tokens.fgSecondary),
                ),
              if (!widget.locked && missing > 0)
                Note(
                  t(
                    '$missing declared items still need a photo before you can save.',
                    'Còn $missing món đã kê khai chưa có ảnh, chưa thể lưu.',
                  ),
                  error: true,
                ),
              if (!widget.locked && _reportable.isNotEmpty && pending == 0)
                Row(
                  spacing: 8,
                  children: [
                    Icon(Icons.check_circle, size: 18, color: Tone.success.mark),
                    Expanded(
                      child: Text(
                        t(
                          'Saved. Take the photos still missing, then submit the declaration below.',
                          'Đã lưu. Chụp nốt ảnh còn thiếu rồi nộp kê khai ở bên dưới.',
                        ),
                        style: const TextStyle(fontSize: 13, color: Tokens.fgSecondary),
                      ),
                    ),
                  ],
                )
              else if (!widget.locked && _reportable.isNotEmpty)
                BusyButton(
                  label: t('Save declaration ($pending)', 'Lưu kê khai ($pending)'),
                  icon: Icons.save_outlined,
                  busy: _busy,
                  onPressed: missing == 0 ? _save : null,
                ),
            ],
          ),
      ],
    );
  }
}

/// Before Staff's check: what to bring and what happens at the desk.
class _StaffCheck extends StatelessWidget {
  const _StaffCheck({required this.declared, required this.submittedAt});

  final int declared;
  final String? submittedAt;

  @override
  Widget build(BuildContext context) {
    if (submittedAt != null) {
      return Alert(
        tone: Tone.success,
        title: t('Declaration submitted', 'Đã nộp kê khai trả phòng'),
        body: t(
          'Submitted ${moment(submittedAt)}. Staff check your Room and confirm your check-out; you get a notification with the settlement: the refund or the Invoice.',
          'Đã nộp lúc ${moment(submittedAt)}. Nhân viên sẽ kiểm tra phòng và xác nhận trả phòng; bạn sẽ nhận thông báo kết quả quyết toán: khoản hoàn cọc hoặc hóa đơn.',
        ),
      );
    }
    return Alert(
      tone: Tone.info,
      title: t('Next: submit to check out', 'Bước sau: nộp kê khai để trả phòng'),
      body: t(
        'Submit your declaration${declared > 0 ? ' ($declared declared items)' : ''} with the meter photos and readings before the deadline. Submitting checks you out at once and gives you the settlement; a refund is paid after the next Term\'s check-in ends, and damage Staff find until then is taken from it.',
        'Hãy nộp kê khai${declared > 0 ? ' ($declared món đã kê khai)' : ''} kèm ảnh và chỉ số đồng hồ trước hạn. Nộp là hoàn tất trả phòng và có kết quả quyết toán ngay; khoản hoàn được trả sau khi hết hạn nhận phòng của học kỳ sau, hư hỏng nhân viên phát hiện trước đó sẽ được trừ vào.',
      ),
    );
  }
}

/// The end: checked out, and what is refunded from the Utility Deposit.
class _Done extends StatelessWidget {
  const _Done({required this.charges});

  final Json? charges;

  @override
  Widget build(BuildContext context) {
    final refund = charges?.obj('settlement')?.number('refund');
    final at = charges?.str('checkedOutAt');
    final flag = charges?.obj('flag');
    final done = Alert(
      tone: Tone.success,
      title: at == null
          ? t('Check-out completed', 'Trả phòng thành công')
          : t('Check-out completed · ${moment(at)}', 'Trả phòng thành công · ${moment(at)}'),
      body: refund != null && refund > 0
          ? t(
              '${money(refund)} of your Utility Deposit is refunded to your refund account.',
              '${money(refund)} tiền cọc điện nước được hoàn vào tài khoản nhận hoàn tiền của bạn.',
            )
          : refund != null && refund < 0
          ? t(
              'You still owe ${money(-refund)}: it is invoiced to you, see Payments.',
              'Bạn còn thiếu ${money(-refund)}: đã lập hóa đơn, xem ở mục Thanh toán.',
            )
          : t('Thank you for staying with us.', 'Cảm ơn bạn đã ở tại ký túc xá.'),
    );
    if (flag == null) return done;
    // Staff flagged the report (spec 2026-12-06 R6): the refund waits until they verify it.
    final verified = flag.str('verifiedAt') != null;
    final note = flag.str('note') ?? '';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        done,
        const SizedBox(height: 12),
        Alert(
          tone: verified ? Tone.info : Tone.warning,
          title: verified
              ? t('Staff verified your report', 'Nhân viên đã xác minh báo cáo của bạn')
              : t('Staff are checking your report', 'Nhân viên đang kiểm tra lại báo cáo của bạn'),
          body: verified
              ? t('Your settlement was corrected by the difference.', 'Quyết toán của bạn đã được điều chỉnh theo phần chênh lệch.')
              : t(
                  'Your refund waits until they verify it. Their note: $note',
                  'Khoản hoàn tiền chờ đến khi xác minh xong. Ghi chú: $note',
                ),
        ),
      ],
    );
  }
}

/// The two photos the student takes before checking out: the electricity meter and the water meter; the student types
/// the readings in [_Submit]. A photo taken again replaces the earlier one. `POST /students/me/check-out/meters/photos` (`meter`: `ELECTRICITY` | `WATER`).
class _Meters extends StatefulWidget {
  const _Meters({super.key, required this.data, required this.locked, required this.status});

  final Json data;
  final bool locked;

  /// Which of the two photos are there.
  final ValueChanged<_MeterStatus> status;

  @override
  State<_Meters> createState() => _MetersState();
}

class _MetersState extends State<_Meters> {
  late Json? _electricity = widget.data.obj('electricity');
  late Json? _water = widget.data.obj('water');

  /// The meter being uploaded (`ELECTRICITY` or `WATER`).
  String? _uploading;

  /// A photo taken just before Android ended the app behind the camera.
  @override
  void initState() {
    super.initState();
    recoverPhoto('checkout-meters').then((lost) {
      if (lost != null && mounted && (lost.$1 == 'ELECTRICITY' || lost.$1 == 'WATER')) _upload(lost.$1, lost.$2);
    });
  }

  Future<void> _take(String meter) async {
    final shot = await takePhotoFor('checkout-meters|$meter');
    if (shot != null && mounted) await _upload(meter, shot);
  }

  Future<void> _upload(String meter, Picked shot) async {
    setState(() => _uploading = meter);
    final photo = await attempt(
      () => Api.multipart('/students/me/check-out/meters/photos', {'meter': meter}, [('photo', shot.path)]),
      success: t('Photo sent to Staff', 'Đã gửi ảnh cho nhân viên'),
    );
    if (!mounted) return;
    setState(() {
      _uploading = null;
      if (photo != null) {
        if (meter == 'ELECTRICITY') {
          _electricity = photo;
        } else {
          _water = photo;
        }
      }
    });
  }

  Widget _tile(String meter, IconData icon, Color color, String name, Json? photo) {
    final busy = _uploading == meter;
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(color: color.withValues(alpha: 0.08), borderRadius: BorderRadius.circular(12)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 10,
        children: [
          Row(
            spacing: 10,
            children: [
              Container(
                width: 34,
                height: 34,
                decoration: BoxDecoration(color: color.withValues(alpha: 0.16), borderRadius: BorderRadius.circular(9)),
                child: Icon(icon, size: 19, color: color),
              ),
              Expanded(
                child: Text(name, style: const TextStyle(fontSize: 14.5, fontWeight: FontWeight.w600)),
              ),
              EndFit(
                child: photo != null
                    ? Tag(t('Photo taken', 'Đã chụp'), tone: Tone.success)
                    : Tag(t('No photo yet', 'Chưa có ảnh'), tone: Tone.warning),
              ),
            ],
          ),
          if (photo != null) PhotoThumbs(photos: [photo]),
          if (!widget.locked)
            OutlinedButton.icon(
              onPressed: _uploading != null ? null : () => _take(meter),
              icon: busy
                  ? const SizedBox(width: 18, height: 18, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.photo_camera_outlined, size: 18),
              label: Text(
                photo == null ? t('Take a photo of the meter', 'Chụp ảnh đồng hồ') : t('Take it again', 'Chụp lại'),
              ),
            ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final status = (electricity: _electricity != null, water: _water != null);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) widget.status(status);
    });
    final locked = widget.locked;
    return Section(
      title: t('Meter photos', 'Ảnh đồng hồ điện nước'),
      trailing: locked ? Tag(t('Submitted', 'Đã nộp'), tone: Tone.success) : null,
      subtitle: locked
          ? t('Staff check your readings against these photos.', 'Nhân viên đối chiếu chỉ số bạn nhập với các ảnh này.')
          : t(
              "Take one photo of the Room's electricity meter and one of the water meter, with the numbers readable, then type the readings when you submit.",
              'Chụp 1 ảnh đồng hồ điện và 1 ảnh công tơ nước của phòng, thấy rõ chỉ số, rồi nhập chỉ số khi nộp.',
            ),
      children: [
        const SizedBox(height: 12),
        Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          spacing: 10,
          children: [
            _tile(
              'ELECTRICITY',
              Icons.bolt_rounded,
              const Color(0xFFF59E0B),
              t('Electricity meter', 'Đồng hồ điện'),
              _electricity,
            ),
            _tile('WATER', Icons.water_drop_rounded, const Color(0xFF0EA5E9), t('Water meter', 'Công tơ nước'), _water),
          ],
        ),
      ],
    );
  }
}

typedef _DeclStatus = ({int photographed, int total, int unsaved});
typedef _MeterStatus = ({bool electricity, bool water});

/// Submitting the check-out declaration: what is still missing, then the button (`POST /students/me/check-out/submit`).
/// It is final and checks the student out with the readings they type; Staff verify the Room afterwards.
class _Submit extends StatefulWidget {
  const _Submit({required this.declaration, required this.meters, required this.reload});

  final _DeclStatus? declaration;
  final _MeterStatus? meters;
  final Future<void> Function() reload;

  @override
  State<_Submit> createState() => _SubmitState();
}

class _SubmitState extends State<_Submit> {
  bool _busy = false;
  final _electricity = TextEditingController();
  final _water = TextEditingController();

  @override
  void dispose() {
    _electricity.dispose();
    _water.dispose();
    super.dispose();
  }

  num? _reading(TextEditingController c) => num.tryParse(c.text.trim().replaceAll(',', '.'));

  Future<void> _submit() async {
    final ok = await confirm(
      context,
      title: t('Submit your check-out declaration?', 'Nộp kê khai trả phòng?'),
      body: t(
        'This checks you out now: you cannot change the items, photos or readings afterwards, and you get the settlement right away.',
        'Thao tác này hoàn tất trả phòng ngay: bạn không thể sửa tình trạng, ảnh hay chỉ số nữa và sẽ nhận kết quả quyết toán ngay.',
      ),
      yes: t('Submit', 'Nộp'),
      no: t('Back', 'Quay lại'),
    );
    if (!ok) return;
    setState(() => _busy = true);
    final done = await attempt(
      () => Api.post('/students/me/check-out/submit', {
        'electricity': _reading(_electricity),
        'water': _reading(_water),
      }),
      success: t('You are checked out.', 'Bạn đã hoàn tất trả phòng.'),
    );
    if (mounted) setState(() => _busy = false);
    if (done != null) await widget.reload();
  }

  @override
  Widget build(BuildContext context) {
    final d = widget.declaration;
    final m = widget.meters;
    final photosDone = d != null && d.photographed == d.total;
    final saved = d != null && d.unsaved == 0;
    final metersDone = m != null && m.electricity && m.water;
    final readings = _reading(_electricity) != null && _reading(_water) != null;
    final ready = photosDone && saved && metersDone && readings;

    Widget row(bool ok, String text) => Row(
      spacing: 8,
      children: [
        Icon(
          ok ? Icons.check_circle : Icons.radio_button_unchecked,
          size: 18,
          color: ok ? Tone.success.mark : Tokens.fgTertiary,
        ),
        Expanded(child: Text(text, style: const TextStyle(fontSize: 13.5))),
      ],
    );

    return Section(
      title: t('Submit the declaration', 'Nộp kê khai trả phòng'),
      subtitle: t('Submitting checks you out.', 'Nộp là hoàn tất trả phòng.'),
      children: [
        const SizedBox(height: 12),
        Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          spacing: 8,
          children: [
            row(
              photosDone,
              t(
                'A photo of every item (${d?.photographed ?? 0}/${d?.total ?? 0})',
                'Ảnh của mọi món (${d?.photographed ?? 0}/${d?.total ?? 0})',
              ),
            ),
            row(saved, t('Declaration saved', 'Đã lưu kê khai')),
            row(metersDone, t('A photo of the electricity and the water meter', 'Ảnh đồng hồ điện và công tơ nước')),
            TextField(
              controller: _electricity,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              decoration: InputDecoration(labelText: t('Electricity reading (kWh)', 'Chỉ số điện (kWh)')),
              onChanged: (_) => setState(() {}),
            ),
            TextField(
              controller: _water,
              keyboardType: const TextInputType.numberWithOptions(decimal: true),
              decoration: InputDecoration(labelText: t('Water reading (m³)', 'Chỉ số nước (m³)')),
              onChanged: (_) => setState(() {}),
            ),
            const SizedBox(height: 4),
            BusyButton(
              label: t('Submit and check out', 'Nộp và trả phòng'),
              icon: Icons.send_outlined,
              busy: _busy,
              onPressed: ready ? _submit : null,
            ),
          ],
        ),
      ],
    );
  }
}
