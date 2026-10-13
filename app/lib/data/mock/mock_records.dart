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
      {'time': '13:00', 'title': '午间服药', 'status': 'delayed'},
      {'time': '20:00', 'title': '晚间服药', 'status': 'completed'},
    ],
  },
];