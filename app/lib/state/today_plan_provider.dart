import 'package:flutter/foundation.dart';

import '../data/api_client.dart';
import '../data/api_exception.dart';
import '../models/today_plan.dart';

// load() 的结构刻意与 RecordsProvider 保持平行,便于左右对照;
// 接入 ApiClient 的那一轮必须同时改两边,不要复制出第三份。
class TodayPlanProvider extends ChangeNotifier {
  /// [api] 为 null 时自己建一个 [ApiClient],并且**拥有**它(dispose 时关掉);
  /// 传进来时只是借用,生命周期归调用方,见 [dispose]。
  TodayPlanProvider({ApiClient? api})
      : _api = api ?? ApiClient(),
        _ownsApi = api == null;

  /// 超时策略（Task B 定下、这里落地）：
  ///
  /// [ApiClient.defaultTimeout] 约束的是**一次**请求，不是 `load()` 的总耗时。
  /// 一次 `load()` 只发一个请求，所以现在是 15 秒；以后改成串行拉多个接口，
  /// 最坏耗时会按次数线性增长（两个接口就是 30 秒）。Task D 做错误文案和重试
  /// UI 时请按"整轮可能几十秒"设计，不要按 15 秒。
  ///
  /// 另一条已知缺口：`Future.timeout` 只是**放弃等待**，不会取消底层请求 ——
  /// 弱网下 socket 会一直占着直到自己结束。Task D 加上重试按钮后，用户在坏
  /// 网络上反复点重试会不断叠加这些悬着的请求。本轮不做取消机制，`dispose()`
  /// 里的 `close()` 是目前唯一的回收手段。
  final ApiClient _api;

  /// [_api] 是否由本 Provider 创建。决定 [dispose] 能不能关它。
  final bool _ownsApi;

  TodayPlan? _today;
  bool _loading = false;
  Object? _error;

  TodayPlan? get today => _today;
  bool get loading => _loading;
  Object? get error => _error;

  Future<void> load() async {
    // `_loading = true` 必须在第一个 `await` **之前**同步置位：
    // app.dart 用 `TodayPlanProvider()..load()` 建 Provider，首帧就要看到
    // "加载中…"，晚一帧就是一张没有数据也没有加载态的空白首页。
    // 接上真实 HTTP 不影响这条：请求发生在下面的 `await` 里。
    _loading = true;
    _error = null;
    notifyListeners();
    try {
      _today = await _api.fetchTodayPlan();
    } on ApiException catch (e) {
      // 只 catch ApiException：ApiClient 已把传输失败、超时、非 2xx、
      // success:false、JSON 解析失败、数据结构不合法全部收敛成这一种。
      // 漏出去的类型只可能是代码 bug，不该拿它的一句英文去糊弄老人。
      _error = e;
    } finally {
      _loading = false;
      notifyListeners();
    }
  }

  /// 只关**自建**的客户端。
  ///
  /// 注入进来的 `api` 属于调用方（测试里的 MockClient、将来可能的共享单例），
  /// 在这里关掉等于从别人手里抢资源 —— 复用同一个 client 的另一个调用方会
  /// 在半路上炸掉。
  ///
  /// 自建的那份必须关：`http.Client` 各自持有一套连接池，Provider 被
  /// ChangeNotifierProvider 销毁时不关，等于每开一次首页漏一次连接。
  /// 上面的超时又不会取消悬着的请求，`close()` 是把它们一次性收掉的地方。
  @override
  void dispose() {
    if (_ownsApi) {
      _api.close();
    }
    super.dispose();
  }
}
