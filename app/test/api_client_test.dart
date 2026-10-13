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

    test('baseUrl 包含 10.0.2.2', () {
      expect(ApiConfig.baseUrl, contains('10.0.2.2'));
    });

    test('ApiClient 可以被实例化', () {
      expect(client, isNotNull);
    });
  });
}