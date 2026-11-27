import 'package:flutter/material.dart';

class VerifyImagePage extends StatelessWidget {
  final int planId;
  const VerifyImagePage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('药片核对')),
      body: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text('请将本次准备的药片摆好', style: text.titleLarge),
            const SizedBox(height: 24),
            Expanded(
              child: Container(
                color: Theme.of(context).colorScheme.surfaceContainerHighest,
                alignment: Alignment.center,
                child: Text(
                  '相机预览区域\n（功能后续接入）',
                  textAlign: TextAlign.center,
                  style: text.bodyLarge,
                ),
              ),
            ),
            const SizedBox(height: 24),
            // disabled — 故意：相机能力下一轮接入
            FilledButton(
              onPressed: null,
              child: const Text('拍照'),
            ),
            const SizedBox(height: 12),
            TextButton(
              onPressed: () => Navigator.of(context).pop(),
              child: const Text('返回'),
            ),
          ],
        ),
      ),
    );
  }
}