const Map<String, dynamic> mockTodayPlanJson = {
  'date': '2026-10-11',
  'next_plan': {
    'plan_id': 3,
    'title': '晚间服药',
    'time': '20:00',
    'status': 'pending',
    'medicines': [
      {'medicine_id': 1, 'name': 'A类药物', 'count': 1},
      // 下面这条刻意带 note,用来跑通 Medicine.note 的可选分支。
      // 注意:真实后端的 /plans/today **不返回** note(实测 2026-10-24,
      // 响应里只有 medicine_id / name / count),只有 GET /plans/{id} 才带它。
      // 这里保留该字段是为了让可选分支在开发期真正被跑到,不是声称
      // /plans/today 会返回它。
      {'medicine_id': 2, 'name': 'B类药物', 'count': 2, 'note': '饭后'},
    ],
  },
  'plans': [
    {'plan_id': 1, 'time': '08:00', 'status': 'completed'},
    {'plan_id': 2, 'time': '13:00', 'status': 'completed'},
    {'plan_id': 3, 'time': '20:00', 'status': 'pending'},
  ],
};