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
      // title 显式写成 null(而不是省略这个键):真实后端的 /records **总是**
      // 带着 title 键,只是值可能为 null(计划被删、名称快照取不回来时)。
      // 省略键会让这个 fixture 与线上格式对不上——真后端集成测试做的是
      // 字段集合精确相等,夹具应当就是线上格式的样本。
      // 真实后端的 records.plan_title 是 confirm 时存下的名称快照,删除计划
      // 不会清空它,所以 title 为 null 只出现在旧数据里。
      // 另注:status 的 'delayed' 真实后端目前**从不写入**(实测只产出
      // pending / completed),但状态契约里有它,枚举也保留,这里让它在
      // 开发期可达。
      {'time': '13:00', 'title': null, 'status': 'delayed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'completed'},
    ],
  },
];