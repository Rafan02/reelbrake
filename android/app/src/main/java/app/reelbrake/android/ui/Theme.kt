package app.reelbrake.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object ReelBrakeColors {
    val BgCanvas = Color(0xFF0D110F)
    val BgCard = Color(0xFF141A17)
    val BgPanel = Color(0xFF19201C)
    val BorderSubtle = Color(0x16FFFFFF)
    val BorderStrong = Color(0x2AFFFFFF)
    val TextPrimary = Color(0xFFF3EFE6)
    val TextSoft = Color(0xFFC7CFC9)
    val TextMuted = Color(0xFF8C9690)
    val DarkInk = Color(0xFF0E1D15)
    val Sage = Color(0xFF7ECEA0)
    val SageDim = Color(0x247ECEA0)
    val Amber = Color(0xFFF2B362)
    val AmberDim = Color(0x26F2B362)
    val Coral = Color(0xFFE47D65)
    val CoralDim = Color(0x29E47D65)
    val InfoBlue = Color(0xFF7AA7D9)
}

private val ReelBrakeDarkScheme = darkColorScheme(
    primary = ReelBrakeColors.Sage,
    onPrimary = ReelBrakeColors.DarkInk,
    secondary = ReelBrakeColors.Amber,
    onSecondary = ReelBrakeColors.DarkInk,
    error = ReelBrakeColors.Coral,
    background = ReelBrakeColors.BgCanvas,
    onBackground = ReelBrakeColors.TextPrimary,
    surface = ReelBrakeColors.BgCard,
    onSurface = ReelBrakeColors.TextPrimary,
    surfaceVariant = ReelBrakeColors.BgPanel,
    onSurfaceVariant = ReelBrakeColors.TextSoft,
    outline = ReelBrakeColors.BorderStrong
)

@Composable
fun ReelBrakeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ReelBrakeDarkScheme,
        content = content
    )
}

@Composable
fun CalmCard(
    modifier: Modifier = Modifier,
    borderColor: Color = ReelBrakeColors.BorderSubtle,
    containerColor: Color = ReelBrakeColors.BgCard,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            content = content
        )
    }
}

@Composable
fun SectionEyebrow(text: String) {
    Text(
        text = text.uppercase(),
        color = ReelBrakeColors.TextMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.1.sp
    )
}

@Composable
fun StagePill(
    label: String,
    accent: Color,
    bg: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(bg, RoundedCornerShape(999.dp))
            .border(1.dp, accent.copy(alpha = 0.38f), RoundedCornerShape(999.dp))
            .padding(horizontal = 11.dp, vertical = 5.dp)
    ) {
        Text(
            text = label.uppercase(),
            color = accent,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp
        )
    }
}
