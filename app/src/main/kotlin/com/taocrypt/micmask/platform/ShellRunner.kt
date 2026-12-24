package com.taocrypt.micmask.platform

/**
 * 平台 shell 能力端口（依赖倒置）：
 * 日志抓取等基础设施只依赖本接口，不直接依赖 inject.MicInjector；
 * 具体实现由上层注入服务提供（MicInjector.shellRunner）。
 */
interface ShellRunner {
    /** Shell 能力是否可用（Shizuku 在跑 / Root 已授权 / 系统权限模式） */
    fun available(): Boolean
    /** 执行一条 shell 命令并返回合并输出；失败返回以 ERR 开头的字符串 */
    fun exec(cmd: String): String
}
