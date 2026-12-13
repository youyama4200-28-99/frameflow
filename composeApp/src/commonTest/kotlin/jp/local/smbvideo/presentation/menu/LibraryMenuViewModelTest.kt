package jp.local.smbvideo.presentation.menu

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryMenuViewModelTest {
    @Test
    fun sectionsExpandIndependently() {
        val viewModel = LibraryMenuViewModel()

        assertTrue(LibraryMenuSection.VIEW in viewModel.state.value.expandedSections)
        assertFalse(LibraryMenuSection.GENRES in viewModel.state.value.expandedSections)

        viewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.GENRES))
        assertTrue(LibraryMenuSection.GENRES in viewModel.state.value.expandedSections)
        assertTrue(LibraryMenuSection.VIEW in viewModel.state.value.expandedSections)

        viewModel.dispatch(LibraryMenuIntent.ToggleSection(LibraryMenuSection.VIEW))
        assertFalse(LibraryMenuSection.VIEW in viewModel.state.value.expandedSections)
    }
}
