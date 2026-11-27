package com.smartmedication.assistant.data.local

/**
 * 同步引擎要的本地库能力。
 *
 * **为什么抽接口**：[LocalStore] 依赖 DataStore 与 Context，JVM 单测里起不来。
 * 而同步引擎是**唯一**需要在单测里跑起来的编排层——「先推计划、再推记录」、
 * 「一项失败不拖死整轮」「写回是增量的」这三条规矩全靠它，
 * 钉不住就等于没有。抽成接口后，测试用一份内存实现就能把整轮同步跑完。
 *
 * **只有两个方法**：读一份快照、读-改-写一次。多一个都不加——
 * 接口是给「谁需要被替换」用的，不是给「所有能抽的都抽一遍」用的。
 */
interface LocalDbGateway {

    /** 读一份快照。 */
    suspend fun snapshot(): LocalDb

    /**
     * 读-改-写一次完成，**返回改完之后的那份库**。
     *
     * `block` 在写锁内执行，所以「读出来 → 改 → 写回去」不会
     * 丢掉并发的另一笔修改。所有本地改动都走这里，不要自己 `edit`。
     */
    suspend fun mutate(block: (LocalDb) -> LocalDb): LocalDb
}
