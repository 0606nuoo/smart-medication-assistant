import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../state/records_provider.dart';

class RecordsPage extends StatelessWidget {
  const RecordsPage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final records = context.watch<RecordsProvider>().records;
    return Scaffold(
      appBar: AppBar(title: const Text('服药记录')),
      body: RefreshIndicator(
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
            if (records.isEmpty) const Center(child: Text('暂无记录')),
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
