import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../state/records_provider.dart';
import 'load_state_views.dart';

/// 服药记录页:按日期分组的服药记录。
///
/// 与 [HomePage] 一样,主体是**三态**,优先级固定为 **加载中 > 加载失败 >
/// 内容**:
///
/// 1. `loading == true` —— 请求还在路上,屏幕上只出现"加载中"。此前这一页
///    在加载时显示的是「暂无记录」,那是一句关于老人服药情况的**断言**,
///    而我们此刻还不知道有没有记录。
/// 2. `error != null` —— 请求失败了。把 [ApiException.message] 摆出来,再
///    给一颗重试按钮。**同样不能**出现「暂无记录」。
/// 3. 其余 —— 才轮到真的拿到了数据;这时候"没有记录"才是实话。
///
/// Task D 之前这一页从不读 `provider.error`:网络一失败,`records` 停在空,
/// 页面就把"没拿到"渲染成了「暂无记录」。
class RecordsPage extends StatelessWidget {
  const RecordsPage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final provider = context.watch<RecordsProvider>();

    return Scaffold(
      appBar: AppBar(title: const Text('服药记录')),
      body: RefreshIndicator(
        // 同 HomePage:内容比视口短时 maxScrollExtent 为 0,这颗下拉刷新点不动。
        // 也就是说"已经加载成功之后没有重新拉数据的入口"(没有轮询,切 tab
        // 也不会重新请求)。已知待办,不是本轮范围。
        onRefresh: () => context.read<RecordsProvider>().load(),
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: _buildBody(context, provider, text),
        ),
      ),
    );
  }

  /// 主体内容,按 [RecordsPage] 类注释里的三态优先级选。
  List<Widget> _buildBody(
    BuildContext context,
    RecordsProvider provider,
    TextTheme text,
  ) {
    // 1. 加载中。
    if (provider.loading) {
      return const [LoadingView()];
    }

    // 2. 加载失败。error 是 ApiException?,它的 message 已经是能直接给老人
    //    看的中文,这里原样透出。
    final error = provider.error;
    if (error != null) {
      return [
        LoadErrorView(
          message: error.message,
          onRetry: () => _retry(context),
        ),
      ];
    }

    // 3. 拿到了数据。
    final records = provider.records;
    if (records.isEmpty) {
      // 走到这里说明请求成功返回了空列表 —— "今天没有服药记录"是真的,
      // 不是"还没加载到"。
      return [Center(child: Text('暂无记录'))];
    }
    return [
      for (final g in records) ...[
        Text(g.date, style: text.titleLarge),
        const SizedBox(height: 8),
        for (final r in g.records)
          ListTile(
            leading: const Icon(Icons.medication),
            title: Text(r.title ?? '(已删除计划)'),
            subtitle: Text(r.time),
            trailing: Text(_statusLabel(r.status.name)),
          ),
        const Divider(),
      ],
    ];
  }

  String _statusLabel(String s) => switch (s) {
        'completed' => '已完成',
        'delayed' => '延迟完成',
        _ => '待完成',
      };

  /// 重试:重新拉一次服药记录。
  ///
  /// 这里挡掉"连点两下"是有原因的:`RecordsProvider.load()` 自身不去重,
  /// 而 ApiClient 的 `.timeout()` 只是放弃等待、**不会**取消底层请求 ——
  /// 坏网络上每多点一下,客户端里就多挂一条没人管的请求。按下按钮时
  /// Provider 的 `loading` 已经被同步置成 true(见 `load()` 的第一段),
  /// 所以第二次点击会在这里被挡下,不会叠出第二个请求。
  void _retry(BuildContext context) {
    final provider = context.read<RecordsProvider>();
    if (provider.loading) return;
    provider.load();
  }
}
