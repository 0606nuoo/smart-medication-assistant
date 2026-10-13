import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../state/records_provider.dart';

class RecordsPage extends StatelessWidget {
  const RecordsPage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final provider = context.watch<RecordsProvider>();
    final records = provider.records;
    final loading = provider.loading;
    return Scaffold(
      appBar: AppBar(title: const Text('服药记录')),
      body: RefreshIndicator(
        // 同 HomePage:当前 mock 内容比视口短,maxScrollExtent 为 0,
        // 这颗下拉刷新实际点不动;接上真实数据后自然复活。
        onRefresh: () => context.read<RecordsProvider>().load(),
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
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
            // 同 HomePage 的假终态:加载中就显示"暂无记录"是骗人,
            // 用户看到的记录列表此刻只是还没到,不是没有。
            if (records.isEmpty)
              Center(child: Text(loading ? '加载中…' : '暂无记录')),
          ],
        ),
      ),
    );
  }

  String _statusLabel(String s) => switch (s) {
        'completed' => '已完成',
        'delayed' => '延迟完成',
        _ => '待完成',
      };
}
