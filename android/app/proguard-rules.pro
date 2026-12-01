# R8 保留规则。
#
# 原则：**只补 R8 真的报警的**，不整包 keep。
#
# 已经有官方 consumer rules 的（不用在这里重复）：
# - kotlinx.serialization（`META-INF/proguard/kotlinx-serialization-common.pro`）
# - Compose / androidx
# - OkHttp
#
# 本项目**没有反射调用**（`::class.java` 都是编译期常量），
# 所以这里只需要两条「保险」：
#
# ⚠️ **改这个文件之前先想清楚**：整包 keep 会把包体积优化全抵消掉
#（`material-icons-extended` 一个依赖就 35MB AAR、11105 个类，
#  R8 裁掉没用的是包体积的大头）。

# 序列化：kotlinx.serialization 生成的 serializer 靠静态字段自引用，
# 官方 consumer rules 已经覆盖；这里再兜一层，防止 consumer rules 被裁掉。
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

# 日志与崩溃栈里的类名/方法名要保留，否则 logcat 里全是 a.a.a。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Kotlin 的元数据（协程调试、反射式序列化都靠它）。
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
