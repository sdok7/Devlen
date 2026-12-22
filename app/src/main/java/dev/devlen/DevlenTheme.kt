package dev.devlen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val DevlenColorScheme = androidx.compose.material3.darkColorScheme(
    primary = Color(0xFFB9A9FF),
    onPrimary = Color(0xFF24164F),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    background = Color(0xFF0E0E11),
    onBackground = Color(0xFFF4F0F7),
    surface = Color(0xFF151519),
    onSurface = Color(0xFFF4F0F7),
    surfaceVariant = Color(0xFF303036),
    onSurfaceVariant = Color(0xFFD0CCD6),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

@Composable
internal fun DevlenButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = Color(0xFF45454D),
            disabledContentColor = Color(0xFFFFFFFF),
        ),
        content = content,
    )
}

@Composable
internal fun DevlenTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            disabledContentColor = Color(0xFFC9C5CE),
        ),
        content = content,
    )
}

@Composable
internal fun DevlenOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(
            disabledContentColor = Color(0xFFD0CCD6),
        ),
        border = BorderStroke(1.dp, Color(0xFF777780)),
        content = content,
    )
}

@Composable
internal fun DevlenTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DevlenColorScheme, content = content)
}
