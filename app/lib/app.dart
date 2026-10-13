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
        // 这里刻意不声明 locale/supportedLocales:MaterialApp 在没有
        // flutter_localizations 时只提供 DefaultMaterialLocalizations(仅 en),
        // 声明 zh_CN 会让首页的 RefreshIndicator 首帧就抛
        // "No MaterialLocalizations found"。
        // flutter_localizations 本身不在本项目的禁用依赖清单上,它作为 SDK 包
        // 是正当选项;真正的阻碍是它把 intl 钉在 ^0.20.3,而本项目声明的是
        // intl: ^0.19.0,且 intl 目前在 lib/ 与 test/ 里没有任何引用。
        // 要接 zh 本地化,先决定 intl 的去留,再补 GlobalMaterialLocalizations /
        // GlobalWidgetsLocalizations 委托。
        // 界面文案全部是硬编码中文,不受影响。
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
