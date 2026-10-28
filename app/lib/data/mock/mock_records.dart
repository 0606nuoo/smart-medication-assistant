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
      // 真实后端的 records.plan_title 是 confirm 时存下的名称快照,删除计划
      // 不会清空它,所以 title 为 null 只出现在旧数据里。
      // 另注:status 的 'delayed' 真实后端目前**从不写入**(实测只产出
      // pending / completed),但状态契约里有它,枚举也保留,这里让它在
      // 开发期可达。
      {'time': '13:00', 'status': 'delayed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'completed'},
    ],
  },
];