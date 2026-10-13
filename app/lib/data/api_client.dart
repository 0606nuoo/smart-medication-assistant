import '../config/api_config.dart';
import '../models/today_plan.dart';
import '../models/records_group.dart';

class ApiClient {
  Future<TodayPlan> fetchTodayPlan() async {
    throw UnimplementedError(
      '本轮先走 mock,真实 HTTP 留给写业务时接入;baseUrl=${ApiConfig.baseUrl}',
    );
  }

  Future<List<RecordsGroup>> fetchRecords() async {
    throw UnimplementedError(
      '本轮先走 mock,真实 HTTP 留给写业务时接入;baseUrl=${ApiConfig.baseUrl}',
    );
  }
}