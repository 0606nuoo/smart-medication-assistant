import 'dart:convert';

import 'package:http/http.dart' as http;

import '../config/api_config.dart';
import '../models/records_group.dart';
import '../models/today_plan.dart';
import 'api_exception.dart';

class ApiClient {
  final http.Client _httpClient;

  ApiClient({http.Client? client}) : _httpClient = client ?? http.Client();

  Future<TodayPlan> fetchTodayPlan() async {
    final dynamic data = await _getEnvelopeData('/plans/today');
    if (data is! Map<String, dynamic>) {
      throw ApiException('今日计划数据格式不正确', statusCode: 200);
    }
    return TodayPlan.fromJson(data);
  }

  Future<List<RecordsGroup>> fetchRecords() async {
    final dynamic data = await _getEnvelopeData('/records');
    if (data is! List) {
      throw ApiException('服药记录数据格式不正确', statusCode: 200);
    }
    return data
        .map((e) => RecordsGroup.fromJson(e as Map<String, dynamic>))
        .toList();
  }

  /// 发一次 GET，返回业务信封里的 `data`。
  ///
  /// 判定顺序是刻意的：**先看 HTTP 状态码，再解业务信封**。FastAPI 的
  /// 参数校验失败（422）与路径不存在（404）返回的是 `{"detail": ...}`，
  /// 不是 `{success, message, data}`；先解信封会把 422 误当成一个
  /// “success 字段缺失” 的普通业务失败。
  Future<dynamic> _getEnvelopeData(String path) async {
    final http.Response response;
    try {
      response = await _httpClient.get(Uri.parse('${ApiConfig.baseUrl}$path'));
    } catch (_) {
      // SocketException / ClientException / TimeoutException 一律收敛成
      // ApiException，页面不必 import dart:io。
      throw const ApiException('网络连接失败，请检查网络后重试');
    }

    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw ApiException(
        _httpErrorMessage(response.statusCode),
        statusCode: response.statusCode,
      );
    }

    final dynamic body;
    try {
      body = jsonDecode(response.body);
    } catch (_) {
      throw ApiException(
        '服务器返回的内容无法解析（${response.statusCode}）',
        statusCode: response.statusCode,
      );
    }

    if (body is! Map<String, dynamic> || body['success'] != true) {
      final dynamic message = body is Map<String, dynamic> ? body['message'] : null;
      throw ApiException(
        message is String && message.isNotEmpty ? message : '请求失败，请稍后重试',
        statusCode: response.statusCode,
      );
    }

    return body['data'];
  }

  String _httpErrorMessage(int statusCode) {
    if (statusCode == 404) return '找不到该服务地址，请检查服务是否已启动（$statusCode）';
    if (statusCode == 422) return '请求参数不正确（$statusCode）';
    return '服务器暂时不可用，请稍后重试（$statusCode）';
  }
}
