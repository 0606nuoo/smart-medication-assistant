import 'package:flutter/material.dart';

import 'verify_image_page.dart';

class ReminderPage extends StatelessWidget {
  final int planId;

  /// 计划名称。第二轮之前这里显示的是「计划 #$planId」——接上真实后端之后,
  /// `planId` 变成了数据库里的真实行号,把它摆给老年用户毫无意义。
  /// 拿不到名字时(理论上拿不到,首页一定有)退回显示计划编号。
  final String? planTitle;

  /// 服药时点,例如 "20:00"。有名字时一并显示,老人看的是"几点该吃药"。
  final String? planTime;

  const ReminderPage({
    super.key,
    required this.planId,
    this.planTitle,
    this.planTime,
  });

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    return Scaffold(
      appBar: AppBar(title: const Text('服药提醒')),
      // 老机型(320×568 实测溢出 4px,320×480 溢出 92px)放不下这一屏。
      // 必须是可滚动的:release 模式溢出只静默裁掉内容,而被裁掉的第三个按钮
      // "拍照核对"是本页唯一的核药入口,老年用户按不到就等于功能不存在。
      // Spacer 在滚动视图里是非法的(高度无界),改用固定 SizedBox 把按钮
      // 推到偏下位置——高屏(393×851)上仍落在下半屏,矮屏上靠滚动够到。
      body: SingleChildScrollView(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const SizedBox(height: 24),
              Text(
                _headline(),
                style: text.titleLarge,
                textAlign: TextAlign.center,
              ),
              const SizedBox(height: 16),
              Text(
                '请准备今晚的药物',
                style: text.headlineSmall,
                textAlign: TextAlign.center,
              ),
              const SizedBox(height: 200),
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
      ),
    );
  }

  /// 顶部那行标题。
  ///
  /// 有计划名就显示"名字 + 时点"(老人关心的是几点吃哪味药),
  /// 拿不到名字才退回计划编号——但**不**把数据库行号当成主要内容。
  String _headline() {
    final title = planTitle;
    if (title == null || title.isEmpty) {
      return '现在是 计划 #$planId';
    }
    final time = planTime;
    if (time == null || time.isEmpty) {
      return '现在是 $title';
    }
    return '现在是 $title $time';
  }
}