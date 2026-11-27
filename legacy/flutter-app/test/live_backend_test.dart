import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:smart_medication_assistant/data/api_client.dart';
import 'package:smart_medication_assistant/models/medication_plan.dart';
import 'package:smart_medication_assistant/models/medication_record.dart';

/// **对接真实后端的集成测试（默认跳过）。**
///
/// 前面所有测试都打在 `MockClient` 上——那证明的是"我们自己写的 mock 和
/// 自己写的模型自洽"，证明不了后端真的长这样。本文件是整个 round 里唯一
/// 能抓到**契约漂移**的地方：把 `ApiClient` 真的打到跑起来的 FastAPI 上，
/// 逐字段核对后端返回的原始 JSON 与 `app/lib/models/` 的期望。
///
/// ## 怎么启用
///
/// ```bash
/// # 1) 起后端（**必须是临时库**，见下面的警告）
/// # 2) 跑测试：
/// SMA_LIVE_BACKEND=1 fvm flutter test test/live_backend_test.dart
/// ```
///
/// 可选环境变量：
///
/// - `SMA_LIVE_BACKEND=1`：打开这个开关。取值 `1` / `true` / `yes` / `on`
///   都算开（大小写不敏感）。
/// - `SMA_LIVE_BACKEND_BASE_URL`：后端地址，默认 `http://127.0.0.1:8000`
///   （宿主回环；模拟器里的 `10.0.2.2` 在宿主机上是不通的）。
///
/// ### ⚠️ 只对**临时库**的后端跑这个测试
///
/// 默认地址 `http://127.0.0.1:8000` 恰恰**就是**开发服务器的地址，而开发
/// 服务器用的是仓库里的 `backend/medication.db`。这个测试会建计划、确认服药，
/// 也就是**往真库里写数据**。而且它清不干净：后端没有 `DELETE /records`，
/// 删除计划只是把 `records.plan_id` 置空（`ON DELETE SET NULL`），那条
/// 「记录校验计划」的记录会永远留在 `GET /records` 里。
///
/// 所以：**先用临时库起后端**（见 `.claude/skills/run-app/SKILL.md`），
/// 再跑这个测试。
///
/// **默认跳过**是有意的：依赖外部进程的套件不是套件。CI 和普通开发者跑
/// `fvm flutter test` 时，后端不一定在跑，这个文件必须安静地跳过。
///
/// ## 断言为什么这么严
///
/// 这里刻意用**字段集合精确相等**（而不是"包含某个字段就算过"）来核对后端
/// 形状：后端多返回一个字段、或少返回一个字段，都应该让这个测试变红。
/// 宽松的断言只能证明"没坏到无法解析"，抓不到契约漂移。
///
/// 同时这里**钉死两个已知怪癖**（见 `docs/api_design.md` 与
/// `backend/main.py`）：
///
/// - `/plans/today` 的 `medicines` **不带 `note`**（只有
///   `medicine_id` / `name` / `count`），而 `GET /plans/{id}` 带 `note`。
/// - `status` 实际只有 `pending` / `completed` 两种会被写入；
///   `delayed` / `unconfirmed` 是文档里的契约值，后端目前不写。

const String _enableVar = 'SMA_LIVE_BACKEND';
const String _baseUrlVar = 'SMA_LIVE_BACKEND_BASE_URL';

/// 是否打开了"打真实后端"的开关。
///
/// 取值一律**先转小写**再比：`SMA_LIVE_BACKEND=True` / `Yes` / `ON` 这些
/// 写法很常见，而大小写敏感会让整套文件静悄悄地跳过——`flutter test` 照样
/// 打印一片绿，只是那几行 `~` 意味着"一条真实断言都没跑"。开着开关却
/// 什么都没验，比没开更危险。
bool get _liveEnabled {
  final String? value = Platform.environment[_enableVar]?.trim().toLowerCase();
  return value == '1' || value == 'true' || value == 'yes' || value == 'on';
}

/// 后端地址。宿主上跑就用回环地址，别用模拟器别名。
final String _baseUrl =
    Platform.environment[_baseUrlVar] ?? 'http://127.0.0.1:8000';

