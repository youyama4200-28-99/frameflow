package jp.local.smbvideo.presentation.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PlayerPanelUiState(
    val overflowMenuVisible: Boolean = false,
    val windowExpanded: Boolean = false,
    val dragOffsetX: Float = 0f,
    val dragOffsetY: Float = 0f,
)

sealed interface PlayerPanelIntent {
    data object ToggleOverflowMenu : PlayerPanelIntent
    data object DismissOverflowMenu : PlayerPanelIntent
    data object ToggleWindowExpanded : PlayerPanelIntent
    data object Collapse : PlayerPanelIntent
    data class DragBy(val x: Float, val y: Float) : PlayerPanelIntent
    data class MoveTo(val x: Float, val y: Float) : PlayerPanelIntent
}

/**
 * Presentation state for the floating player chrome.
 *
 * Playback and library services stay outside this class; the composable sends
 * intents here and renders [state]. This keeps menu behavior testable and lets
 * the player UI evolve without coupling it to SMB or database code.
 */
class PlayerPanelViewModel {
    private val _state = MutableStateFlow(PlayerPanelUiState())
    val state: StateFlow<PlayerPanelUiState> = _state.asStateFlow()

    fun dispatch(intent: PlayerPanelIntent) {
        when (intent) {
            PlayerPanelIntent.ToggleOverflowMenu -> _state.update {
                it.copy(overflowMenuVisible = !it.overflowMenuVisible)
            }
            PlayerPanelIntent.DismissOverflowMenu -> _state.update {
                it.copy(overflowMenuVisible = false)
            }
            PlayerPanelIntent.ToggleWindowExpanded -> _state.update {
                it.copy(windowExpanded = !it.windowExpanded, overflowMenuVisible = false)
            }
            PlayerPanelIntent.Collapse -> _state.update {
                it.copy(windowExpanded = false, overflowMenuVisible = false)
            }
            is PlayerPanelIntent.MoveTo -> _state.update {
                it.copy(dragOffsetX = intent.x, dragOffsetY = intent.y)
            }
            is PlayerPanelIntent.DragBy -> _state.update {
                it.copy(
                    dragOffsetX = it.dragOffsetX + intent.x,
                    dragOffsetY = it.dragOffsetY + intent.y,
                )
            }
        }
    }
}
