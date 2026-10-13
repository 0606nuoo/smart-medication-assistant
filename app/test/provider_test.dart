import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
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

    test('load() 后 records 至少 1 组', () async {
      final p = RecordsProvider();
      await p.load();
      expect(p.records, isNotEmpty);
      expect(p.records.first.date, isNotEmpty);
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