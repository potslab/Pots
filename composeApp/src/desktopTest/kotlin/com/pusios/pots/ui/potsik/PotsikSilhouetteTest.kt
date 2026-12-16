package com.pusios.pots.ui.potsik

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

class PotsikSilhouetteTest {
    @Test
    fun transparentOutsideBaseContour() {
        val failures = mutableListOf<String>()
        for (mood in listOf(PotsikMood.IDLE, PotsikMood.WAVE, PotsikMood.STRETCH)) {
            for (s in listOf(1, 2, 4)) {
                val width = 80 * s
                val image = ImageBitmap(width, width)
                CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), width.toFloat())) {
                    drawPotsikCharacter(PotsikLook(), PotsikFrame(nowMs = 1000L, mood = mood), 40f * s, 10f * s, s.toFloat())
                }
                val pixels = image.toPixelMap()
                val out = BufferedImage(width * 2, width, BufferedImage.TYPE_INT_RGB)
                for (y in 0 until width) {
                    for (x in 0 until width) {
                        val color = pixels[x, y]
                        out.setRGB(x, y, androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.Color.White, color.copy(alpha = 1f), color.alpha).toArgb())
                        out.setRGB(x + width, y, androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.Color(0xFF0C111B), color.copy(alpha = 1f), color.alpha).toArgb())
                    }
                }
                val file = File("build/reports/potsik/frame-$mood-$s.png")
                file.parentFile.mkdirs()
                ImageIO.write(out, "png", file)
                if (mood != PotsikMood.IDLE) continue // Raised hands can cross the head boundary.
                for (x in listOf(27 * s - 1, 53 * s)) {
                    if (pixels[x, 19 * s].alpha > 0.05f) failures.add("scale=$s x=$x")
                }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString())
    }
}
