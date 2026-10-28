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
  ApiException? _error;

  /// dispose() 之后就不再 notify 了。见 [_notify] 与 [load]。
  bool _disposed = false;

  /// 递增的请求序号。
  ///
  /// 两次 [load] 重叠时，**旧**的那次完全可能比新的那次更晚返回。若不比对
  /// 序号，旧请求会用自己的结果覆盖新请求的数据（旧请求的 `finally` 还会
  /// 把 `_loading` 提前置回 false，而此时新请求还在飞 —— 页面于是提前退出
  /// 加载态，掉进"既没在加载、也没报错、却仍然没有数据"那个分支）。
  ///
  /// 序号让"**只有最新一次请求能改状态**"成为硬规则。今天够不着这条路径
  /// （重试按钮挡住了连点、下拉刷新也点不动），但它和那条闸门是同一类问题，
  /// 与其等它真的发生再查，不如把规则写死。
  int _requestSeq = 0;

  TodayPlan? get today => _today;
  bool get loading => _loading;

  /// 一定是 null 或一个可以直接展示给老人的 [ApiException]：赋值路径只有
  /// `= null` 和 `on ApiException` 分支里的 `= e` 两处。
  ///
  /// 刻意不写成 `Object?`：写成那样，Task D 拿 `error!.message` 去拼中文
  /// 提示时编译器不会拦着谁误赋一个别的类型，而一次误赋就会把一句英文
  /// `TypeError` 糊到老人脸上 —— 正好是本任务要防的那类事故。
  ApiException? get error => _error;

  Future<void> load() async {
    // dispose() 之后再 load() 必须安静返回。`notifyListeners()` 写在 try
    // 外面，dispose 之后调用会抛 "A TodayPlanProvider was used after being
    // disposed" 的 FlutterError，而 `on ApiException` 抓不到它，会变成
    // 未处理的异步异常。今天还够不着（MultiProvider 在 MaterialApp 之上，
    // Provider 只在整棵树拆除时才死），但 Task D 要加重试按钮，而
    // home_page.dart 已经有 `onRefresh: () => ...load()` —— 用户在页面
    // 离开的一瞬间点一下，就正好撞上这条路。
    if (_disposed) return;
    // `_loading = true` 必须在第一个 `await` **之前**同步置位：
    // app.dart 用 `TodayPlanProvider()..load()` 建 Provider，首帧就要看到
    // "加载中…"，晚一帧就是一张没有数据也没有加载态的空白首页。
    // 接上真实 HTTP 不影响这条：请求发生在下面的 `await` 里。
    _loading = true;
    _error = null;
    _notify();
    // 本次请求的序号。比 _requestSeq 小说明已经有更新的请求发起了,
    // 这一次的返回值一律作废——见 [_requestSeq]。
    final int token = ++_requestSeq;
    try {
      final TodayPlan data = await _api.fetchTodayPlan();
      if (_disposed || token != _requestSeq) return;
      _today = data;
    } on ApiException catch (e) {
      // 只 catch ApiException：ApiClient 已把传输失败、超时、非 2xx、
      // success:false、JSON 解析失败、数据结构不合法全部收敛成这一种。
      // 漏出去的类型只可能是代码 bug，不该拿它的一句英文去糊弄老人。
      if (_disposed || token != _requestSeq) return;
      _error = e;
    } finally {
      // 只有最新那次请求能复位 _loading。旧请求的 finally 若也去置 false,
      // 就会在新请求还在飞的时候把页面踢出加载态。
      if (!_disposed && token == _requestSeq) {
        _loading = false;
        // 这一次 _notify 尤其关键：dispose() 可能正好发生在上面那个
        // `await` 还在飞的时候（用户点完重试立刻退出页面）。
        _notify();
      }
    }
  }

  /// dispose() 之后 notifyListeners() 会抛 FlutterError。一律走这里，
  /// 让"通知已经没人要了"变成安静的空操作。
  void _notify() {
    if (_disposed) return;
    notifyListeners();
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
    _disposed = true;
    if (_ownsApi) {
      _api.close();
    }
    super.dispose();
  }
}
