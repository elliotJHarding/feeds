package com.harding.feeds.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harding.feeds.di.AppContainer
import com.harding.feeds.domain.NightWindow
import java.time.LocalTime
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Bedtime and wake time for the baby. Each change saves at once, because the window is shared
 * family data: the server holds it, and the other parent's phone picks it up on its next sync.
 */
class NightWindowViewModel(private val container: AppContainer) : ViewModel() {

    private val baby = container.babyRepository.babies().map { it.firstOrNull() }

    val window = baby.map(NightWindow::of)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NightWindow.Default)

    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun setBedtime(time: LocalTime) = save { it.copy(bedtime = time) }

    fun setWake(time: LocalTime) = save { it.copy(wake = time) }

    private fun save(change: (NightWindow) -> NightWindow) {
        viewModelScope.launch {
            saving = true
            error = null
            runCatching {
                val current = checkNotNull(baby.first()) { "No baby to save to" }
                container.babyRepository.setNightWindow(current, change(window.value))
            }.onFailure { error = "Not saved. Check the connection and try again." }
            saving = false
        }
    }
}
