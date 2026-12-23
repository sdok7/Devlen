package dev.devlen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Typography

private val MutedText = Color(0xFF9A9A9A)
private val Accent = Color(0xFFB8FF5C)
private val MainText = Color(0xFFEDEDED)
private val Canvas = Color(0xFF000000)
private val RaisedSurface = Color(0xFF111111)
private val ButtonShape: Shape = RoundedCornerShape(8.dp)
private val DefaultTypography = Typography()
private val DevlenTypography = DefaultTypography.copy(
    bodySmall = DefaultTypography.bodySmall.copy(color = MutedText),
    labelSmall = DefaultTypography.labelSmall.copy(color = MutedText),
)

internal val DevlenColorScheme = androidx.compose.material3.darkColorScheme(
    primary = Accent,
    onPrimary = Canvas,
    primaryContainer = Color(0xFF294016),
    onPrimaryContainer = Color(0xFFD8FFAC),
    inversePrimary = Color(0xFF486A24),
    secondary = Color(0xFFB8FF5C),
    onSecondary = Canvas,
    secondaryContainer = Color(0xFF2A2A2A),
    onSecondaryContainer = MainText,
    tertiary = Color(0xFFC8C8C8),
    onTertiary = Canvas,
    tertiaryContainer = Color(0xFF333333),
    onTertiaryContainer = MainText,
    background = Canvas,
    onBackground = MainText,
    surface = RaisedSurface,
    onSurface = MainText,
    surfaceVariant = Color(0xFF222222),
    onSurfaceVariant = MutedText,
    surfaceTint = Accent,
    inverseSurface = MainText,
    inverseOnSurface = Canvas,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFF444444),
    scrim = Canvas,
    surfaceDim = Canvas,
    surfaceContainer = Color(0xFF191919),
    surfaceContainerHigh = Color(0xFF222222),
    surfaceContainerHighest = Color(0xFF2B2B2B),
    surfaceContainerLow = Color(0xFF151515),
    surfaceContainerLowest = Color(0xFF080808),
)

@Composable
internal fun DevlenButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = Modifier.height(52.dp).then(modifier).fillMaxWidth(),
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = Color(0xFF3A3A3A),
            disabledContentColor = MainText,
        ),
        content = content,
    )
}

@Composable
internal fun DevlenTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.height(52.dp).then(modifier).fillMaxWidth(),
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MainText,
            disabledContentColor = MutedText,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        content = content,
    )
}

@Composable
internal fun DevlenOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.height(52.dp).then(modifier).fillMaxWidth(),
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MainText,
            disabledContentColor = MutedText,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        content = content,
    )
}

@Composable
internal fun DevlenTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DevlenColorScheme, typography = DevlenTypography) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            color = DevlenColorScheme.background,
            contentColor = DevlenColorScheme.onBackground,
            content = content,
        )
    }
}
