import 'dart:convert';

import 'package:http/http.dart' as http;

import '../config/api_config.dart';
import '../models/records_group.dart';
import '../models/today_plan.dart';
import 'api_exception.dart';

class ApiClient {
  /// 单次请求的默认等待上限。`http.Client` 自己没有超时，弱信号下连接可能既不
  /// 报错也不返回，页面会一直转圈。超时是传输层策略，统一放在这里，
  /// 由每个 Provider 各自实现必然忘掉第四个接口。
  static const Duration defaultTimeout = Duration(seconds: 15);

  final http.Client _httpClient;
  final Duration _timeout;
  final String _baseUrl;

  /// [timeout] 只为测试可注入（否则测试要么真等 15 秒，要么得引入
  /// `package:fake_async` 这个未声明的依赖）。生产代码一律用默认值。
  ///
  /// [baseUrl] 同理：默认取 [ApiConfig.baseUrl]（模拟器别名 `10.0.2.2`），
  /// 生产代码一律不传。只有对接**真实后端**的集成测试需要指向
  /// `http://127.0.0.1:8000`——那是宿主回环地址，不是模拟器别名。
  /// 做成构造参数而不是改 [ApiConfig] 的编译期常量，是为了让
  /// `android_config_test.dart` 那条"baseUrl 主机必须在明文豁免名单里"的
  /// 护栏在集成测试运行时依然按生产值判定，不被测试参数悄悄改掉。
  ApiClient({http.Client? client, Duration? timeout, String? baseUrl})
      : _httpClient = client ?? http.Client(),
        _timeout = timeout ?? defaultTimeout,
        _baseUrl = baseUrl ?? ApiConfig.baseUrl;

  Future<TodayPlan> fetchTodayPlan() async {
    final dynamic data = await _getEnvelopeData('/plans/today');
    if (data is! Map<String, dynamic>) {
      throw ApiException('今日计划数据格式不正确，请稍后重试', statusCode: 200);
    }
    try {
      return TodayPlan.fromJson(data);
    } catch (_) {
      // fromJson 里是一串硬 cast（as String / as List<dynamic>），后端字段
      // 缺失或类型漂移会抛 _TypeError。Task C 的 Provider 只 catch
      // `on ApiException`，漏出去就是未处理异步异常 + 老人看到红屏。
      throw ApiException('今日计划数据格式不正确，请稍后重试', statusCode: 200);
    }
  }

  Future<List<RecordsGroup>> fetchRecords() async {
    final dynamic data = await _getEnvelopeData('/records');
    if (data is! List) {
      throw ApiException('服药记录数据格式不正确，请稍后重试', statusCode: 200);
    }
    try {
      return data
          .map((e) => RecordsGroup.fromJson(e as Map<String, dynamic>))
          .toList();
    } catch (_) {
      throw ApiException('服药记录数据格式不正确，请稍后重试', statusCode: 200);
    }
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
      response = await _httpClient
          .get(Uri.parse('$_baseUrl$path'))
          .timeout(_timeout);
    } catch (_) {
      // SocketException / ClientException / TimeoutException 一律收敛成
      // ApiException，页面不必 import dart:io 或 dart:async。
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
      // 刻意不用 `response.body`：它按响应头里**声明**的 charset 解码。声明错了
      // （`charset=iso-8859-1` 之类）就会静默解出一串乱码 —— 实测一个
      // `text/html; charset=iso-8859-1` 的 200 JSON 会**成功**解析出
      // "æéæè¯"（"早间服药"的乱码），全程不报任何错，把垃圾中文直接端到
      // 老人眼前。JSON 按规范就是 UTF-8，所以自己解字节，绕开响应头。
      body = jsonDecode(utf8.decode(response.bodyBytes));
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

  /// 关闭底层 `http.Client`，释放它持有的连接。
  ///
  /// 只由**持有**本 ApiClient 的一方在生命周期末尾调用（目前是 Provider 的
  /// `dispose()`）。把 client 借出去的调用方不该关它。
  ///
  /// 这一步不是为了"完整性"：`_getEnvelopeData` 里的 `.timeout()` 只是放弃
  /// 等待，并不会取消已经发出去的那条 socket —— 弱网下那些请求会一直挂着到
  /// 自己结束。`close()` 是目前唯一能把它们一次性掐掉的手段。
  void close() => _httpClient.close();
}
