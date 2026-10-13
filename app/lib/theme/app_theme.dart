import 'package:flutter/material.dart';

class AppTheme {
  static const Color seedColor = Color(0xFF006A6A);

  /// 老年友好:全局字号统一放大倍数,light/dark 必须一致。
  static const double fontSizeScale = 1.5;

  static ThemeData light() {
    final base = ColorScheme.fromSeed(
      seedColor: seedColor,
      brightness: Brightness.light,
    );
    return _build(base);
  }

  static ThemeData dark() {
    final base = ColorScheme.fromSeed(
      seedColor: seedColor,
      brightness: Brightness.dark,
    );
    return _build(base);
  }

  static ThemeData _build(ColorScheme scheme) {
    final typography = Typography.material2021(colorScheme: scheme);
    // Typography 的 black/white 只带颜色、不带 fontSize,直接对它 apply(fontSizeFactor)
    // 会触发 TextStyle.apply 的断言;字号在 englishLike/dense/tall 三套几何主题上,
    // 三套都要缩放——中文的 MaterialLocalizations.scriptCategory 是 dense,只缩
    // englishLike 的话中文界面拿到的仍是未放大的字号。
    // 不要把缩放后的几何再写回 ThemeData.textTheme:M3 几何样式是 inherit: false,
    // 经 TextStyle.merge 的 `if (!other.inherit) return other;` 短路会整体顶掉
    // typography.black/white 带来的文字颜色,正文变成白字白底。颜色必须留在
    // typography 里,让它随 localize 的逐字段 merge 填进 textTheme。
    final scaled = typography.copyWith(
      englishLike: typography.englishLike.apply(fontSizeFactor: fontSizeScale),
      dense: typography.dense.apply(fontSizeFactor: fontSizeScale),
      tall: typography.tall.apply(fontSizeFactor: fontSizeScale),
    );
    // 按钮标签的字号必须显式给,不能靠继承。spec §5.2 当初写死 18 是为了压过
    // 按钮主题对 textTheme.labelLarge 的覆盖;那个理由今天依然成立 ——
    // ThemeData.textTheme 是从 typography.black/white 派生的,而那两套只带颜色、
    // fontSize 为 null,所以按钮标签直接继承会掉回未缩放的 14(实测)。
    // 与其写死数字,从已经缩放好的几何上取 labelLarge,保证按钮与正文同字号,
    // 以后调 fontSizeScale 不会漏掉按钮。
    final buttonLabelSize = scaled.dense.labelLarge?.fontSize ??
        scaled.englishLike.labelLarge?.fontSize ??
        14 * fontSizeScale;
    final buttonLabel = TextStyle(
      fontSize: buttonLabelSize,
      fontWeight: FontWeight.w600,
    );
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      typography: scaled,
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          minimumSize: const Size(64, 64),
          padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
          textStyle: buttonLabel,
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          minimumSize: const Size(64, 64),
          textStyle: buttonLabel,
        ),
      ),
      // TextButton 的 Material 默认 minimumSize 是 Size(64, 40) + tap target,
      // 实测 verify_image_page 的「返回」只有 42.2×30.0 —— 低于 Material 自己的
      // 48 下限,更是远低于本项目对老年用户的 64×64 承诺。
      textButtonTheme: TextButtonThemeData(
        style: TextButton.styleFrom(
          minimumSize: const Size(64, 64),
        ),
      ),
    );
  }
}
