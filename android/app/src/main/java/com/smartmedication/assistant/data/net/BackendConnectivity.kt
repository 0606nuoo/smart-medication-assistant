package com.smartmedication.assistant.data.net

/**
 * 「能不能连上后端」。
 *
 * 这个判断只有一个用途：**拍照核对那条路现在走不走得通**。
 *
 * ⚠️ **判据只有这一条**：后端连不上 = 拍照核对走不通 = 直接确认（记成「未核对」）。
 *
 * 以前还兼着一条「系统有没有网络」，那条判据**问错了对象**：
 * 走 `adb reverse` 隧道时（模拟器 / 真机联调的常态），
 * **系统可以一个网络都没有**（`dumpsys connectivity` → `Active default network: none`，
 * 网卡只有回环），而 App 通过设备侧回环**照样连得上服务器**——
 * 同步正常、记录照常上传。那时候点「已服用」会被说成「无网络」，
 * 并且**跳过拍照核对**（这一顿被记成 `verified = false`，
 * 防误服那道闸白没了）。
 *
 * 抽成接口是为了 JVM 单测能换掉真的 socket——
 * 真实现要 Context 与网络，单测里起不来。
 */
interface BackendConnectivity {
    /** 现在连得上后端吗？ */
    suspend fun canReach(): Boolean
}
