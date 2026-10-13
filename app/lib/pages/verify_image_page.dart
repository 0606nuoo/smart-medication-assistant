import 'package:flutter/material.dart';

// Task 6 占位页:本轮没有任何页面导航到它,先占住文件名,
// Task 7 的拍照核对流程会整体覆写本文件。
class VerifyImagePage extends StatelessWidget {
  final int planId;
  const VerifyImagePage({super.key, required this.planId});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('药片核对')),
      body: Center(child: Text('计划 $planId — Task 7 展开')),
    );
  }
}
