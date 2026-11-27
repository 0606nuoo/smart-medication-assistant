import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../models/medication_plan.dart';
import '../models/today_plan.dart';
import '../state/today_plan_provider.dart';
import 'load_state_views.dart';
import 'reminder_page.dart';

/// 首页:今天的日期、下一次服药、今日各时点的状态。
///
/// 页面主体是**三态**,优先级固定为 **加载中 > 加载失败 > 内容**:
///
/// 1. `loading == true` —— 请求还在路上。屏幕上只能出现"加载中",绝不能
///    出现「今日无服药计划」:那是一句关于老人今天吃没吃药的话,而我们此刻
///    根本还不知道今天有没有药。
/// 2. `error != null` —— 请求失败了。把 [ApiException.message] 摆出来,再
///    给一颗重试按钮。**同样不能**出现「今日无服药计划」。
/// 3. 其余 —— 才轮到真的拿到了数据;这时候"今天没有下一次服药"才是实话。
///
/// 这个顺序是 Task D 补上的。此前首页从不读 `provider.error`:网络一失败,
/// `today` 停在 null,页面就把"没拿到"渲染成了「今日无服药计划」。
/// 对一个真有完整服药计划的老人来说,那是一句关于他自己身体状况的假话,
/// 假终态比慢一拍严重得多。
class HomePage extends StatelessWidget {
  const HomePage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final tp = context.watch<TodayPlanProvider>();

    return Scaffold(
      appBar: AppBar(title: const Text('智能服药助手')),
      body: RefreshIndicator(
        // 下拉刷新在内容不够一屏时点不动：maxScrollExtent 为 0,过不了 overscroll
        // 阈值。接上真实数据后列表通常还是不够长——也就是说**"已经加载成功
        // 之后没有任何办法重新拉数据"**(没有轮询,切 tab 也不会重新请求:
        // 页面在 IndexedStack 里,Provider 只在构造时 load 一次)。
        // 这是已知待办,不是本轮范围。
        onRefresh: () => context.read<TodayPlanProvider>().load(),
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: _buildBody(context, tp, text),
        ),
      ),
    );
  }

  /// 主体内容,按 [HomePage] 类注释里的三态优先级选。
  List<Widget> _buildBody(
    BuildContext context,
    TodayPlanProvider tp,
    TextTheme text,
  ) {
    // 1. 加载中。
    if (tp.loading) {
      return const [LoadingView()];
    }

    // 2. 加载失败。error 是 ApiException?,它的 message 已经是能直接给老人
    //    看的中文,这里原样透出。
    final error = tp.error;
    if (error != null) {
      return [
        LoadErrorView(
          message: error.message,
          onRetry: () => _retry(context),
        ),
      ];
    }

    // 3. 拿到了数据。
    final today = tp.today;
    if (today == null) {
      // 理论上到不了:Provider 一构造就 load(),成功必有 today、失败必有
      // error,两者必居其一。真的落到这里,说明既没在加载、也没失败、却仍然
      // 没有数据 —— 我们对"老人今天有没有药"依然一无所知,所以这里只谈
      // "数据没取到",不写「今日无服药计划」那种关于用药的断言。
      return const [_NoPlanDataYet()];
    }

    return [
      Text(today.date, style: text.titleMedium),
      const SizedBox(height: 16),
      _NextPlanCard(next: today.nextPlan),
      const SizedBox(height: 24),
      Text('今日服药状态', style: text.titleMedium),
      const SizedBox(height: 8),
      ..._buildTodayList(today),
    ];
  }

  /// 今日各时点的服药状态。
  ///
  /// 走到这里 [today] 一定非 null(见 [_buildBody]),所以"没有计划"这个
  /// 结论是**真的**从后端数据里读出来的,而不是"还没加载完"。
  List<Widget> _buildTodayList(TodayPlan today) {
    if (today.plans.isEmpty) return [const Text('今日暂无计划')];
    return today.plans.map((e) {
      final label = switch (e.status.name) {
        'completed' => '已完成',
        'delayed' => '延迟完成',
        _ => '待完成',
      };
      return ListTile(
        leading: const Icon(Icons.medication_outlined),
        title: Text(e.time, style: const TextStyle(fontWeight: FontWeight.w600)),
        trailing: Text(label),
      );
    }).toList();
  }

  /// 重试:重新拉一次今日计划。
  ///
  /// 这里挡掉"连点两下"是有原因的:`TodayPlanProvider.load()` 自身不去重,
  /// 而 ApiClient 的 `.timeout()` 只是放弃等待、**不会**取消底层请求 ——
  /// 坏网络上每多点一下,客户端里就多挂一条没人管的请求。按下按钮时
  /// Provider 的 `loading` 已经被同步置成 true(见 `load()` 的第一段),
  /// 所以第二次点击会在这里被挡下,不会叠出第二个请求。
  void _retry(BuildContext context) {
    final provider = context.read<TodayPlanProvider>();
    if (provider.loading) return;
    provider.load();
  }
}

/// "下一次服药"卡片。
///
/// 只在真的拿到今日数据之后才会被构造(见 [HomePage._buildBody]),所以
/// 这里出现「今日无服药计划」时,含义是**后端说今天没有下一次服药**,
/// 而不是"还没加载到"。这正是 Task D 之前分不清的那句话。
class _NextPlanCard extends StatelessWidget {
  const _NextPlanCard({required this.next});

  /// 今日的下一次服药;null 表示今天确实没有了。
  final MedicationPlan? next;

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final next = this.next;
    if (next == null) {
      return Card(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Center(
            child: Text('今日无服药计划', style: text.headlineSmall),
          ),
        ),
      );
    }
    return Card.filled(
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('下一次服药', style: text.titleMedium),
            const SizedBox(height: 8),
            Text(next.time, style: text.displaySmall),
            const SizedBox(height: 12),
            ...(next.medicines ?? []).map(
              (m) => Padding(
                padding: const EdgeInsets.symmetric(vertical: 4),
                child: Text('${m.name} × ${m.count}', style: text.titleLarge),
              ),
            ),
            const SizedBox(height: 16),
            FilledButton.icon(
              onPressed: () {
                Navigator.of(context).push(
                  MaterialPageRoute(
                    builder: (_) => ReminderPage(
                      planId: next.planId,
                      planTitle: next.title,
                      planTime: next.time,
                    ),
                  ),
                );
              },
              icon: const Icon(Icons.notifications_active),
              label: const Text('查看提醒'),
            ),
          ],
        ),
      ),
    );
  }
}

/// 兜底:既没在加载、也没有报错、却仍然没有数据。
///
/// 现实中到不了(见 [HomePage._buildBody]),但真到了也不能拿
/// 「今日无服药计划」顶替 —— 那句话是在替老人断言"今天不用吃药"。
/// 这里只说"数据还没取到",不替他下任何关于服药的结论。
class _NoPlanDataYet extends StatelessWidget {
  const _NoPlanDataYet();

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 48),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Icon(Icons.hourglass_empty, size: 48),
          const SizedBox(height: 16),
          Text('还没有取到今日计划数据', style: text.titleMedium),
        ],
      ),
    );
  }
}
