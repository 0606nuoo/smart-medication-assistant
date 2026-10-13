import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Android 侧的静态配置护栏。
///
/// 终审发现两个真实的发布阻断项，都不在 Dart 代码里、也没有任何测试覆盖，
/// 而本机**无法**跑 `flutter build apk` 来暴露它们（GitHub 被阻断，Gradle
/// 发行包下不下来）。这里用普通的 `test()` 直接读配置文件，把"应该是什么"
/// 写死，并把已知的失败项标成 `skip`——缺陷留在测试里可追踪，修好后删掉一行
/// skip 即成为验证。
///
/// 注意：这些断言一律写成**期望状态**，绝不反过来断言当前的坏行为，
/// 否则等于把缺陷焊死。
void main() {
  // `flutter test` 的工作目录是 app/。
  final manifest = File(
    'android/app/src/main/AndroidManifest.xml',
  );
  final buildGradle = File('android/app/build.gradle.kts');

  group('Android 网络权限', () {
    test(
      'main manifest 必须声明 INTERNET 权限',
      () {
        expect(
          manifest.readAsStringSync(),
          contains('android.permission.INTERNET'),
          reason:
              'main/AndroidManifest.xml 没有声明 INTERNET。'
              'src/debug/ 与 src/profile/ 各自声明了，但 release 构建只合并 main，'
              '所以 `flutter build apk --release` 产出的 APK 根本没有网络权限——'
              '这比明文 HTTP 被拦截更早一步失败。',
        );
      },
      skip:
          '已知发布阻断项，尚未修复。给 android/app/src/main/AndroidManifest.xml '
          '加上 <uses-permission android:name="android.permission.INTERNET"/> '
          '之后，删掉本行的 skip 即可转为验证。',
    );
  });

  group('发布签名', () {
    test(
      'release buildType 不得借用 debug 密钥',
      () {
        expect(
          buildGradle.readAsStringSync(),
          isNot(
            contains('signingConfig = signingConfigs.getByName("debug")'),
          ),
          reason:
              'release buildType 仍指向 debug 密钥。debug 密钥是公开的，'
              '任何人都能签出同包名的更新覆盖安装；Play 也会拒收。'
              '需要配置自己的 release keystore。',
        );
      },
      skip:
          '已知发布阻断项，尚未修复。在 android/app/build.gradle.kts 配置自己的 '
          'release signingConfigs 之后，删掉本行的 skip 即可转为验证。',
    );
  });
}