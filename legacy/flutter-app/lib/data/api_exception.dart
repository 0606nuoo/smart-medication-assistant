/// 接口调用失败时抛出的唯一异常类型。
///
/// 页面层只 catch 这一种类型：网络不通、超时、HTTP 非 2xx、业务 `success:false`
/// 全部收敛到这里，不把 `dart:io` / `package:http` 的原生异常漏给 UI。
class ApiException implements Exception {
  /// 可以直接展示给老人的中文提示。
  final String message;

  /// HTTP 状态码；网络层失败（连状态码都没拿到）时为 null。
  final int? statusCode;

  const ApiException(this.message, {this.statusCode});

  @override
  String toString() => 'ApiException($statusCode): $message';
}
