import 'package:flutter/foundation.dart';

import '../data/mock/mock_records.dart';
import '../models/records_group.dart';

class RecordsProvider extends ChangeNotifier {
  List<RecordsGroup> _records = const [];
  bool _loading = false;
  Object? _error;

  List<RecordsGroup> get records => _records;
  bool get loading => _loading;
  Object? get error => _error;

  Future<void> load() async {
    _loading = true;
    _error = null;
    notifyListeners();
    try {
      await Future<void>.delayed(const Duration(milliseconds: 50));
      _records = mockRecordsJson
          .map((e) => RecordsGroup.fromJson(e))
          .toList(growable: false);
    } catch (e) {
      _error = e;
    } finally {
      _loading = false;
      notifyListeners();
    }
  }
}