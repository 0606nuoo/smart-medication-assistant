import 'medication_record.dart';

class RecordsGroup {
  final String date;
  final List<MedicationRecord> records;

  const RecordsGroup({required this.date, required this.records});

  factory RecordsGroup.fromJson(Map<String, dynamic> json) => RecordsGroup(
        date: json['date'] as String,
        records: (json['records'] as List<dynamic>)
            .map((e) => MedicationRecord.fromJson(e as Map<String, dynamic>))
            .toList(),
      );
}