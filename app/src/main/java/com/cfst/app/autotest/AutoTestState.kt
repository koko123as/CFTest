package com.cfst.app.autotest

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 进程内共享状态：保证手动测速与定时测速不会同时运行
 */
object AutoTestState {
    private val testGate = AtomicBoolean(false)

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _historyVersion = MutableStateFlow(0L)
    val historyVersion: StateFlow<Long> = _historyVersion.asStateFlow()

    fun tryAcquire(): Boolean = testGate.compareAndSet(false, true)

    fun release() {
        testGate.set(false)
    }

    fun setRunning(running: Boolean) {
        _running.value = running
    }

    fun notifyHistoryChanged() {
        _historyVersion.value = _historyVersion.value + 1
    }
}
