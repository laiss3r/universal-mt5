package com.universalmt5.app.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.universalmt5.app.data.remote.api.ApiException
import com.universalmt5.app.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A one-shot user-facing message (success or error). */
data class UiMessage(val text: String, val isError: Boolean = true)

/** Minimal factory so screens can build a ViewModel without a DI framework. */
inline fun <reified VM : ViewModel> containerFactory(container: AppContainer, crossinline create: (AppContainer) -> VM): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = create(container) as T
    }

/** Base ViewModel with a message channel and a safe-run helper that maps exceptions to messages. */
open class BaseViewModel : ViewModel() {
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    fun emitMessage(text: String, isError: Boolean = true) {
        _message.value = UiMessage(text, isError)
    }

    fun clearMessage() {
        _message.value = null
    }

    /** Launch a block, converting any [ApiException] into a user-facing message. Returns true on success. */
    protected fun safeRun(onSuccess: (() -> Unit)? = null, block: suspend CoroutineScope.() -> Unit) {
        viewModelScope.launch {
            try {
                block()
                onSuccess?.invoke()
            } catch (e: ApiException) {
                _message.value = UiMessage(e.message ?: "Request failed")
            } catch (e: Exception) {
                _message.value = UiMessage(e.message ?: "Unexpected error")
            }
        }
    }
}
