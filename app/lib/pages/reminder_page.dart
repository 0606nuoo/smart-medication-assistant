import 'package:flutter/material.dart';

// Task 6 占位页:只保证 HomePage 的 Navigator.push 能编译通过,
// 真正的提醒 UI 在 Task 7 整体覆写本文件。
class ReminderPage extends StatelessWidget {
  final int planId;
  const ReminderPage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('服药提醒')),
      body: Center(child: Text('即将是 $planId 号计划 — Task 7 展开')),
    );
  }
}
