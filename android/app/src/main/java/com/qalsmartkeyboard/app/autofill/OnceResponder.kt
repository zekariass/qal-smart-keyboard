package com.qalsmartkeyboard.app.autofill

import kotlinx.coroutines.CoroutineExceptionHandler
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Answers a framework callback exactly once and never lets the answer itself throw (R2-09). `FillCallback.onSuccess`
 * rethrows a RemoteException (for example TransactionTooLargeException) as a RuntimeException, and a second answer
 * throws IllegalStateException. Both used to escape on a Default thread and kill the process, which the keyboard shares.
 */
internal class OnceResponder<T>(private val deliver: (T) -> Unit) {
    private val answered = AtomicBoolean(false)

    /** True when this call delivered the answer; false when one was already given or delivering it failed. */
    fun send(value: T): Boolean {
        if (!answered.compareAndSet(false, true)) return false
        return try {
            deliver(value)
            true
        } catch (e: RuntimeException) {
            false
        }
    }

    val isAnswered: Boolean get() = answered.get()
}

/**
 * The services' last line of defence: an exception that escapes a coroutine is swallowed instead of killing the shared
 * process. Nothing is logged, because the exception could carry a field value or a host.
 */
internal val SilentExceptionHandler = CoroutineExceptionHandler { _, _ -> }