/// 没打开开关时，整个文件里的用例都带这条原因跳过。
final String? _skipReason = _liveEnabled
    ? null
    : '默认跳过：这是对接真实后端的集成测试，需要外部进程。'
        '请启动后端并设置 $_enableVar=1'
        '（可选 $_baseUrlVar 指定地址，默认 http://127.0.0.1:8000）。';

/// 后端允许的 `status` 取值全集（文档契约，含目前还没被写入的两个）。
const Set<String> _knownStatuses = {
  'pending',
  'completed',
  'delayed',
  'unconfirmed',
};

final RegExp _datePattern = RegExp(r'^\d{4}-\d{2}-\d{2}$');
final RegExp _timePattern = RegExp(r'^\d{2}:\d{2}$');

Map<String, dynamic> _decode(http.Response response) =>
    jsonDecode(utf8.decode(response.bodyBytes)) as Map<String, dynamic>;

/// 通过 API 建一个计划，返回 `plan_id`。
///
/// 用零填充的 `HH:MM`：后端选 `next_plan` 时是**按字符串比较**时间的，
/// `"9:00"` 会被排在 `"10:00"` 后面去。
Future<int> _createPlan(
  http.Client client, {
  required String title,
  required String time,
  required List<Map<String, dynamic>> medicines,
}) async {
  final http.Response response = await client.post(
    Uri.parse('$_baseUrl/plans'),
    headers: {'content-type': 'application/json'},
    body: jsonEncode({
      'title': title,
      'time': time,
      'medicines': medicines,
    }),
  );

  expect(response.statusCode, 200,
      reason: 'POST /plans 应该返回 200，实际 ${response.statusCode}');
  final Map<String, dynamic> body = _decode(response);
  expect(body['success'], isTrue, reason: 'POST /plans 应该成功：$body');
  return (body['data'] as Map<String, dynamic>)['plan_id'] as int;
}

