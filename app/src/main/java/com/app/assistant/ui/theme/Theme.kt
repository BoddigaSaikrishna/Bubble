package com.app.assistant.ui.theme

import androidx.compose.runtime.Composable
import com.app.assistant.presentation.theme.BubblyTheme

/**
 * Legacy theme wrapper delegated to [BubblyTheme] for visual consistency across previews and existing views.
 */
@Composable
fun AssistantTheme(
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    BubblyTheme(content = content)
}
