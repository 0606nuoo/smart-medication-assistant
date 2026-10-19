import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import 'pages/home_page.dart';
import 'pages/records_page.dart';
import 'pages/settings_page.dart';
import 'state/records_provider.dart';
import 'state/today_plan_provider.dart';
import 'theme/app_theme.dart';

class SmartMedicationApp extends StatelessWidget {
  const SmartMedicationApp({
    super.key,
    this.todayPlanProvider,
    this.recordsProvider,
  });

  /// 测试注入缝：传进来就替换掉默认自建的 TodayPlanProvider。
  ///
  /// 默认（null）是生产路径：`main.dart` 里的 `const SmartMedicationApp()`
  /// 走的就是它，`..load()` 会真的发 HTTP 请求。测试必须换成
  /// `test/support/mock_api.dart` 里那对基于 `MockClient` 的实例，否则
  /// `flutter test` 环境下没有网络，`pumpAndSettle()` 等不到数据，
  /// 依赖 `nextPlan != null` 的断言永远不会为真。
  ///
  /// 注入的实例同样会被 `..load()` 触发一次加载，这样"首帧是加载态、
  /// 之后才有内容"的时间线与生产完全一致，测试不会因为绕过 load() 而
  /// 少测到中间态。生命周期仍由 ChangeNotifierProvider 负责 dispose；
  /// Provider 只关自己建的 ApiClient，借来的那个归调用方。
  final TodayPlanProvider? todayPlanProvider;

  /// 见 [todayPlanProvider]。
  final RecordsProvider? recordsProvider;

  @override
  Widget build(BuildContext context) {
    return MultiProvider(
      providers: [
        ChangeNotifierProvider(
          create: (_) => (todayPlanProvider ?? TodayPlanProvider())..load(),
        ),
        ChangeNotifierProvider(
          create: (_) => (recordsProvider ?? RecordsProvider())..load(),
        ),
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
