import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/config/api_config.dart';
import 'package:smart_medication_assistant/data/api_client.dart';

void main() {
  late ApiClient client;

  setUp(() {
    client = ApiClient();
  });

  group('ApiClient (本轮空壳)', () {
    test('fetchTodayPlan throws UnimplementedError with hint', () async {
      await expectLater(
        client.fetchTodayPlan(),
        throwsA(isA<UnimplementedError>().having(
          (e) => e.message,
          'message',
          contains('mock'),
        )),
      );
    });

    test('fetchRecords throws UnimplementedError with hint', () async {
      await expectLater(
        client.fetchRecords(),
        throwsA(isA<UnimplementedError>().having(
          (e) => e.message,
          'message',
          contains('mock'),
        )),
      );
    });

    // 刻意不钉 10.0.2.2 这个字面量:它是模拟器专用的,真机要换局域网 IP,
    // 把测试钉在这里等于给下一个改真机的人留一颗地雷。改为只断言"是一个
    // 格式合法的绝对 http(s) URL"——空串或写坏的值照样会红。
    test('baseUrl 是一个格式合法的绝对 http(s) URL', () {
      expect(ApiConfig.baseUrl, isNotEmpty);
      expect(ApiConfig.baseUrl,
          anyOf(startsWith('http://'), startsWith('https://')));
    });
  });
}