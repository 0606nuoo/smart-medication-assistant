import 'package:flutter/material.dart';

import 'verify_image_page.dart';

class ReminderPage extends StatelessWidget {
  final int planId;
  const ReminderPage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('服药提醒')),
      body: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 24),
            Text(
              '现在是 计划 #$planId',
              style: text.titleLarge,
              textAlign: TextAlign.center,
            ),
            const SizedBox(height: 16),
            Text(
              '请准备今晚的药物',
              style: text.headlineSmall,
              textAlign: TextAlign.center,
            ),
            const Spacer(),
            FilledButton(
              onPressed: () {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text('已记录（mock — 业务接入下一轮）')),
                );
                Navigator.of(context).pop();
              },
              child: const Text('已服用'),
            ),
            const SizedBox(height: 16),
            OutlinedButton(
              onPressed: () {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(content: Text('将在10分钟后再次提醒（mock）')),
                );
                Navigator.of(context).pop();
              },
              child: const Text('10分钟后提醒'),
            ),
            const SizedBox(height: 16),
            FilledButton.tonal(
              onPressed: () {
                Navigator.of(context).push(
                  MaterialPageRoute(builder: (_) => VerifyImagePage(planId: planId)),
                );
              },
              child: const Text('拍照核对'),
            ),
            const SizedBox(height: 24),
          ],
        ),
      ),
    );
  }
}