import 'package:flutter/foundation.dart';

import '../data/api_client.dart';
import '../data/api_exception.dart';
import '../models/records_group.dart';

// load() 的结构刻意与 TodayPlanProvider 保持平行,便于左右对照;
// 接入 ApiClient 的那一轮必须同时改两边,不要复制出第三份。
class RecordsProvider extends ChangeNotifier {
  /// [api] 为 null 时自己建一个 [ApiClient],并且**拥有**它(dispose 时关掉);
  /// 传进来时只是借用,生命周期归调用方,见 [dispose]。
  RecordsProvider({ApiClient? api})
      : _api = api ?? ApiClient(),
        _ownsApi = api == null;

  /// 超时策略见 TodayPlanProvider._api 的注释：超时约束的是**一次**请求，
  /// 不是 `load()` 的总耗时；`Future.timeout` 也只放弃等待、不取消底层请求。
  final ApiClient _api;

  /// [_api] 是否由本 Provider 创建。决定 [dispose] 能不能关它。
  final bool _ownsApi;

  List<RecordsGroup> _records = const [];
  bool _loading = false;
  ApiException? _error;

  /// dispose() 之后就不再 notify 了。见 [_notify] 与 [load]。
  bool _disposed = false;

  /// 递增的请求序号,理由见 TodayPlanProvider._requestSeq：两次 load 重叠时,
  /// 只有最新那次请求能改状态。
  int _requestSeq = 0;

  List<RecordsGroup> get records => _records;
  bool get loading => _loading;

  /// 一定是 null 或一个可以直接展示给老人的 [ApiException]，理由与
  /// 代价见 TodayPlanProvider.error。
  ApiException? get error => _error;

  Future<void> load() async {
    // dispose() 之后再 load() 必须安静返回，理由见
    // TodayPlanProvider.load 里对同一个问题的说明。
    if (_disposed) return;
    // `_loading = true` 必须在第一个 `await` **之前**同步置位：
    // app.dart 用 `RecordsProvider()..load()` 建 Provider，记录页首帧就要看到
    // "加载中…"，晚一帧就是一张没有数据也没有加载态的空白页。
    // 接上真实 HTTP 不影响这条：请求发生在下面的 `await` 里。
    _loading = true;
    _error = null;
    _notify();
    // 本次请求的序号,理由见 TodayPlanProvider.load。
    final int token = ++_requestSeq;
    try {
      final List<RecordsGroup> data = await _api.fetchRecords();
      if (_disposed || token != _requestSeq) return;
      _records = data;
    } on ApiException catch (e) {
      // 只 catch ApiException：ApiClient 已把传输失败、超时、非 2xx、
      // success:false、JSON 解析失败、数据结构不合法全部收敛成这一种。
      // 漏出去的类型只可能是代码 bug，不该拿它的一句英文去糊弄老人。
      if (_disposed || token != _requestSeq) return;
      _error = e;
    } finally {
      // 只有最新那次请求能复位 _loading。
      if (!_disposed && token == _requestSeq) {
        _loading = false;
        // dispose() 可能正好发生在上面那个 `await` 还在飞的时候。
        _notify();
      }
    }
  }

  /// dispose() 之后 notifyListeners() 会抛 FlutterError，一律安静跳过。
  void _notify() {
    if (_disposed) return;
    notifyListeners();
  }

  /// 只关**自建**的客户端，理由见 TodayPlanProvider.dispose 的注释。
  @override
  void dispose() {
    _disposed = true;
    if (_ownsApi) {
      _api.close();
    }
    super.dispose();
  }
}
