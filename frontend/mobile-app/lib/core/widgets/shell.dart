import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../stomp/stomp_service.dart';
import '../theme/tokens.dart';

/// Экран с нижним меню, как в макете. Вкладки не пересоздаются при переключении.
class TabShell extends StatelessWidget {
  const TabShell({super.key, required this.stomp, required this.index, required this.onTab, required this.tabs, required this.children});
  final StompService stomp;
  final int index;
  final ValueChanged<int> onTab;
  final List<(IconData, String)> tabs;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: SafeArea(
      bottom: false,
      child: Column(
        children: [
          ListenableBuilder(
            listenable: stomp,
            builder: (context, _) => !stomp.reconnecting
                ? const SizedBox.shrink()
                : Semantics(
                    liveRegion: true,
                    child: Container(
                      color: T.warning.withValues(alpha: 0.15),
                      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                      child: Row(
                        children: [
                          const Icon(LucideIcons.wifiOff, size: 16, color: T.warning),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Text(
                              context.t('c.reconnecting'),
                              style: T.s(12, w: FontWeight.w600, color: T.warning),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
          ),
          Expanded(
            child: IndexedStack(index: index, sizing: StackFit.expand, children: children),
          ),
        ],
      ),
    ),
    bottomNavigationBar: Container(
      decoration: const BoxDecoration(
        color: T.surface,
        border: Border(top: BorderSide(color: T.border)),
      ),
      child: SafeArea(
        top: false,
        child: Row(
          children: [
            for (final (i, (icon, key)) in tabs.indexed)
              Expanded(
                child: Semantics(
                  button: true,
                  selected: i == index,
                  child: InkWell(
                    onTap: () => onTab(i),
                    child: SizedBox(
                      height: 64,
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          Icon(icon, size: 20, color: i == index ? T.brand : T.muted),
                          const SizedBox(height: 5),
                          Text(
                            context.t(key),
                            style: T.s(11, w: FontWeight.w600, color: i == index ? T.brand : T.muted),
                          ),
                        ],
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
