import 'package:material_ui/material_ui.dart';

import 'app.dart';
import 'app_services.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(TulparApp(app: await AppServices.create()));
}
