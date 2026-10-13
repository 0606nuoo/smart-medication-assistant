import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
import 'package:smart_medication_assistant/models/medication_record.dart';
import 'package:smart_medication_assistant/state/records_provider.dart';
import 'package:smart_medication_assistant/state/today_plan_provider.dart';

void main() {
  group('TodayPlanProvider', () {
    test('初始 state: today null, loading false, error null', () {
      final p = TodayPlanProvider();
      expect(p.today, isNull);
      expect(p.loading, isFalse);
      expect(p.error, isNull);
    });

    test('load() 后 today 被填充,且 next_plan 嵌套结构解析正确', () async {
      final p = TodayPlanProvider();
      await p.load();
      expect(p.today, isNotNull);
      expect(p.today!.date, isNotEmpty);
      expect(p.today!.plans, isNotEmpty);

      // 断言值全部取自 lib/data/mock/mock_today_plan.dart 的实际内容,
      // 覆盖 TodayPlan -> MedicationPlan -> Medicine 这条唯一的嵌套解析链。
      final next = p.today!.nextPlan;
      expect(next, isNotNull);
      expect(next!.planId, 3);
      expect(next.title, '晚间服药');
      expect(next.time, '20:00');
      expect(next.status, MedicationPlanStatus.pending);
      expect(next.medicines, hasLength(2));

      final first = next.medicines![0];
      expect(first.medicineId, 1);
      expect(first.name, 'A类药物');
      expect(first.count, 1);
      expect(first.note, isNull); // fixture 里没有 note,走可选字段的 null 分支

      final second = next.medicines![1];
      expect(second.medicineId, 2);
      expect(second.name, 'B类药物');
      expect(second.count, 2);
      expect(second.note, '饭后'); // fixture 里显式给了 note

      // plans 同样做值钉死:数量固定为 3,防止漏掉一条也能蒙混过关。
      // status 必须钉成 completed 而不是 pending —— fromString 对无法识别的
      // 字符串一律回退 pending,钉 pending 的话 fixture 里状态写错也测不出来。
      final plans = p.today!.plans;
      expect(plans, hasLength(3));

      expect(plans.first.planId, 1);
      expect(plans.first.time, '08:00');
      expect(plans.first.status, MedicationPlanStatus.completed);

      expect(plans[1].planId, 2);
      expect(plans[1].time, '13:00');
      expect(plans[1].status, MedicationPlanStatus.completed);

      final last = plans.last;
      expect(last.planId, 3);
      expect(last.time, '20:00');
      expect(last.status, MedicationPlanStatus.pending);
    });

    test('load() 期间 loading=true,完成后 loading=false', () async {
      final p = TodayPlanProvider();
      final futures = <Future<void>>[p.load()];
      expect(p.loading, isTrue);
      await Future.wait(futures);
      expect(p.loading, isFalse);
    });
  });

  group('RecordsProvider', () {
    test('初始 records empty', () {
      expect(RecordsProvider().records, isEmpty);
    });

    test('load() 后 records 分组与每条记录都按 fixture 钉死', () async {
      final p = RecordsProvider();
      await p.load();

      // 断言值全部取自 lib/data/mock/mock_records.dart 的实际内容。
      expect(p.records, hasLength(2));
      expect(p.records.first.date, '2026-10-11');
      expect(p.records.last.date, '2026-10-10');

      final today = p.records.first.records;
      expect(today, hasLength(3));
      expect(today[0].time, '08:00');
      expect(today[0].title, '早间服药');
      expect(today[0].status, MedicationRecordStatus.completed);
      expect(today[1].time, '13:00');
      expect(today[1].title, '午间服药');
      expect(today[1].status, MedicationRecordStatus.completed);
      expect(today[2].time, '20:00');
      expect(today[2].title, '晚间服药');
      expect(today[2].status, MedicationRecordStatus.pending);

      // status 钉 completed/delayed 而非 pending:fromString 对无法识别的字符串
      // 一律回退 pending,钉 pending 的话 fixture 里状态写错也测不出来。
      final yesterday = p.records.last.records;
      expect(yesterday, hasLength(3));
      expect(yesterday[0].time, '08:00');
      expect(yesterday[0].title, '早间服药');
      expect(yesterday[0].status, MedicationRecordStatus.completed);
      expect(yesterday[1].time, '13:00');
      expect(yesterday[1].title, isNull); // 计划已删除,名称快照取不回来
      expect(yesterday[1].status, MedicationRecordStatus.delayed);
      expect(yesterday[2].time, '20:00');
      expect(yesterday[2].title, '晚间服药');
      expect(yesterday[2].status, MedicationRecordStatus.completed);
    });

    test('load() 期间 loading=true,完成后 loading=false 且 error null', () async {
      final p = RecordsProvider();
      final futures = <Future<void>>[p.load()];
      expect(p.loading, isTrue);
      await Future.wait(futures);
      expect(p.loading, isFalse);
      expect(p.error, isNull);
    });
  });
}