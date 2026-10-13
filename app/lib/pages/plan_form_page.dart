import 'package:flutter/material.dart';

// Task 6 占位页:只保证 SettingsPage 的 Navigator.push 能编译通过,
// 真正的表单 UI 在 Task 7 整体覆写本文件。
class PlanFormPage extends StatelessWidget {
  final int? planId;
  const PlanFormPage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: Text(planId == null ? '新建计划' : '编辑计划 $planId')),
      body: Center(child: const Text('表单 — Task 7 展开')),
    );
  }
}
