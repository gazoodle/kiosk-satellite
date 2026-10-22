import 'package:flutter/services.dart';

/// A touch made on the remote admin's screenshot, played into the app's
/// window as a finger would make it (see TouchInjector.kt): the dashboard,
/// menus and screensavers, not other apps or Android's own windows.
class RemoteTouch {
  static const _channel = MethodChannel('kiosk_satellite/touch');

  /// Plays [points] and completes once the finger lifts. A
  /// PlatformException says why it did not play: Kiosk Satellite is not
  /// in front, or a newer touch cancelled this one.
  static Future<void> gesture(List<List<num>> points) =>
      _channel.invokeMethod<bool>('gesture', {'points': points});
}

/// The `points` of a touchScreen call as `[x, y, ms]` steps, or null when
/// they are not a list of such steps. The range checks are the native
/// side's: x and y are clamped into the window, and time must run forward
/// from 0 for at most 10 seconds over 2 to 600 steps.
List<List<num>>? touchPoints(Object? raw) {
  if (raw is! List || raw.length < 2) return null;
  final points = <List<num>>[];
  for (final step in raw) {
    if (step is! List || step.length != 3 || step.any((v) => v is! num)) {
      return null;
    }
    points.add(step.cast<num>());
  }
  return points;
}

/// The log's account of a touch: where a tap or hold landed, or where a
/// drag went, as percentages of the screen from its top left.
String describeTouch(List<List<num>> points) {
  String at(List<num> p) =>
      '${(p[0] * 100).round()}%, ${(p[1] * 100).round()}%';
  final first = points.first;
  final last = points.last;
  final ms = last[2].round();
  // A finger that stayed within about one percent of the screen.
  final still = points.every(
    (p) => (p[0] - first[0]).abs() < 0.01 && (p[1] - first[1]).abs() < 0.01,
  );
  if (!still) return 'drag from ${at(first)} to ${at(last)} in ${ms}ms';
  return ms < 500 ? 'tap at ${at(first)}' : 'hold ${ms}ms at ${at(first)}';
}
