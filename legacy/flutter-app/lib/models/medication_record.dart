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

/// 服药记录的状态。
///
/// 四个取值与状态契约一致（`pending` / `completed` / `delayed` /
/// `unconfirmed`）。第一轮这里只有三个，把 `unconfirmed` 兜底成了 `pending`
/// —— 但后端**真的**会写出 `unconfirmed` 的记录（`backend/tests/test_api.py`
/// 里有 `add_record(plan, "unconfirmed")`，`GET /records` 会原样返回它），
/// 而数据库没有 CHECK 约束。悄悄降级成 `pending` 会让"未确认"在界面上
/// 与"待完成"完全无法区分，而两者在业务上并不是一回事。
///
/// 注意 `unconfirmed` 与 `pending` **都未完成**，界面上都显示「待完成」——
/// 枚举要如实反映契约，界面要不要区分是另一回事。
enum MedicationRecordStatus {
  pending,
  completed,
  delayed,
  unconfirmed;

  static MedicationRecordStatus fromString(String s) {
    for (final v in values) {
      if (v.name == s) return v;
    }
    return MedicationRecordStatus.pending;
  }
}