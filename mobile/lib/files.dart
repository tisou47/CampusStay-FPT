import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/services.dart';
import 'package:image_picker/image_picker.dart';
import 'package:open_filex/open_filex.dart';
import 'package:path_provider/path_provider.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'api.dart';
import 'common.dart';

/// Opens a web page (the dormitory rules, a Term document) in the phone's browser.
Future<void> openUrl(String url) async {
  final uri = Uri.tryParse(url);
  if (uri == null || !await launchUrl(uri, mode: LaunchMode.externalApplication)) {
    toast(t('Could not open the link.', 'Không mở được liên kết.'), error: true);
  }
}

/// Downloads the receipt PDF of a paid Invoice (`GET /invoices/{id}/receipt`) and opens it in the PDF viewer.
Future<void> openReceipt(String invoiceId) async {
  try {
    final bytes = await Api.download('/invoices/${Uri.encodeComponent(invoiceId)}/receipt');
    final dir = await getTemporaryDirectory();
    final file = File('${dir.path}/receipt-$invoiceId.pdf');
    await file.writeAsBytes(bytes, flush: true);
    final result = await OpenFilex.open(file.path, type: 'application/pdf');
    if (result.type != ResultType.done) {
      toast(t('No app on this phone opens PDF files.', 'Máy chưa có ứng dụng mở tệp PDF.'), error: true);
    }
  } catch (e) {
    toast('$e', error: true);
  }
}

/// Downloads "My data" (`GET /students/me/privacy/export`, D3) as `my-data.json` and opens it in a viewer on the phone.
Future<void> openMyData() async {
  try {
    final bytes = await Api.download('/students/me/privacy/export');
    final dir = await getTemporaryDirectory();
    final file = File('${dir.path}/my-data.json');
    await file.writeAsBytes(bytes, flush: true);
    final result = await OpenFilex.open(file.path, type: 'application/json');
    if (result.type != ResultType.done) {
      toast(t('No app on this phone opens JSON files.', 'Máy chưa có ứng dụng mở tệp JSON.'), error: true);
    }
  } catch (e) {
    toast('$e', error: true);
  }
}

/// A file the student picked: its name and its path on the phone.
typedef Picked = ({String name, String path});

/// What the API accepts (MOB-05): no HEIC or WebP, which the back office cannot show everywhere.
const _imageTypes = ['jpg', 'jpeg', 'png'];

/// The API's upload limit (MOB-06): a larger file is refused here instead of failing after a long upload.
const maxUploadBytes = 5 * 1024 * 1024;

bool _fits(({String name, String path}) f) {
  if (File(f.path).lengthSync() <= maxUploadBytes) return true;
  toast(
    t(
      '{name} is larger than 5 MB. Take the photo again at a lower resolution.',
      '{name} lớn hơn 5 MB. Hãy chụp lại ở độ phân giải thấp hơn.',
    ).replaceAll('{name}', f.name),
    error: true,
  );
  return false;
}

/// Lets the student pick images (maintenance photos), up to [max].
Future<List<Picked>> pickImages(int max) async {
  final result = await FilePicker.pickFiles(type: FileType.custom, allowedExtensions: _imageTypes);
  return [
    for (final f in result)
      if (f.path != null && _fits((name: f.name, path: f.path!))) (name: f.name, path: f.path!),
  ].take(max).toList();
}

/// Opens the back camera for one photo (the check-in inventory: the item or the meter as it is in the Room, like the
/// web's `capture="environment"`); null when the student closes the camera. The photo is scaled down and saved as a
/// JPEG (an image type the API accepts), and kept under the upload limit.
Future<Picked?> takePhoto() async {
  try {
    final shot = await ImagePicker().pickImage(
      source: ImageSource.camera,
      preferredCameraDevice: CameraDevice.rear,
      maxWidth: 2048,
      maxHeight: 2048,
      imageQuality: 85,
    );
    if (shot == null) return null;
    final photo = (name: shot.name, path: shot.path);
    return _fits(photo) ? photo : null;
  } catch (_) {
    toast(t('Could not open the camera.', 'Không mở được camera.'), error: true);
    return null;
  }
}

/// The photo taken just before Android ended the app behind the camera, if any (image_picker's lost data).
Future<Picked?> lostPhoto() async {
  try {
    final file = (await ImagePicker().retrieveLostData()).file;
    if (file == null) return null;
    final photo = (name: file.name, path: file.path);
    return _fits(photo) ? photo : null;
  } catch (_) {
    return null; // no camera on this host (tests)
  }
}

const _pendingPhoto = 'pending-photo';

/// [takePhoto] for [target] (`screen|what`), remembered while the camera is open: Android may end the app behind it
/// and hands the photo over when the app opens again ([recoverPhoto], M6).
Future<Picked?> takePhotoFor(String target) async {
  final prefs = await SharedPreferences.getInstance();
  await prefs.setString(_pendingPhoto, target);
  final shot = await takePhoto();
  await prefs.remove(_pendingPhoto);
  return shot;
}

/// The photo lost while the camera was open for a target starting with [screen], and the rest of that target.
Future<(String, Picked)?> recoverPhoto(String screen) async {
  final prefs = await SharedPreferences.getInstance();
  final target = prefs.getString(_pendingPhoto);
  if (target == null || !target.startsWith('$screen|')) return null;
  await prefs.remove(_pendingPhoto);
  final shot = await lostPhoto();
  return shot == null ? null : (target.substring(screen.length + 1), shot);
}

/// Lets the student pick one document: an image or a PDF (late check-in evidence).
Future<Picked?> pickDocument() async {
  final f = await FilePicker.pickFile(type: FileType.custom, allowedExtensions: [..._imageTypes, 'pdf']);
  final path = f?.path;
  return path == null || !_fits((name: f!.name, path: path)) ? null : (name: f.name, path: path);
}

const _secureWindow = MethodChannel('campusstay/secure');

/// Marks the window secure (Android `FLAG_SECURE`: no screenshots, screen recording or recent-apps thumbnail) while
/// something secret is on screen, the door code (MOB-17). `MainActivity` answers the channel.
Future<void> secureScreen(bool on) async {
  try {
    await _secureWindow.invokeMethod<void>('setSecure', on);
  } on MissingPluginException {
    // tests and non-Android hosts
  } on PlatformException {
    // best effort
  }
}

/// Opens a QR image in the phone's viewer, where it can be saved or shared; [name] without its extension.
Future<void> openQrImage(List<int> png, String name) async {
  final dir = await getTemporaryDirectory();
  final file = File('${dir.path}/$name.png');
  await file.writeAsBytes(png, flush: true);
  final result = await OpenFilex.open(file.path, type: 'image/png');
  if (result.type != ResultType.done) {
    toast(t('Take a screenshot to keep the QR code.', 'Hãy chụp màn hình để lưu mã QR.'));
  }
}
