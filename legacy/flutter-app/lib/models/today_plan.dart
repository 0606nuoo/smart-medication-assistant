import 'medication_plan.dart';

class TodayPlan {
  final String date;
  final MedicationPlan? nextPlan;
  final List<TodayStatusEntry> plans;

  const TodayPlan({
    required this.date,
    required this.nextPlan,
    required this.plans,
  });

  factory TodayPlan.fromJson(Map<String, dynamic> json) => TodayPlan(
        date: json['date'] as String,
        nextPlan: json['next_plan'] == null
            ? null
            : MedicationPlan.fromJson(json['next_plan'] as Map<String, dynamic>),
        plans: (json['plans'] as List<dynamic>)
            .map((e) => TodayStatusEntry.fromJson(e as Map<String, dynamic>))
            .toList(),
      );
}

class TodayStatusEntry {
  final int planId;
  final String time;
  final MedicationPlanStatus status;

  const TodayStatusEntry({
    required this.planId,
    required this.time,
    required this.status,
  });

  factory TodayStatusEntry.fromJson(Map<String, dynamic> json) => TodayStatusEntry(
        planId: json['plan_id'] as int,
        time: json['time'] as String,
        status: MedicationPlanStatus.fromString(json['status'] as String),
      );
}