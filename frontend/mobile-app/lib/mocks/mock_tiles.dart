import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui' as ui;

import '../core/widgets/map_streets.dart';

const _colors = [0xFF22C55E, 0xFFF59E0B, 0xFFEF4444, 0xFF22C55E, 0xFFF59E0B, 0xFF22C55E];

/// Рисует тестовую плитку пробок в тех же координатах z/x/y, что и настоящие.
Future<Uint8List> drawTrafficTile(int z, int x, int y) async {
  final recorder = ui.PictureRecorder();
  final canvas = ui.Canvas(recorder);
  final world = 256.0 * math.pow(2, z);
  double px(double lng) => (lng + 180) / 360 * world - x * 256;
  double py(double lat) {
    final s = math.sin(lat * math.pi / 180);
    return (0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)) * world - y * 256;
  }

  final width = math.max(2.0, 4 * math.pow(1.35, z - 13).toDouble());
  for (final (i, s) in [...kStreetsH, ...kStreetsV].where((s) => s.major).indexed) {
    for (var k = 1; k < s.points.length; k++) {
      final (a, b) = s.points[k - 1];
      final (c, d) = s.points[k];
      canvas.drawLine(
        ui.Offset(px(b), py(a)),
        ui.Offset(px(d), py(c)),
        ui.Paint()
          ..color = ui.Color(_colors[(i * 2 + k ~/ 2) % _colors.length]).withValues(alpha: 0.85)
          ..strokeCap = ui.StrokeCap.round
          ..strokeWidth = width,
      );
    }
  }
  final image = await recorder.endRecording().toImage(256, 256);
  final data = await image.toByteData(format: ui.ImageByteFormat.png);
  image.dispose();
  return data!.buffer.asUint8List();
}
