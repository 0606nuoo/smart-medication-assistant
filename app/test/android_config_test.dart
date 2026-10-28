import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:smart_medication_assistant/config/api_config.dart';

/// Android 侧的静态配置护栏。
///
/// 终审发现的发布阻断项都不在 Dart 代码里。这里用普通的 `test()` 直接读配置文件，
/// 把"应该是什么"写死，并对仍已知未修复的失败项标成 `skip`——缺陷留在测试里
/// 可追踪，修好后删掉那几行 skip 即成为验证。
///
/// 注意：这些断言一律写成**期望状态**，绝不反过来断言当前的坏行为，
/// 否则等于把缺陷焊死。
///
/// 所有断言都先剥掉 `<!-- ... -->` 注释再检查。这两个配置文件注释写得很多，
/// 而"把字符串留在注释里、真正属性却删掉"是最容易被 contains 放过的形状——
/// 删掉 INTERNET 却留下一段解释它为什么存在的注释，测试照样是绿的。
String stripXmlComments(String xml) =>
    xml.replaceAll(RegExp(r'<!--[\s\S]*?-->'), '');

/// 允许走明文的主机全集。少一个，本地联调直接不通；多一个，等于把服药数据
/// 的明文通道交给了不该有的目标。
const Set<String> devCleartextHosts = {'10.0.2.2', 'localhost', '127.0.0.1'};

