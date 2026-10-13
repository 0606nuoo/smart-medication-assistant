import 'package:flutter/foundation.dart';

import '../data/mock/mock_records.dart';
import '../models/records_group.dart';

// load() 的结构刻意与 TodayPlanProvider 保持平行,便于左右对照;
// 接入 ApiClient 的那一轮必须同时改两边,不要复制出第三份。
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
      // 当前不可达:解析的是已知的 const mock 字面量,不会抛。
      // 等 ApiClient 真正接管网络请求、返回体可失败时,该分支才可达,届时补测试。
      _error = e;
    } finally {
      _loading = false;
      notifyListeners();
    }
  }
}