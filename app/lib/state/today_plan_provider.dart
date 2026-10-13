import 'package:flutter/foundation.dart';

import '../data/mock/mock_today_plan.dart';
import '../models/today_plan.dart';

class TodayPlanProvider extends ChangeNotifier {
  TodayPlan? _today;
  bool _loading = false;
  Object? _error;

  TodayPlan? get today => _today;
  bool get loading => _loading;
  Object? get error => _error;

  Future<void> load() async {
    _loading = true;
    _error = null;
    notifyListeners();
    try {
      await Future<void>.delayed(const Duration(milliseconds: 50));
      _today = TodayPlan.fromJson(mockTodayPlanJson);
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