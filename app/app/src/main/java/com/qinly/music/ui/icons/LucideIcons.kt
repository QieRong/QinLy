package com.qinly.music.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Lucide 图标（ISC 许可）。
 *
 * 只放界面真正用到的十几个，不引图标整库——体积见 AGENTS.md §9.1。
 * 路径数据逐字取自 lucide-static v0.468.0 的官方 SVG，没有改造形状；
 * 带 Filled 的变体是同一路径的实心版，用于「已收藏」「正在播放」这类需要形状区分的地方。
 * 视口 24×24，描边 1.5dp，端点与连接处圆角（AGENTS.md §3.1）。
 */
object Lucide {
    val House = icon("House") {
        stroke(
            "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8",
            "M3 10a2 2 0 0 1 .709-1.528l7-5.999a2 2 0 0 1 2.582 0l7 5.999A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
        )
    }
    val User = icon("User") {
        stroke("M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2", "M8 7a4 4 0 1 0 8 0a4 4 0 1 0-8 0")
    }
    val Heart = icon("Heart") { stroke(HEART) }
    val HeartFilled = icon("HeartFilled") { fill(HEART) }
    val ChevronDown = icon("ChevronDown") { stroke("m6 9 6 6 6-6") }
    val ChevronUp = icon("ChevronUp") { stroke("m18 15-6-6-6 6") }
    val ChevronLeft = icon("ChevronLeft") { stroke("m15 18-6-6 6-6") }
    val ChevronRight = icon("ChevronRight") { stroke("m9 18 6-6-6-6") }
    val Ellipsis = icon("Ellipsis") {
        stroke(
            "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M18 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M4 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        )
    }
    val EllipsisVertical = icon("EllipsisVertical") {
        stroke(
            "M11 12a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M11 5a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M11 19a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
        )
    }
    val Play = icon("Play") { stroke("M6 3L20 12L6 21Z") }
    val PlayFilled = icon("PlayFilled") { fill("M6 3L20 12L6 21Z") }
    val Pause = icon("Pause") {
        stroke(
            "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1H7a1 1 0 0 1 -1-1V5a1 1 0 0 1 1-1z",
            "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1-1V5a1 1 0 0 1 1-1z",
        )
    }
    val PauseFilled = icon("PauseFilled") {
        fill(
            "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1H7a1 1 0 0 1 -1-1V5a1 1 0 0 1 1-1z",
            "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1-1V5a1 1 0 0 1 1-1z",
        )
    }
    val ListStart = icon("ListStart") {
        stroke("M16 12H3", "M16 18H3", "M10 6H3", "M21 18V8a2 2 0 0 0-2-2h-5", "m16 8-2-2 2-2")
    }
    val Trash2 = icon("Trash2") {
        stroke(
            "M3 6h18",
            "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6",
            "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2",
            "M10 11v6",
            "M14 11v6",
        )
    }
    val ListPlus = icon("ListPlus") {
        stroke("M11 12H3 M16 6H3 M16 18H3 M18 9v6m3-3h-6")
    }

    val ListMusic = icon("ListMusic") {
        stroke(
            "M21 15V6",
            "M18.5 18a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5Z",
            "M12 12H3",
            "M16 6H3",
            "M12 18H3",
        )
    }
    val Shuffle = icon("Shuffle") {
        stroke(
            "m18 14 4 4-4 4",
            "m18 2 4 4-4 4",
            "M2 18h1.973a4 4 0 0 0 3.3-1.7l5.454-8.6a4 4 0 0 1 3.3-1.7H22",
            "M2 6h1.972a4 4 0 0 1 3.6 2.2",
            "M22 18h-6.041a4 4 0 0 1-3.3-1.8l-.359-.45",
        )
    }
    val ListOrdered = icon("ListOrdered") {
        stroke("M10 12h11", "M10 18h11", "M10 6h11", "M4 10h2", "M4 6h1v4",
            "M6 18H4c0-1 2-2 2-3s-1-1.5-2-1")
    }
    val ListTodo = icon("ListTodo") {
        stroke("M4 5h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1Z",
            "m3 17 2 2 4-4", "M13 6h8", "M13 12h8", "M13 18h8")
    }
    val Repeat = icon("Repeat") {
        stroke("m17 2 4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "m7 22-4-4 4-4", "M21 13v1a4 4 0 0 1-4 4H3")
    }
    val Repeat1 = icon("Repeat1") {
        stroke("m17 2 4 4-4 4", "M3 11v-1a4 4 0 0 1 4-4h14", "m7 22-4-4 4-4",
            "M21 13v1a4 4 0 0 1-4 4H3", "M11 10h1v4")
    }
    val SkipForward = icon("SkipForward") {
        stroke("M5 4L15 12L5 20Z", "M19 5v14")
    }
    val SkipBack = icon("SkipBack") {
        stroke("M19 20L9 12L19 4Z", "M5 19V5")
    }
    val Search = icon("Search") {
        stroke("M3 11a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", "m21 21-4.3-4.3")
    }
    val X = icon("X") {
        stroke("M18 6 6 18", "m6 6 12 12")
    }
    val History = icon("History") {
        stroke(
            "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
            "M3 3v5h5",
            "M12 7v5l4 2",
        )
    }
    val Settings = icon("Settings") {
        stroke(
            "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
            "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0",
        )
    }
    val Check = icon("Check") { stroke("M20 6 9 17l-5-5") }
    val CircleCheck = icon("CircleCheck") {
        stroke(
            "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0",
            "m9 12 2 2 4-4",
        )
    }
    val Download = icon("Download") {
        stroke(
            "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4",
            "m7 10 5 5 5-5",
            "M12 15V3",
        )
    }
    val RotateCw = icon("RotateCw") {
        stroke(
            "M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8",
            "M21 3v5h-5",
        )
    }
    val LocateFixed = icon("LocateFixed") {
        stroke("M2 12h3", "M19 12h3", "M12 2v3", "M12 19v3")
        stroke("M5 12a7 7 0 1 0 14 0a7 7 0 1 0 -14 0")
        stroke("M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0")
    }
    val Languages = icon("Languages") {
        stroke(
            "m5 8 6 6",
            "m4 14 6-6 2-3",
            "M2 5h12",
            "M7 2h1",
            "m22 22-5-10-5 10",
            "M14 18h6",
        )
    }
    val Type = icon("Type") {
        stroke(
            "M4 7V4h16v3",
            "M9 20h6",
            "M12 4v16",
        )
    }
    val SlidersHorizontal = icon("SlidersHorizontal") {
        stroke(
            "M21 4h-7",
            "M10 4H3",
            "M21 12h-9",
            "M8 12H3",
            "M21 20h-5",
            "M12 20H3",
            "M14 2v4",
            "M8 10v4",
            "M16 18v4",
        )
    }
    val Headphones = icon("Headphones") {
        stroke(
            "M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3",
        )
    }
    val Bluetooth = icon("Bluetooth") {
        stroke("m7 7 10 10-5 5V2l5 5L7 17")
    }
    val Volume2 = icon("Volume2") {
        stroke(
            "M11 4.702a.705.705 0 0 0-1.203-.498L6.413 7.587A1.4 1.4 0 0 1 5.416 8H3a1 1 0 0 0-1 1v6a1 1 0 0 0 1 1h2.416a1.4 1.4 0 0 1 .997.413l3.383 3.384A.705.705 0 0 0 11 19.298z",
            "M16 9a5 5 0 0 1 0 6",
            "M19.364 18.364a9 9 0 0 0 0-12.728",
        )
    }
    val Usb = icon("Usb") {
        stroke(
            "M10 7a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M4 20a1 1 0 1 0 2 0a1 1 0 1 0 -2 0",
            "M4.7 19.3 19 5",
            "m21 3-3 1 2 2Z",
            "M9.26 7.68 5 12l2 5",
            "m10 14 5 2 3.5-3.5",
            "m18 12 1-1 1 1-1 1Z",
        )
    }
    val Disc3 = icon("Disc3") {
        stroke(
            "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0",
            "M6 12c0-1.7.7-3.2 1.8-4.2",
            "M10 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
            "M18 12c0 1.7-.7 3.2-1.8 4.2",
        )
    }
    val ChartNoAxesColumn = icon("ChartNoAxesColumn") {
        stroke(
            "M18 20V10",
            "M12 20V4",
            "M6 20v-6",
        )
    }
    val Clock = icon("Clock") {
        stroke(
            "M2 12a10 10 0 1 0 20 0a10 10 0 1 0 -20 0",
            "M12 6v6l4 2",
        )
    }
}

private const val HEART =
    "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z"

private const val STROKE_WIDTH = 1.5f

private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

private fun ImageVector.Builder.stroke(vararg paths: String) = paths.forEach { d ->
    addPath(
        pathData = PathParser().parsePathString(d).toNodes(),
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = STROKE_WIDTH,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
}

private fun ImageVector.Builder.fill(vararg paths: String) = paths.forEach { d ->
    addPath(
        pathData = PathParser().parsePathString(d).toNodes(),
        fill = SolidColor(Color.Black),
        stroke = null,
    )
}
