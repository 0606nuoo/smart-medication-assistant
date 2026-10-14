import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Android 侧的静态配置护栏。
///
/// 终审发现的发布阻断项都不在 Dart 代码里。这里用普通的 `test()` 直接读配置文件，
/// 把"应该是什么"写死，并对仍已知未修复的失败项标成 `skip`——缺陷留在测试里
/// 可追踪，修好后删掉那几行 skip 即成为验证。
///
/// 注意：这些断言一律写成**期望状态**，绝不反过来断言当前的坏行为，
/// 否则等于把缺陷焊死。
void main() {
  // `flutter test` 的工作目录是 app/。
  final manifest = File(
    'android/app/src/main/AndroidManifest.xml',
  );
  final buildGradle = File('android/app/build.gradle.kts');
  final networkSecurityConfig = File(
    'android/app/src/main/res/xml/network_security_config.xml',
  );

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
    );

    test(
      '明文 HTTP 必须默认拒绝，且只在开发期回环地址上豁免',
      () {
        expect(
          networkSecurityConfig.existsSync(),
          isTrue,
          reason:
              '缺少 android/app/src/main/res/xml/network_security_config.xml。'
              '没有它时 Android 9+ 会全局拒绝明文，'
              '而 ApiConfig.baseUrl 现在就是 http://10.0.2.2:8000。',
        );

        final config = networkSecurityConfig.readAsStringSync();
        expect(
          config,
          contains('<base-config cleartextTrafficPermitted="false"'),
          reason:
              '网络安全配置里没有默认拒绝明文的 base-config。'
              '这服药 App 的数据不该走明文，base-config 是兜底闸门；'
              '一旦被删掉或改成 true，就等于给全站开了明文。',
        );

        expect(
          manifest.readAsStringSync(),
          contains('android:networkSecurityConfig="@xml/network_security_config"'),
          reason:
              'main/AndroidManifest.xml 的 <application> 没有引用 '
              'android:networkSecurityConfig="...network_security_config"，'
              '配置文件写了也不会生效。',
        );
      },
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