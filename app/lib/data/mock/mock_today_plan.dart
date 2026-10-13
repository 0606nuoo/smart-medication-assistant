const Map<String, dynamic> mockTodayPlanJson = {
  'date': '2026-10-11',
  'next_plan': {
    'plan_id': 3,
    'title': '晚间服药',
    'time': '20:00',
    'status': 'pending',
    'medicines': [
      {'medicine_id': 1, 'name': 'A类药物', 'count': 1},
      {'medicine_id': 2, 'name': 'B类药物', 'count': 2, 'note': '饭后'},
    ],
  },
  'plans': [
    {'plan_id': 1, 'time': '08:00', 'status': 'completed'},
    {'plan_id': 2, 'time': '13:00', 'status': 'completed'},
    {'plan_id': 3, 'time': '20:00', 'status': 'pending'},
  ],
};