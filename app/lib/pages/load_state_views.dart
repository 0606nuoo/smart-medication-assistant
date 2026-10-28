import 'package:flutter/material.dart';

/// 「正在加载」的状态视图。
///
/// 单独拎出来是有原因的:此前两个页面在"还没拿到数据"时都落到了各自的
/// 空态分支上,于是「今日无服药计划」/「暂无记录」这种**关于服药情况的
/// 断言**被拿来表示"还没到"。对一个真有完整服药计划的老人来说,那是一句
/// 假话 —— 假终态比慢一拍严重得多。所以"还在等"必须有自己的样子。
class LoadingView extends StatelessWidget {
  const LoadingView({super.key});

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 32),
      child: Column(
        // mainAxisSize.min:这个视图会被放进 ListView,ListView 给纵向的是
        // 无界约束,Column 若想占满高度就会炸。
        mainAxisSize: MainAxisSize.min,
        children: [
          // 注意：转圈动画是**永不停止**的。widget 测试里凡是停在加载态的
          // 场景，都只能用 `pump()` 而不能用 `pumpAndSettle()`——后者要等到
          // "没有待处理动画"才返回,转圈动画让它永远等不到,套件会挂死。
          const SizedBox(
            width: 48,
            height: 48,
            child: CircularProgressIndicator(strokeWidth: 4),
          ),
          const SizedBox(height: 16),
          Text('加载中…', style: text.titleMedium),
        ],
      ),
    );
  }
}

/// 「加载失败」的状态视图。
///
/// 三块内容,少一块都不行:
/// 1. 「加载失败」—— 明确告诉老人是**没拿到**,而不是"今天没有安排";
/// 2. [message] —— 失败原因。[ApiException.message] 已经是能直接展示给
///    老人的中文,这里原样呈现,不做二次加工;
/// 3. 一颗「重试」按钮 —— 网络抖动是最常见的失败原因,必须给老人一条
///    自己就能走通的路,而不是让他干等着刷新页面。
class LoadErrorView extends StatelessWidget {
  const LoadErrorView({
    super.key,
    required this.message,
    required this.onRetry,
  });

  /// 失败原因,例如「网络连接失败，请检查网络后重试」。
  final String message;

  /// 重试。由页面接到对应 Provider 的 `load()` 上。
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 24),
      child: Column(
        // 同 LoadingView:它会被放进 ListView,纵向约束是无界的。
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(Icons.cloud_off, size: 56, color: scheme.error),
          const SizedBox(height: 16),
          Text('加载失败', style: text.headlineSmall),
          const SizedBox(height: 12),
          Text(message, style: text.titleMedium, textAlign: TextAlign.center),
          const SizedBox(height: 24),
          FilledButton.icon(
            onPressed: onRetry,
            icon: const Icon(Icons.refresh),
            label: const Text('重试'),
          ),
        ],
      ),
    );
  }
}
