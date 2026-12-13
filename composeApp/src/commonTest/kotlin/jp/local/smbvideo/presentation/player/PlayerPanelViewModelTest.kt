package jp.local.smbvideo.presentation.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerPanelViewModelTest {
    @Test
    fun overflowMenuFollowsIntents() {
        val viewModel = PlayerPanelViewModel()

        assertFalse(viewModel.state.value.overflowMenuVisible)
        viewModel.dispatch(PlayerPanelIntent.ToggleOverflowMenu)
        assertTrue(viewModel.state.value.overflowMenuVisible)
        viewModel.dispatch(PlayerPanelIntent.DismissOverflowMenu)
        assertFalse(viewModel.state.value.overflowMenuVisible)
    }

    @Test
    fun windowExpansionAndDragFollowIntents() {
        val viewModel = PlayerPanelViewModel()

        viewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
        assertTrue(viewModel.state.value.windowExpanded)
        viewModel.dispatch(PlayerPanelIntent.DragBy(24f, -18f))
        viewModel.dispatch(PlayerPanelIntent.DragBy(-4f, 8f))

        assertEquals(20f, viewModel.state.value.dragOffsetX)
        assertEquals(-10f, viewModel.state.value.dragOffsetY)
        viewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
        assertFalse(viewModel.state.value.windowExpanded)
    }

    @Test
    fun collapseIsIdempotentAndPreservesFloatingPosition() {
        val viewModel = PlayerPanelViewModel()
        viewModel.dispatch(PlayerPanelIntent.DragBy(-120f, -80f))
        viewModel.dispatch(PlayerPanelIntent.ToggleWindowExpanded)
        viewModel.dispatch(PlayerPanelIntent.ToggleOverflowMenu)
        repeat(2) { viewModel.dispatch(PlayerPanelIntent.Collapse) }

        assertFalse(viewModel.state.value.windowExpanded)
        assertFalse(viewModel.state.value.overflowMenuVisible)
        assertEquals(-120f, viewModel.state.value.dragOffsetX)
        assertEquals(-80f, viewModel.state.value.dragOffsetY)
    }
}
