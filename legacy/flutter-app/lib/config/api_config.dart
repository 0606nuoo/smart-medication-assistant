class ApiConfig {
  /// Android 模拟器访问宿主 127.0.0.1 的特殊地址。
  ///
  /// 真机调试请用 `adb reverse tcp:8000 tcp:8000` 把宿主端口转进设备，
  /// 然后把地址换成 `http://127.0.0.1:8000`。
  /// 直接改成宿主局域网 IP（如 192.168.1.5）**走不通**：那个地址不在
  /// `android/app/src/main/res/xml/network_security_config.xml` 的明文豁免
  /// 名单里，Android 9+ 会拒绝该明文请求。
  static const String baseUrl = 'http://10.0.2.2:8000';
}