void main() {
  group('真实后端契约：GET /plans/today', () {
    test('data 形状与模型一致，且 /plans/today 省略 medicine.note', () async {
      final http.Client client = http.Client();
      final ApiClient api = ApiClient(client: client, baseUrl: _baseUrl);

      // 自己建一个计划：不依赖库里已有什么数据，空库也能跑。
      final int planId = await _createPlan(
        client,
        title: '契约校验计划',
        time: '23:59',
        medicines: [
          {'name': '契约药物A', 'count': 1, 'note': '饭后'},
          {'name': '契约药物B', 'count': 2, 'note': ''},
        ],
      );

      try {
        final http.Response response =
            await client.get(Uri.parse('$_baseUrl/plans/today'));
        expect(response.statusCode, 200);
        final Map<String, dynamic> body = _decode(response);

        // 业务信封。
        expect(body['success'], isTrue);
        expect(body['message'], isA<String>());

        final Map<String, dynamic> data = body['data'] as Map<String, dynamic>;

        // data 恰好是 {date, next_plan, plans}，不多不少。
        expect(data.keys.toSet(), {'date', 'next_plan', 'plans'});
        expect(data['date'], matches(_datePattern));

        // plans 的每一项恰好是 {plan_id, time, status}。
        final List<Map<String, dynamic>> rawPlans =
            (data['plans'] as List<dynamic>).cast<Map<String, dynamic>>();
        for (final Map<String, dynamic> plan in rawPlans) {
          expect(plan.keys.toSet(), {'plan_id', 'time', 'status'});
          expect(plan['plan_id'], isA<int>());
          expect(plan['time'], matches(_timePattern));
          expect(plan['status'], isIn(_knownStatuses));
        }

        // 我刚建的计划必须出现在今日列表里，且是未完成状态。
        expect(rawPlans.any((p) => p['plan_id'] == planId), isTrue,
            reason: '新建的计划没出现在 /plans/today 的 plans 里');
        final Map<String, dynamic> mine =
            rawPlans.firstWhere((p) => p['plan_id'] == planId);
        expect(mine['status'], 'pending');

        // next_plan 恰好是 {plan_id, title, time, status, medicines}。
        final Object? rawNext = data['next_plan'];
        expect(rawNext, isNotNull,
            reason: '库里至少有一个计划，next_plan 不该是 null');
        final Map<String, dynamic> next = rawNext! as Map<String, dynamic>;
        expect(next.keys.toSet(),
            {'plan_id', 'title', 'time', 'status', 'medicines'});
        expect(next['plan_id'], isA<int>());
        expect(next['title'], isA<String>());
        expect(next['time'], matches(_timePattern));
        expect(next['status'], isIn(_knownStatuses));

        // **已知怪癖**：`/plans/today` 的 medicines 不带 note。
        final List<Map<String, dynamic>> rawMedicines =
            (next['medicines'] as List<dynamic>).cast<Map<String, dynamic>>();
        for (final Map<String, dynamic> medicine in rawMedicines) {
          expect(medicine.keys.toSet(), {'medicine_id', 'name', 'count'},
              reason: '/plans/today 的 medicines 应当只有 medicine_id/name/count');
          expect(medicine['medicine_id'], isA<int>());
          expect(medicine['name'], isA<String>());
          expect(medicine['count'], isA<int>());
        }

        // 同一份数据，模型解析出来必须一致——这才是"契约没漂移"的证据。
        final plan = await api.fetchTodayPlan();
        expect(plan.date, data['date']);
        expect(plan.plans, hasLength(rawPlans.length));
        for (int i = 0; i < rawPlans.length; i++) {
          expect(plan.plans[i].planId, rawPlans[i]['plan_id']);
          expect(plan.plans[i].time, rawPlans[i]['time']);
          expect(plan.plans[i].status,
              MedicationPlanStatus.fromString(rawPlans[i]['status'] as String));
        }
        expect(plan.nextPlan, isNotNull);
        expect(plan.nextPlan!.planId, next['plan_id']);
        expect(plan.nextPlan!.title, next['title']);
        expect(plan.nextPlan!.time, next['time']);
        expect(plan.nextPlan!.medicines, hasLength(rawMedicines.length));
        for (int i = 0; i < rawMedicines.length; i++) {
          expect(plan.nextPlan!.medicines![i].medicineId,
              rawMedicines[i]['medicine_id']);
          expect(plan.nextPlan!.medicines![i].name, rawMedicines[i]['name']);
          expect(plan.nextPlan!.medicines![i].count, rawMedicines[i]['count']);
          // /plans/today 不给 note，模型必须把 note 当成可缺省字段。
          expect(plan.nextPlan!.medicines![i].note, isNull);
        }

        // 对照：**详情接口**才带 note。两个接口形状不同，是当前的契约。
        final http.Response detail =
            await client.get(Uri.parse('$_baseUrl/plans/$planId'));
        expect(detail.statusCode, 200);
        final Map<String, dynamic> detailBody = _decode(detail);
        final Map<String, dynamic> detailData =
            detailBody['data'] as Map<String, dynamic>;
        final List<Map<String, dynamic>> detailMedicines = (detailData['medicines']
            as List<dynamic>).cast<Map<String, dynamic>>();
        expect(detailMedicines, hasLength(2));
        for (final Map<String, dynamic> medicine in detailMedicines) {
          expect(medicine.keys.toSet(), {'medicine_id', 'name', 'count', 'note'});
        }
        expect(detailMedicines.first['note'], '饭后');
      } finally {
        await client.delete(Uri.parse('$_baseUrl/plans/$planId'));
        api.close();
      }
    }, skip: _skipReason);
  });

  group('真实后端契约：GET /records', () {
    test('data 是分组列表，记录字段与模型一致，title 可空', () async {
      final http.Client client = http.Client();
      final ApiClient api = ApiClient(client: client, baseUrl: _baseUrl);

      final int planId = await _createPlan(
        client,
        title: '记录校验计划',
        time: '21:47',
        medicines: [
          {'name': '记录校验药物', 'count': 1, 'note': ''},
        ],
      );

      try {
        // 确认一次，产出一条今天的 completed 记录。
        final http.Response confirmed = await client.post(
          Uri.parse('$_baseUrl/records/confirm'),
          headers: {'content-type': 'application/json'},
          body: jsonEncode({'plan_id': planId}),
        );
        expect(confirmed.statusCode, 200);
        expect(_decode(confirmed)['success'], isTrue);

        final http.Response response =
            await client.get(Uri.parse('$_baseUrl/records'));
        expect(response.statusCode, 200);
        final Map<String, dynamic> body = _decode(response);
        expect(body['success'], isTrue);

        // data 必须是**列表**，不是对象。
        final Object? rawData = body['data'];
        expect(rawData, isA<List<dynamic>>());
        final List<Map<String, dynamic>> rawGroups =
            (rawData! as List<dynamic>).cast<Map<String, dynamic>>();
        expect(rawGroups, isNotEmpty);

        for (final Map<String, dynamic> group in rawGroups) {
          expect(group.keys.toSet(), {'date', 'records'});
          expect(group['date'], matches(_datePattern));
          final List<Map<String, dynamic>> rawRecords =
              (group['records'] as List<dynamic>).cast<Map<String, dynamic>>();
          for (final Map<String, dynamic> record in rawRecords) {
            // 每一项恰好是 {time, title, status}；title 可以是 null。
            expect(record.keys.toSet(), {'time', 'title', 'status'});
            expect(record['time'], matches(_timePattern));
            expect(record['title'], anyOf(isNull, isA<String>()));
            expect(record['status'], isIn(_knownStatuses));
          }
        }

        // 我这条记录必须在里面，且是 completed、标题快照正确。
        final Map<String, dynamic> myGroup = rawGroups.firstWhere(
          (g) => (g['records'] as List<dynamic>).any(
              (r) => (r as Map<String, dynamic>)['title'] == '记录校验计划'),
          orElse: () => fail('确认后的记录没出现在 /records 里'),
        );
        final Map<String, dynamic> myRecord = (myGroup['records'] as List<dynamic>)
            .cast<Map<String, dynamic>>()
            .firstWhere((r) => r['title'] == '记录校验计划');
        expect(myRecord['time'], '21:47');
        expect(myRecord['status'], 'completed');

        // 模型解析：条数、分组、字段都要对得上。
        final groups = await api.fetchRecords();
        expect(groups, hasLength(rawGroups.length));
        for (int i = 0; i < rawGroups.length; i++) {
          expect(groups[i].date, rawGroups[i]['date']);
          expect(groups[i].records,
              hasLength((rawGroups[i]['records'] as List<dynamic>).length));
        }
        final parsed = groups
            .expand((g) => g.records)
            .firstWhere((r) => r.title == '记录校验计划');
        expect(parsed.time, '21:47');
        expect(parsed.status, MedicationRecordStatus.completed);
      } finally {
        // 删掉计划：记录会被置空 plan_id 但**保留**（后端没有 DELETE /records）。
        // 那条「记录校验计划」会留在 GET /records 里 —— 这是没有删除接口时的
        // 固有限制，只能靠"只对临时库跑"来兜住。
        await client.delete(Uri.parse('$_baseUrl/plans/$planId'));
        api.close();
      }
    }, skip: _skipReason);
  });

  group('真实后端契约：错误形状', () {
    test('参数校验失败是 422 + FastAPI 原生 detail，不是业务信封', () async {
      final http.Client client = http.Client();
      try {
        final http.Response response = await client.post(
          Uri.parse('$_baseUrl/plans'),
          headers: {'content-type': 'application/json'},
          // 故意缺 `medicines`（以及必填的 title）。
          body: jsonEncode({'time': '09:00'}),
        );

        expect(response.statusCode, 422);
        final Map<String, dynamic> body = _decode(response);

        // 422 的 body 里**没有** success —— 客户端必须先判状态码再解信封，
        // 否则会把 422 当成"业务失败"甚至当成"成功但字段缺失"。
        expect(body.containsKey('success'), isFalse,
            reason: '422 的 body 不该是 {success, message, data} 信封');
        expect(body['detail'], isA<List<dynamic>>());
        final List<dynamic> detail = body['detail'] as List<dynamic>;
        expect(detail, isNotEmpty);
        expect((detail.first as Map<String, dynamic>)['loc'], isA<List<dynamic>>());
      } finally {
        client.close();
      }
    }, skip: _skipReason);

    test('业务失败是 HTTP 200 + success:false', () async {
      final http.Client client = http.Client();
      try {
        final http.Response response =
            await client.get(Uri.parse('$_baseUrl/plans/999999'));
        expect(response.statusCode, 200,
            reason: '业务失败按契约用 HTTP 200');
        final Map<String, dynamic> body = _decode(response);
        expect(body['success'], isFalse);
        expect(body['message'], isA<String>());
        expect((body['message'] as String).isNotEmpty, isTrue);
        expect(body['data'], isNull);
      } finally {
        client.close();
      }
    }, skip: _skipReason);
  });
}
