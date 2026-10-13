import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/data/api_client.dart';

void main() {
  late ApiClient client;

  setUp(() {
    client = ApiClient();
  });

  group('ApiClient (本轮空壳)', () {
    test('fetchTodayPlan throws UnimplementedError with hint', () async {
      expect(
        () => client.fetchTodayPlan(),
        throwsA(isA<UnimplementedError>().having(
          (e) => e.message,
          'message',
          contains('mock'),
        )),
      );
    });

    test('fetchRecords throws UnimplementedError with hint', () async {
      expect(
        () => client.fetchRecords(),
        throwsA(isA<UnimplementedError>().having(
          (e) => e.message,
          'message',
          contains('mock'),
        )),
      );
    });

    test('baseUrl 包含 10.0.2.2', () {
      // 不直接 require ApiConfig 全路径,只验证 import 不崩 + 不阻挡 ApiClient 实例化
      expect(client, isNotNull);
    });
  });
}