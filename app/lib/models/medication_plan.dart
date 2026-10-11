import 'medicine.dart';

class MedicationPlan {
  final int planId;
  final String title;
  final String time;
  final List<Medicine>? medicines;
  final MedicationPlanStatus? status;

  const MedicationPlan({
    required this.planId,
    required this.title,
    required this.time,
    this.medicines,
    this.status,
  });

  factory MedicationPlan.fromJson(Map<String, dynamic> json) => MedicationPlan(
        planId: json['plan_id'] as int,
        title: json['title'] as String,
        time: json['time'] as String,
        medicines: (json['medicines'] as List<dynamic>?)
            ?.map((e) => Medicine.fromJson(e as Map<String, dynamic>))
            .toList(),
        status: json['status'] == null
            ? null
            : MedicationPlanStatus.fromString(json['status'] as String),
      );

  Map<String, dynamic> toJson() => {
        'plan_id': planId,
        'title': title,
        'time': time,
        if (medicines != null) 'medicines': medicines!.map((m) => m.toJson()).toList(),
        if (status != null) 'status': status!.name,
      };
}

enum MedicationPlanStatus {
  pending,
  completed,
  delayed,
  unconfirmed; // 容错用,UI 不单独展示

  static MedicationPlanStatus fromString(String s) {
    for (final v in values) {
      if (v.name == s) return v;
    }
    return MedicationPlanStatus.pending;
  }
}