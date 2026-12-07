package dev.dioxus.main

/** 通知监听与 Rust 命令队列之间的同进程 JNI 桥，避免两个进程直接并发写 command_queue.json。 */
object NotificationMemoryBridge {
    init {
        System.loadLibrary("pronto_ui")
    }

    external fun enqueue(payload: String): Boolean
}
