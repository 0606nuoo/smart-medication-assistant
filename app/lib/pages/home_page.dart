import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../models/today_plan.dart';
import '../state/today_plan_provider.dart';
import 'reminder_page.dart';

class HomePage extends StatelessWidget {
  const HomePage({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final tp = context.watch<TodayPlanProvider>();

    return Scaffold(
      appBar: AppBar(title: const Text('智能服药助手')),
      body: RefreshIndicator(
        onRefresh: () => context.read<TodayPlanProvider>().load(),
        child: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text(tp.today?.date ?? '加载中…', style: text.titleMedium),
            const SizedBox(height: 16),
            _NextPlanCard(),
            const SizedBox(height: 24),
            Text('今日服药状态', style: text.titleMedium),
            const SizedBox(height: 8),
            ..._buildTodayList(tp.today),
          ],
        ),
      ),
    );
  }

  List<Widget> _buildTodayList(TodayPlan? tp) {
    if (tp == null) return [const Text('加载中…')];
    if (tp.plans.isEmpty) return [const Text('今日暂无计划')];
    return tp.plans.map((e) {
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
}

class _NextPlanCard extends StatelessWidget {
  @override
  Widget build(BuildContext context) {
    final next = context.watch<TodayPlanProvider>().today?.nextPlan;
    final text = Theme.of(context).textTheme;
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
                    builder: (_) => ReminderPage(planId: next.planId),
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
