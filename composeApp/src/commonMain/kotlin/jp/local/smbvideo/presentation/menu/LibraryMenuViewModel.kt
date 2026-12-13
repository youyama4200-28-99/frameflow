package jp.local.smbvideo.presentation.menu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LibraryMenuSection {
    VIEW,
    PLAYLISTS,
    GENRES,
    PLAYBACK,
    PLAYER,
    SOURCES,
    MANAGEMENT,
}

data class LibraryMenuUiState(
    val expandedSections: Set<LibraryMenuSection> = setOf(LibraryMenuSection.VIEW),
)

sealed interface LibraryMenuIntent {
    data class ToggleSection(val section: LibraryMenuSection) : LibraryMenuIntent
}

class LibraryMenuViewModel {
    private val _state = MutableStateFlow(LibraryMenuUiState())
    val state: StateFlow<LibraryMenuUiState> = _state.asStateFlow()

    fun dispatch(intent: LibraryMenuIntent) {
        when (intent) {
            is LibraryMenuIntent.ToggleSection -> _state.update { state ->
                val expanded = state.expandedSections.toMutableSet()
                if (!expanded.add(intent.section)) expanded.remove(intent.section)
                state.copy(expandedSections = expanded)
            }
        }
    }
}
