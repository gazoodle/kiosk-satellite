import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:kiosk_satellite/core/command_registry.dart';
import 'package:kiosk_satellite/core/event_bus.dart';
import 'package:kiosk_satellite/core/logging.dart';
import 'package:kiosk_satellite/managers/device/remote_touch.dart';
import 'package:kiosk_satellite/managers/screen/screen_manager.dart';
import 'package:kiosk_satellite/managers/settings/settings_manager.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:wakelock_plus/wakelock_plus.dart';
// ignore: depend_on_referenced_packages
import 'package:wakelock_plus_platform_interface/wakelock_plus_platform_interface.dart';

class _NoopWakelock extends WakelockPlusPlatformInterface {
  @override
  Future<void> toggle({required bool enable}) async {}

  @override
  Future<bool> get enabled async => false;
}

/// touchScreen: the Overview's touches reach the window through the touch
/// channel, only while the panel is lit, with the refusals said plainly.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const background = MethodChannel('kiosk_satellite/background');
  const touch = MethodChannel('kiosk_satellite/touch');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  late bool lit;
  late List<MethodCall> played;
  late Logger log;
  late CommandRegistry commands;
  late ScreenManager screen;

  Future<void> build({
    bool panelLit = true,
    Future<Object?> Function(MethodCall call)? native,
  }) async {
    lit = panelLit;
    played = [];
    wakelockPlusPlatformInstance = _NoopWakelock();
    SharedPreferences.setMockInitialValues({});
    messenger.setMockMethodCallHandler(background, (call) async {
      switch (call.method) {
        case 'isScreenInteractive':
          return lit;
        case 'ambientDisplaySetting':
          return -1;
        default:
          return null;
      }
    });
    messenger.setMockMethodCallHandler(
      touch,
      native ??
          (call) async {
            played.add(call);
            return true;
          },
    );
    final bus = EventBus();
    log = Logger();
    commands = CommandRegistry(log);
    final settings = SettingsManager(bus, commands, log);
    await settings.init();
    screen = ScreenManager(bus, commands, log, settings);
    await screen.init();
  }

  tearDown(() => messenger.setMockMethodCallHandler(touch, null));

  const tap = [
    [0.25, 0.5, 0],
    [0.25, 0.5, 90],
  ];

  test('plays the gesture on the window and logs where it landed', () async {
    await build();
    final result = await commands.execute('touchScreen', {'points': tap});
    expect(result.ok, isTrue, reason: result.error);
    expect(played.single.method, 'gesture');
    expect(played.single.arguments, {'points': tap});
    expect(
      log.recent.map((e) => e.message),
      contains('remote tap at 25%, 50%'),
    );
  });

  test('a dark panel is not touched', () async {
    await build(panelLit: false);
    final result = await commands.execute('touchScreen', {'points': tap});
    expect(result.ok, isFalse);
    expect(result.error, 'Turn the screen on to touch it.');
    expect(played, isEmpty);
  });

  test('points that are not [x, y, ms] steps are refused', () async {
    await build();
    for (final points in [
      null,
      'tap',
      [
        [0.5, 0.5, 0],
      ],
      [
        [0.5, 0.5, 0],
        [0.5, 0.5],
      ],
      [
        [0.5, 0.5, 0],
        ['0.5', 0.5, 40],
      ],
    ]) {
      final result = await commands.execute('touchScreen', {'points': points});
      expect(result.ok, isFalse, reason: '$points');
    }
    expect(played, isEmpty);
  });

  test("the window's refusal reaches the caller", () async {
    await build(
      native: (call) async => throw PlatformException(
        code: 'background',
        message: 'Kiosk Satellite is not in front.',
      ),
    );
    final result = await commands.execute('touchScreen', {'points': tap});
    expect(result.error, 'Kiosk Satellite is not in front.');
  });

  test('no Activity to touch reads as not in front', () async {
    await build();
    messenger.setMockMethodCallHandler(touch, null);
    final result = await commands.execute('touchScreen', {'points': tap});
    expect(result.error, 'Kiosk Satellite is not in front.');
  });

  test('the log tells a hold and a drag from a tap', () {
    expect(
      describeTouch([
        [0.1, 0.2, 0],
        [0.105, 0.2, 800],
      ]),
      'hold 800ms at 10%, 20%',
    );
    expect(
      describeTouch([
        [0.1, 0.9, 0],
        [0.1, 0.5, 120],
        [0.1, 0.1, 260],
      ]),
      'drag from 10%, 90% to 10%, 10% in 260ms',
    );
  });
}
