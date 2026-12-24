package com.taocrypt.micmask

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val atomicLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
private val sweptDirs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

/**
 * 原子写：先写同目录固定名「目标名.part」，写完改名覆盖目标。同一目标在进程内串行。
 */
internal fun writeAtomic(target: File, write: (File) -> Unit) {
    val path = target.absoluteFile.toPath()
    Files.createDirectories(path.parent)
    sweepAtomicLeftovers(path.parent.toFile())
    synchronized(atomicLocks.computeIfAbsent(path.toString()) { Any() }) {
        val tmp = path.resolveSibling(path.fileName.toString() + ".part")
        Files.deleteIfExists(tmp)
        Files.createFile(tmp)
        try {
            write(tmp.toFile())
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(tmp) }
    }
}

/**
 * 清掉残留的 profile-*.tmp，每个目录每进程只扫一次；只删 10 分钟以前的。返回删掉的个数。
 */
internal fun sweepAtomicLeftovers(dir: File): Int {
    if (!sweptDirs.add(dir.absolutePath)) return 0
    val old = System.currentTimeMillis() - 10 * 60_000L
    var n = 0
    for (d in listOf(dir, File(dir, ".ortcache"))) d.listFiles()?.forEach { f ->
        if (f.isFile && f.name.startsWith("profile-") && f.name.endsWith(".tmp") && f.lastModified() < old && f.delete()) n++
    }
    if (n > 0) runCatching { L.i("清理原子写遗留临时文件 $n 个（${dir.name}）") }
    return n
}
