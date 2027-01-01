package com.habit.app.data.alarm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coalesces rapid consecutive alarm-sync requests into a single background pass after a short
 * debounce window without ever dropping a `materializeRecurring = true` request or the final
 * alarm state.
 */
class AlarmSyncCoalescer(
    scope: CoroutineScope,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    private val onSync: suspend (materializeRecurring: Boolean) -> Unit
) {
    private val pendingMaterializeRecurring = AtomicBoolean(false)
    private val requests = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    init {
        @OptIn(FlowPreview::class)
        scope.launch {
            requests
                .debounce(debounceMillis)
                .collect {
                    val shouldMaterialize = pendingMaterializeRecurring.getAndSet(false)
                    try {
                        onSync(shouldMaterialize)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep collector alive across transient sync failures.
                    }
                }
        }
    }

    fun requestSync(materializeRecurring: Boolean = false) {
        if (materializeRecurring) {
            pendingMaterializeRecurring.set(true)
        }
        requests.tryEmit(Unit)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 150L
    }
}
