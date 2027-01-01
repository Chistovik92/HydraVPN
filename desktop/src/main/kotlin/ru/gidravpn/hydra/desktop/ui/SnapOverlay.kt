package ru.gidravpn.hydra.desktop.ui

import ru.gidravpn.hydra.i18n.tr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.awt.Rectangle
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * «Щелчок» (0.8.6-a2): окно Hydra распадается на пиксели и разлетается, как после щелчка Таноса. Поверх обычного
 * окна рисуется снимок его содержимого, который рассыпается по [SnapField]; когда пиксели закончились, остаются
 * итог удаления и последняя кнопка — «Закрыть».
 *
 * Само удаление идёт в это же время ([done], [message]): анимация закрывает ожидание, а не изображает его.
 * [onAnimationEnded] вызывается один раз, когда последний пиксель исчез.
 */
@Composable
internal fun SnapOverlay(
    image: ImageBitmap?,
    done: Boolean,
    message: String?,
    failed: Boolean,
    onClose: () -> Unit,
    onAnimationEnded: () -> Unit = {},
) {
    val reduced = desktopReducedMotion()
    val durationMs = if (reduced) 1_500L else SnapField.DURATION_MS
    var t by remember { mutableFloatStateOf(0f) }
    var ended by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            t = ((now - start) / (durationMs * 1_000_000f)).coerceAtMost(1f)
            if (t >= 1f) break
        }
        ended = true
        onAnimationEnded()
    }
    val surface = MaterialTheme.colorScheme.background
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val field = remember(image, reduced) { SnapField.forImage(image?.width, image?.height, reduced) }
    val colors = remember(field, image) { field.sampleColors(image, surface) }

    // pointerInput без обработчиков: слой перекрывает окно, пока идёт распад — клики по прежнему интерфейсу не доходят.
    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
        Canvas(Modifier.fillMaxSize()) {
            // Квадраты растягиваются вместе с окном: сетка считается по снимку, рисуется по текущему размеру.
            val bx = size.width / field.cols
            val by = size.height / field.rows
            val side0 = minOf(bx, by)
            val s = FloatArray(4)
            var i = 0
            for (y in 0 until field.rows) {
                for (x in 0 until field.cols) {
                    val color = colors[i]
                    val alive = field.state(i, t, s)
                    i++
                    if (!alive) continue
                    val side = side0 * s[2]
                    val left = (x + 0.5f) * bx + s[0] - side / 2f
                    val top = (y + 0.5f) * by + s[1] - side / 2f
                    drawRect(Color(color).copy(alpha = s[3]), Offset(left, top), Size(side, side))
                }
            }
        }
        if (ended) {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (failed) tr("s8451dab63d") else tr("s46c02150b9"),
                    color = if (failed) Danger else Accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                message?.let { Text(it, color = muted, fontSize = 13.sp, textAlign = TextAlign.Center) }
                Spacer(Modifier.height(20.dp))
                if (done) Button(onClick = onClose) { Text(tr("s4ae50d3073")) }
                else Text(tr("s640f61845b"), color = muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

/**
 * Распад кадра на квадратные «пиксели». Каждый пиксель получает момент отрыва (в долях длительности): до него он на
 * месте, после — летит по своему направлению, уменьшаясь и растворяясь. Моменты распределены волной от левого
 * верхнего угла к правому нижнему с шумом, поэтому поверхность уходит не ровной линией, а рваными островками.
 */
internal class SnapField(val cols: Int, val rows: Int, reduced: Boolean = false) {
    private val n = cols * rows
    private val t0 = FloatArray(n)
    private val dirX = FloatArray(n)
    private val dirY = FloatArray(n)
    private val travel = FloatArray(n)

    init {
        val cx = cols / 2f
        val cy = rows / 2f
        for (i in 0 until n) {
            val x = i % cols
            val y = i / cols
            val h1 = hash01(x, y, 1)
            val wave = (x / cols.toFloat() + y / rows.toFloat()) / 2f
            t0[i] = if (reduced) 0f else (0.3f * wave + 0.7f * h1) * DISSOLVE_END
            // Направление: прочь от центра окна, повёрнутое на случайный угол — «разлетается в окружение».
            val dx = if (cols == 1) 0f else (x - cx) / cx
            val dy = if (rows == 1) 0f else (y - cy) / cy
            val base = if (dx == 0f && dy == 0f) (h1 - 0.5f) * 6.28f else atan2(dy, dx)
            val angle = base + (hash01(x, y, 2) - 0.5f) * 1.6f
            dirX[i] = cos(angle)
            dirY[i] = sin(angle)
            travel[i] = 120f + 420f * hash01(x, y, 3)
        }
    }

    /** Состояние пикселя в момент [t] записывается в `[out]` как `[dx, dy, масштаб, прозрачность]`; false — пиксель уже исчез. */
    fun state(i: Int, t: Float, out: FloatArray): Boolean {
        val d = t0[i]
        if (t < d) {
            // За миг до отрыва пиксель сжимается — поверхность начинает крошиться.
            val pre = ((d - t) / PRE_SHRINK).coerceIn(0f, 1f)
            out[0] = 0f; out[1] = 0f; out[2] = 1f - 0.45f * (1f - pre); out[3] = 1f
            return true
        }
        val a = ((t - d) / FLIGHT).coerceIn(0f, 1f)
        if (a >= 1f) return false
        val ease = a.pow(1.6f)
        out[0] = dirX[i] * travel[i] * ease
        out[1] = dirY[i] * travel[i] * ease
        out[2] = (1f - a).pow(1.2f).coerceAtLeast(0.2f)
        out[3] = (1f - a).pow(1.4f)
        return true
    }

    fun aliveCount(t: Float): Int {
        val s = FloatArray(4)
        return (0 until n).count { state(it, t, s) }
    }

    /** Момент отрыва пикселя (доля длительности) — для проверок распада. */
    internal fun detachAt(i: Int): Float = t0[i]

    /** Цвет пикселя — из центра соответствующего квадрата снимка (в px, по 6 на блок); без снимка — шум по фону. */
    fun sampleColors(image: ImageBitmap?, fallback: Color): IntArray {
        val px = image?.toPixelMap()
        val out = IntArray(n)
        val base = fallback.toArgb()
        for (i in 0 until n) {
            val x = i % cols
            val y = i / cols
            out[i] = if (px != null) {
                val sx = ((x + 0.5f) / cols * image.width).toInt().coerceIn(0, image.width - 1)
                val sy = ((y + 0.5f) / rows * image.height).toInt().coerceIn(0, image.height - 1)
                px[sx, sy].toArgb()
            } else {
                val k = 0.85f + 0.15f * hash01(x, y, 4)
                Color(base).copy(red = Color(base).red * k, green = Color(base).green * k, blue = Color(base).blue * k).toArgb()
            }
        }
        return out
    }

    companion object {
        /** Длительность распада от первого пикселя до последнего. */
        const val DURATION_MS = 5200L
        /** Доля длительности, к которой отрываются все пиксели; остаток — полёт. */
        const val DISSOLVE_END = 0.72f
        const val FLIGHT = 1f - DISSOLVE_END
        const val PRE_SHRINK = 0.07f
        const val BLOCK_PX = 6

        fun forImage(width: Int?, height: Int?, reduced: Boolean): SnapField {
            val w = width ?: 980
            val h = height ?: 680
            // Сторона квадрата — 6 px; на очень большом окне квадрат крупнее, чтобы их было не больше ~100 тысяч.
            var block = BLOCK_PX
            while ((w / block).toLong() * (h / block) > 100_000) block *= 2
            return SnapField((w / block).coerceIn(1, 500), (h / block).coerceIn(1, 400), reduced)
        }

        fun hash01(x: Int, y: Int, salt: Int): Float {
            var h = x * 374761393 + y * 668265263 + salt * 1442695041
            h = (h xor (h shr 13)) * 1274126177
            return ((h xor (h shr 16)) and 0xffff) / 65535f
        }
    }
}

/**
 * Снимок окна Hydra с экрана (AWT Robot): окно к этому моменту полностью нарисовано, поэтому распадается то, что
 * пользователь реально видит. null — снять не удалось (headless, окно свёрнуто): пиксели тогда берутся из фона темы.
 */
internal fun captureHydraWindow(title: String): ImageBitmap? = runCatching {
    if (java.awt.GraphicsEnvironment.isHeadless()) return null
    val win: java.awt.Frame = java.awt.Window.getWindows().filterIsInstance<java.awt.Frame>().firstOrNull { it.isShowing && it.title == title } ?: return null
    val rect = Rectangle(win.locationOnScreen.x, win.locationOnScreen.y, win.width, win.height)
    if (rect.width <= 0 || rect.height <= 0) return null
    val shot: BufferedImage = java.awt.Robot().createScreenCapture(rect)
    val bytes = ByteArrayOutputStream().also { ImageIO.write(shot, "png", it) }.toByteArray()
    org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()
