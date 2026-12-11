package com.example.service

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ServiceBusEvent {
    data class WakeWordTriggered(val trailingCommand: String?, val fromBackgroundService: Boolean) : ServiceBusEvent
    data class CommandCapturedInService(val command: String) : ServiceBusEvent
    data object StoppedFromNotification : ServiceBusEvent
    data class ServiceError(val message: String) : ServiceBusEvent
}

object BixbyServiceBus {
    private val _isBackgroundServiceRunning = MutableStateFlow(false)
    val isBackgroundServiceRunning: StateFlow<Boolean> = _isBackgroundServiceRunning.asStateFlow()

    private val _isUiInForeground = MutableStateFlow(false)
    val isUiInForeground: StateFlow<Boolean> = _isUiInForeground.asStateFlow()

    private val _events = MutableSharedFlow<ServiceBusEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ServiceBusEvent> = _events.asSharedFlow()

    fun setBackgroundServiceRunning(running: Boolean) {
        _isBackgroundServiceRunning.value = running
    }

    fun setUiInForeground(foreground: Boolean) {
        _isUiInForeground.value = foreground
    }

    fun emit(event: ServiceBusEvent) {
        _events.tryEmit(event)
    }
}
