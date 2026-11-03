class Medicine {
  final int medicineId;
  final String name;
  final int count;
  final String? note;

  const Medicine({
    required this.medicineId,
    required this.name,
    required this.count,
    this.note,
  });

  factory Medicine.fromJson(Map<String, dynamic> json) => Medicine(
        medicineId: json['medicine_id'] as int,
        name: json['name'] as String,
        count: json['count'] as int,
        note: json['note'] as String?,
      );

  Map<String, dynamic> toJson() => {
        'medicine_id': medicineId,
        'name': name,
        'count': count,
        if (note != null) 'note': note,
      };
}