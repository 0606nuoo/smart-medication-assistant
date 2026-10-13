import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import 'pages/home_page.dart';
import 'pages/records_page.dart';
import 'pages/settings_page.dart';
import 'state/records_provider.dart';
import 'state/today_plan_provider.dart';
import 'theme/app_theme.dart';

class SmartMedicationApp extends StatelessWidget {
  const SmartMedicationApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MultiProvider(
      providers: [
        ChangeNotifierProvider(create: (_) => TodayPlanProvider()..load()),
        ChangeNotifierProvider(create: (_) => RecordsProvider()..load()),
      ],
      child: MaterialApp(
        title: '智能服药助手',
        debugShowCheckedModeBanner: false,
        theme: AppTheme.light(),
        darkTheme: AppTheme.dark(),
        themeMode: ThemeMode.system,
        // 这里刻意不声明 locale/supportedLocales:那需要 flutter_localizations
        // 提供 zh 的 MaterialLocalizations,而它把 intl 钉在 ^0.20.3,与 pubspec
        // 现有的 intl: ^0.19.0 冲突,属于本任务禁止的依赖改动。
        // 界面文案全部是硬编码中文,不受影响;真正接入 zh 本地化时再补依赖与
        // GlobalMaterialLocalizations/GlobalWidgetsLocalizations 委托。
        home: const _RootShell(),
      ),
    );
  }
}

class _RootShell extends StatefulWidget {
  const _RootShell();

  @override
  State<_RootShell> createState() => _RootShellState();
}

class _RootShellState extends State<_RootShell> {
  int _index = 0;
  static const _pages = <Widget>[HomePage(), RecordsPage(), SettingsPage()];

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: IndexedStack(index: _index, children: _pages),
      bottomNavigationBar: NavigationBar(
        selectedIndex: _index,
        onDestinationSelected: (i) => setState(() => _index = i),
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.home_outlined),
            selectedIcon: Icon(Icons.home),
            label: '首页',
          ),
          NavigationDestination(
            icon: Icon(Icons.history_outlined),
            selectedIcon: Icon(Icons.history),
            label: '记录',
          ),
          NavigationDestination(
            icon: Icon(Icons.settings_outlined),
            selectedIcon: Icon(Icons.settings),
            label: '设置',
          ),
        ],
      ),
    );
  }
}
