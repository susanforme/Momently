package app.momently

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.momently.media.ServerKind

/** Decorative provider marks on Stitch's 24-unit grid. The adjacent text names the source. */
internal enum class SourceMark {
    Emby, Jellyfin, Database, Steam, Tmdb, MusicBrainz, Public, Igdb, SteamGridDb
}

internal val ServerKind.mark get() = when (this) {
    ServerKind.EMBY -> SourceMark.Emby
    ServerKind.JELLYFIN -> SourceMark.Jellyfin
}

@Composable
internal fun SourceBadge(mark: SourceMark, compact: Boolean) {
    Box(Modifier.size(if (compact) 32.dp else 36.dp)
        .background(MaterialTheme.colorScheme.surfaceContainerLow, PanelShape), contentAlignment = Alignment.Center) {
        SourceIcon(mark, if (!compact) 20.dp else if (mark == SourceMark.Public) 18.dp else 16.dp)
    }
}

@Composable
internal fun SourceIcon(mark: SourceMark, dimension: Dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val paths = remember(mark) {
        when (mark) {
            SourceMark.Emby -> listOf(
                "M12 2L20.66 7V17L12 22L3.34 17V7L12 2Z",
                "M9.5 8.2L16.5 12L9.5 15.8V8.2Z",
            )
            SourceMark.Jellyfin -> listOf(
                "M12 2.5C9.2 2.5 3.5 14.2 4.8 17.5C6.1 20.8 17.9 20.8 19.2 17.5C20.5 14.2 14.8 2.5 12 2.5Z",
                "M12 8.8C10.6 8.8 7.9 14.3 8.6 15.9C9.3 17.5 14.7 17.5 15.4 15.9C16.1 14.3 13.4 8.8 12 8.8Z",
                "M12 11.8C11.4 11.8 10.2 14.2 10.5 14.9C10.8 15.6 13.2 15.6 13.5 14.9C13.8 14.2 12.6 11.8 12 11.8Z",
            )
            SourceMark.Database -> listOf(
                "M4 6C4 2 20 2 20 6C20 10 4 10 4 6V18C4 22 20 22 20 18V6M4 12C4 16 20 16 20 12",
            )
            SourceMark.Public -> listOf(
                "M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM3 12H21M12 3C6 8 6 16 12 21C18 16 18 8 12 3Z",
            )
            SourceMark.MusicBrainz -> listOf("M8 15V9M12 17V7M16 14V10")
            SourceMark.Igdb -> listOf("M8 10V14M6 12H10")
            SourceMark.Steam, SourceMark.Tmdb, SourceMark.SteamGridDb -> emptyList()
        }.map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(Modifier.size(dimension)) {
        scale(size.minDimension / 24f, Offset.Zero) {
            when (mark) {
                SourceMark.Emby -> {
                    drawPath(paths[0], Color(0xFF52B54B))
                    drawPath(paths[1], Color.White)
                }
                SourceMark.Jellyfin -> {
                    drawPath(paths[0], Color(0xFF7B61FF))
                    drawPath(paths[1], Color(0xFF00A4DC))
                    drawPath(paths[2], Color.White)
                }
                SourceMark.Steam -> {
                    drawCircle(Color(0xFF1B2838), 10f, Offset(12f, 12f))
                    drawCircle(Color.White, 3f, Offset(14.5f, 9.5f), style = Stroke(1.6f))
                    drawCircle(Color.White, 2.2f, Offset(9.5f, 14.5f))
                    drawLine(Color.White, Offset(11f, 13f), Offset(13f, 11f), 2f, StrokeCap.Round)
                }
                SourceMark.Igdb -> {
                    drawRoundRect(Color(0xFF9147FF), Offset(2f, 4f), Size(20f, 16f), CornerRadius(4f))
                    drawPath(paths[0], Color.White, style = Stroke(1.8f, cap = StrokeCap.Round))
                    drawCircle(Color.White, 1.2f, Offset(15.5f, 11f))
                    drawCircle(Color.White, 1.2f, Offset(17.5f, 13f))
                }
                SourceMark.SteamGridDb -> {
                    drawRoundRect(Color(0xFF1B2838), Offset(2f, 3f), Size(20f, 18f), CornerRadius(4f))
                    val cell = Size(5.5f, 4.5f)
                    val light = Color(0xFF66C0F4)
                    val blue = Color(0xFF1A9FFF)
                    drawRoundRect(light, Offset(5.5f, 6.5f), cell, CornerRadius(1f))
                    drawRoundRect(blue, Offset(13f, 6.5f), cell, CornerRadius(1f))
                    drawRoundRect(blue, Offset(5.5f, 13f), cell, CornerRadius(1f))
                    drawRoundRect(light, Offset(13f, 13f), cell, CornerRadius(1f))
                }
                SourceMark.Tmdb -> {
                    drawRoundRect(Color(0xFF0D253F), Offset(2f, 4f), Size(20f, 16f), CornerRadius(4f))
                    drawRoundRect(Color(0xFF01B4E4), Offset(5f, 8f), Size(14f, 3f), CornerRadius(1.5f))
                    drawRoundRect(Color(0xFF90CEA1), Offset(5f, 13f), Size(9f, 3f), CornerRadius(1.5f))
                }
                SourceMark.MusicBrainz -> {
                    drawRoundRect(Color(0xFFBA478F), Offset(2f, 3f), Size(20f, 18f), CornerRadius(4f))
                    drawPath(paths[0], Color.White, style = Stroke(2f, cap = StrokeCap.Round))
                }
                SourceMark.Database, SourceMark.Public -> drawPath(paths[0], tint, style = Stroke(1.8f))
            }
        }
    }
}