/// 收集**所有** `<domain-config cleartextTrafficPermitted="true">` 块里的域名。
///
/// 早期版本这里用的是 `firstMatch`，也就是只看**第一个**明文豁免块。实测过：
/// 再往配置文件里加一个明文块（哪怕放的是 `evil.example.com`），整套测试照样
/// 全绿。而"再加一个块来放生产域名"恰恰是最自然的升级路径——等于给明文留了
/// 一扇后门，护栏却还是绿的。
///
/// 所以这里必须把所有明文块的域名**并起来**再看：任何一个块里多出预期之外的
/// 主机，整条断言就该红。
Set<String> cleartextExemptHosts(String config) {
  final hosts = <String>{};
  for (final block in RegExp(
    r'<domain-config\b[^>]*cleartextTrafficPermitted="true"[^>]*>'
    r'([\s\S]*?)</domain-config>',
  ).allMatches(config)) {
    hosts.addAll(
      RegExp(r'<domain\b[^>]*>([^<]*)</domain>')
          .allMatches(block.group(1)!)
          .map((m) => m.group(1)!.trim()),
    );
  }
  return hosts;
}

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
    test('main manifest 必须声明 INTERNET 权限', () {
      // 剥注释后再找，避免"注释里还留着权限名字"冒充已声明。
      expect(
        stripXmlComments(manifest.readAsStringSync()),
        matches(RegExp(r'^\s*<uses-permission\b.*INTERNET', multiLine: true)),
        reason:
            'main/AndroidManifest.xml 没有真正声明 INTERNET 权限。'
            'src/debug/ 与 src/profile/ 各自声明了，但 release 构建只合并 main，'
            '所以 `flutter build apk --release` 产出的 APK 根本没有网络权限——'
            '这比明文 HTTP 被拦截更早一步失败。',
      );
    });

    test('明文 HTTP 默认拒绝，且只在开发期回环地址上豁免', () {
      expect(
        networkSecurityConfig.existsSync(),
        isTrue,
        reason:
            '缺少 android/app/src/main/res/xml/network_security_config.xml。'
            '没有它时 Android 9+ 会全局拒绝明文，'
            '而 ApiConfig.baseUrl 现在就是 http://10.0.2.2:8000。',
      );

      final config = stripXmlComments(networkSecurityConfig.readAsStringSync());

      expect(
        config,
        contains('<base-config cleartextTrafficPermitted="false"'),
        reason:
            '网络安全配置里没有默认拒绝明文的 base-config。'
            '这服药 App 的数据不该走明文，base-config 是兜底闸门；'
            '一旦被删掉或改成 true，就等于给全站开了明文。',
      );

      // 豁免必须是"一个非空的、显式允许明文的 domain-config"。
      // 只断言 base-config 是不够的：把 domain-config 整块删掉，本地联调全断，
      // 而没有任何断言会响。
      expect(
        RegExp(
          r'<domain-config\b[^>]*cleartextTrafficPermitted="true"',
        ).allMatches(config),
        isNotEmpty,
        reason:
            '没有找到 <domain-config cleartextTrafficPermitted="true"> 块。'
            '开发期后端是明文 http（见 ApiConfig.baseUrl），'
            '缺了豁免块 Android 9+ 会拒绝所有请求，本地根本连不上。',
      );

      // 注意是**所有**明文块的并集，不是第一个块——见 cleartextExemptHosts
      // 的注释：多一个明文块就多一扇后门，只看第一个块等于没看。
      final domains = cleartextExemptHosts(config);

      expect(
        domains.isNotEmpty,
        isTrue,
        reason: '明文豁免块是空的，等于没有豁免任何主机。',
      );

      // 关键的一条：豁免名单必须恰好是三个开发期回环地址。
      // 往里加任何东西（哪怕"只是临时加一个内网 IP"）都会在这里变红，
      // 这正是这服药 App 最不能悄悄发生的事。
      // 注意这条覆盖的是**所有**明文块的并集：新加一个明文块来放生产域名，
      // 同样会在这里变红——这正是它该有的行为。
      expect(
        domains.difference(devCleartextHosts),
        isEmpty,
        reason:
            '明文豁免名单里出现了预期之外的主机：'
            '${domains.difference(devCleartextHosts).toList()}。'
            '服药 App 的数据不该走明文，往这个块里加主机等于把明文通道'
            '永久留在 release 包里。'
            '生产域名请走 HTTPS（加进 base-config 或证书固定），'
            '不要加进 cleartext 块；'
            '确实需要某个主机走明文时，请连同理由一起改这条测试。',
      );

      expect(
        domains,
        containsAll(devCleartextHosts),
        reason:
            '豁免名单缺少 ${devCleartextHosts.difference(domains).toList()}。'
            '这些是开发期后端在用的回环地址，少了会直接联调不通。',
      );

      // includeSubdomains="true" 会把一个主机的整个子树（example.com 及其
      // 所有子域）一起放进明文通道，实质上就是"偷偷变成全局放行"。
      expect(
        config,
        isNot(contains('includeSubdomains="true"')),
        reason:
            '网络安全配置里出现了 includeSubdomains="true"。'
            '它会让一个主机的整棵子树都走明文，'
            '等价于把 scoped 豁免悄悄变成放行一大片主机。',
      );

      // 全局开关会随 release 包一起发布，绕过上面所有 scoped 限制。
      expect(
        stripXmlComments(manifest.readAsStringSync()),
        isNot(contains('usesCleartextTraffic')),
        reason:
            'main/AndroidManifest.xml 出现了 android:usesCleartextTraffic。'
            '那是全局明文开关，会随 release 包发布、覆盖 scoped 策略；'
            '明文控制必须只经由 network_security_config.xml。',
      );

      expect(
        stripXmlComments(manifest.readAsStringSync()),
        matches(
          RegExp(
            r'android:networkSecurityConfig\s*=\s*'
            r'"@xml/network_security_config"',
          ),
        ),
        reason:
            'main/AndroidManifest.xml 的 <application> 没有真正引用 '
            'android:networkSecurityConfig="...network_security_config"，'
            '配置文件写了也不会生效。',
      );
    });

    // 这一条不读真实配置文件，只喂一段**合成**的 XML。
    //
    // 它钉的是 cleartextExemptHosts 自己的行为：只认第一个明文块是不够的——
    // "再加一个块来放生产域名"是最自然的升级路径，等于给明文留了后门而
    // 护栏还是绿的。这里用合成字符串验证，不去动真正的 manifest。
    test('第二个明文块里的主机也会被抓出来', () {
      const synthetic = '''
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">10.0.2.2</domain>
    </domain-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">not-in-allowlist.example</domain>
    </domain-config>
</network-security-config>
''';
      final hosts = cleartextExemptHosts(stripXmlComments(synthetic));
      expect(hosts, contains('not-in-allowlist.example'),
          reason: '只认第一个明文块就等于给明文留了后门');
      expect(hosts.difference(devCleartextHosts), isNotEmpty,
          reason: '第二个块里的主机必须让"豁免名单恰好是三个开发地址"这条断言变红');
    });

    test('ApiConfig.baseUrl 的主机必须在明文豁免名单里', () {
      final config = stripXmlComments(networkSecurityConfig.readAsStringSync());
      final exempt = cleartextExemptHosts(config);

      final host = Uri.parse(ApiConfig.baseUrl).host;

      expect(
        exempt,
        contains(host),
        reason:
            'ApiConfig.baseUrl 现在指向 $host，但它不在 '
            'network_security_config.xml 的明文豁免名单里'
            '（当前只有 ${devCleartextHosts.toList()}），'
            'Android 9+ 会以 cleartext 流量被拒。'
            '如果 $host 是宿主局域网 IP，说明它现在**并没有**被豁免：'
            '真机 Wi-Fi 直连内网 IP 是走不通的。'
            '请改用 `adb reverse tcp:8000 tcp:8000` 配合 127.0.0.1，'
            '或把该主机显式加进豁免块并在此处更新 devCleartextHosts。',
      );
    });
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