import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/models/medicine.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
import 'package:smart_medication_assistant/models/medication_record.dart';
import 'package:smart_medication_assistant/models/today_plan.dart';
import 'package:smart_medication_assistant/models/records_group.dart';

void main() {
  group('Medicine', () {
    test('fromJson parses required fields', () {
      final m = Medicine.fromJson({
        'medicine_id': 1, 'name': 'A类药物', 'count': 1,
      });
      expect(m.medicineId, 1);
      expect(m.name, 'A类药物');
      expect(m.count, 1);
      expect(m.note, isNull);
    });

    test('note is optional', () {
      final m = Medicine.fromJson({
        'medicine_id': 2, 'name': 'B类药物', 'count': 2, 'note': '饭后',
      });
      expect(m.note, '饭后');
    });
  });

  group('MedicationRecordStatus', () {
    test('fromString maps known values', () {
      expect(MedicationRecordStatus.fromString('pending'), MedicationRecordStatus.pending);
      expect(MedicationRecordStatus.fromString('completed'), MedicationRecordStatus.completed);
      expect(MedicationRecordStatus.fromString('delayed'), MedicationRecordStatus.delayed);
    });

    // 后端**真的**会写出 'unconfirmed' 的记录(见 backend/tests/test_api.py 的
    // add_record(plan, "unconfirmed")),GET /records 会原样返回它。悄悄降级成
    // pending 会让"未确认"和"待完成"在界面上彻底分不开。
    test('fromString maps "unconfirmed" to unconfirmed, not to pending', () {
      expect(MedicationRecordStatus.fromString('unconfirmed'), MedicationRecordStatus.unconfirmed);
    });

    test('fromString on unknown string falls back to pending', () {
      expect(MedicationRecordStatus.fromString('???'), MedicationRecordStatus.pending);
    });

    test('enum has exactly 4 cases (与状态契约一致)', () {
      expect(MedicationRecordStatus.values.length, 4);
      expect(MedicationRecordStatus.values, containsAll([
        MedicationRecordStatus.pending,
        MedicationRecordStatus.completed,
        MedicationRecordStatus.delayed,
        MedicationRecordStatus.unconfirmed,
      ]));
    });
  });

  group('MedicationPlanStatus', () {
    test('fromString maps known values including unconfirmed', () {
      expect(MedicationPlanStatus.fromString('unconfirmed'), MedicationPlanStatus.unconfirmed);
      expect(MedicationPlanStatus.fromString('unknown'), MedicationPlanStatus.pending); // 兜底
    });

    test('enum has 4 cases (含 unconfirmed parser 容错)', () {
      expect(MedicationPlanStatus.values.length, 4);
    });
  });

  group('MedicationPlan', () {
    test('fromJson with slim fields (GET /plans)', () {
      final p = MedicationPlan.fromJson({
        'plan_id': 1, 'title': '早间', 'time': '08:00',
      });
      expect(p.planId, 1);
      expect(p.medicines, isNull);
      expect(p.status, isNull);
    });

    test('fromJson with full fields including status', () {
      final p = MedicationPlan.fromJson({
        'plan_id': 3, 'title': '晚间', 'time': '20:00',
        'status': 'pending',
        'medicines': [
          {'medicine_id': 1, 'name': 'A类', 'count': 1},
          {'medicine_id': 2, 'name': 'B类', 'count': 2, 'note': '饭后'},
        ],
      });
      expect(p.medicines, isNotNull);
      expect(p.medicines!.length, 2);
      expect(p.medicines![1].note, '饭后');
      expect(p.status, MedicationPlanStatus.pending);
    });
  });

  group('TodayPlan', () {
    test('fromJson with all fields', () {
      final tp = TodayPlan.fromJson({
        'date': '2026-10-11',
        'next_plan': {
          'plan_id': 3, 'title': '晚间', 'time': '20:00', 'status': 'pending',
          'medicines': [
            {'medicine_id': 1, 'name': 'A类', 'count': 1}
          ],
        },
        'plans': [
          {'plan_id': 1, 'time': '08:00', 'status': 'completed'},
          {'plan_id': 3, 'time': '20:00', 'status': 'pending'},
        ],
      });
      expect(tp.date, '2026-10-11');
      expect(tp.nextPlan, isNotNull);
      expect(tp.nextPlan!.planId, 3);
      expect(tp.plans.length, 2);
      expect(tp.plans[1].status, MedicationPlanStatus.pending);
    });

    test('fromJson with null next_plan (今日无计划)', () {
      final tp = TodayPlan.fromJson({
        'date': '2026-10-11',
        'next_plan': null,
        'plans': <Map<String, dynamic>>[],
      });
      expect(tp.nextPlan, isNull);
      expect(tp.plans, isEmpty);
    });
  });

  group('RecordsGroup', () {
    test('fromJson parses date and records', () {
      final rg = RecordsGroup.fromJson({
        'date': '2026-10-11',
        'records': [
          {'time': '08:00', 'title': '早间', 'status': 'completed'},
          {'time': '20:00', 'title': null, 'status': 'pending'},
        ],
      });
      expect(rg.date, '2026-10-11');
      expect(rg.records.length, 2);
      expect(rg.records[1].title, isNull);
    });
  });
}