class MedicationRecord {
  final String time;
  final String? title;
  final MedicationRecordStatus status;

  const MedicationRecord({
    required this.time,
    required this.status,
    this.title,
  });

  factory MedicationRecord.fromJson(Map<String, dynamic> json) => MedicationRecord(
        time: json['time'] as String,
        title: json['title'] as String?,
        status: MedicationRecordStatus.fromString(json['status'] as String),
      );

  Map<String, dynamic> toJson() => {
        'time': time,
        if (title != null) 'title': title,
        'status': status.name,
      };
}

enum MedicationRecordStatus {
  pending,
  completed,
  delayed;

  static MedicationRecordStatus fromString(String s) {
    for (final v in values) {
      if (v.name == s) return v;
    }
    return MedicationRecordStatus.pending;
  }
}