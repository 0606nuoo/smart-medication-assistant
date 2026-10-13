import 'package:flutter_test/flutter_test.dart';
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

    test('load() 后 today 被填充', () async {
      final p = TodayPlanProvider();
      await p.load();
      expect(p.today, isNotNull);
      expect(p.today!.date, isNotEmpty);
      expect(p.today!.plans, isNotEmpty);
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
  });
}