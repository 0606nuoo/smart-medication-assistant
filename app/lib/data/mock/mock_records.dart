const List<Map<String, dynamic>> mockRecordsJson = [
  {
    'date': '2026-10-11',
    'records': [
      {'time': '08:00', 'title': '早间服药', 'status': 'completed'},
      {'time': '13:00', 'title': '午间服药', 'status': 'completed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'pending'},
    ],
  },
  {
    'date': '2026-10-10',
    'records': [
      {'time': '08:00', 'title': '早间服药', 'status': 'completed'},
      // 刻意省略 title:模拟"计划已被删除、名称快照取不回来"的记录,
      // 让 RecordsPage 的 `(已删除计划)` 回退分支在开发期真实可达。
      {'time': '13:00', 'status': 'delayed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'completed'},
    ],
  },
];