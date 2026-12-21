package com.wdtt.client.ui.dashboard

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.sin
import kotlin.random.Random

@Composable
internal fun Landscape(online: Boolean, modifier: Modifier) {
    val background = MaterialTheme.colorScheme.background
    Crossfade(online, modifier, animationSpec = tween(380), label = "Пейзаж") { connected ->
        Canvas(Modifier.fillMaxSize()) { paintLake(connected, background) }
    }
}

// The desktop panorama, cropped around the lake for portrait screens.
private fun DrawScope.paintLake(online: Boolean, background: Color) {
    val base = Color(0xff101012)
    val sky = if (online) Color(0xff122335) else Color(0xff191830)
    val dusk = if (online) Color(0xff53969e) else Color(0xff7662af)
    val light = if (online) Color(0xffbff6de) else Color(0xffffc2a3)
    val far = if (online) Color(0xff4d858d) else Color(0xff7661a1)
    val mid = if (online) Color(0xff345a70) else Color(0xff514576)
    val near = if (online) Color(0xff22394d) else Color(0xff302d52)
    val pine = if (online) Color(0xff112532) else Color(0xff17192e)
    val moon = Color(0xfffff0d3)
    val random = Random(786)
    fun noise() = random.nextFloat()
    val sx = size.width / 520f
    val sy = size.height / 280f
    scale(sx, sy, Offset.Zero) {
        val path = Path()
        fun shape(color: Color, vararg points: Float) {
            path.reset()
            path.moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) path.lineTo(points[i], points[i+1])
            path.close()
            drawPath(path, color)
        }
        fun tree(x: Float, y: Float, h: Float, color: Color) {
            val w = h * (.11f + noise() * .06f)
            drawRect(color, Offset(x - w * .06f, y - h), Size(w * .12f, h))
            for (i in 1..5) {
                val b = y - h * (.9f - i * .16f)
                val r = w * (i+1) / 6f
                shape(color, x,b-h*.31f, x-r,b+noise()*2, x,b-h*.04f, x+r,b+noise()*2)
            }
        }
        fun ridge(color: Color, trees: Int, vararg points: Int) {
            val line = Path().apply { moveTo(0f, 205f) }
            for (i in 2 until points.size step 2) {
                val x0 = points[i-2]
                val x1 = points[i]
                for (x in x0 until x1 step 2) {
                    val y = points[i-1] + (points[i+1]-points[i-1])*(x-x0).toFloat()/(x1-x0) +
                        noise()*2 + sin(x*.33f)*.8f
                    line.lineTo(x.toFloat(), y)
                    if (trees > 0 && noise() > .23f) tree(x.toFloat(), y+3, 4+noise()*trees, color)
                }
            }
            line.lineTo(524f, 205f)
            line.close()
            drawPath(line, color)
        }
        drawRect(Brush.verticalGradient(0f to sky, .59f to dusk, 1f to light, endY = 204f), size = Size(520f,204f))
        repeat(112) {
            drawCircle(moon.copy(alpha = .25f+noise()*.65f), .18f+noise()*.78f, Offset(noise()*520, noise()*122))
        }
        val center = Offset(365f, 79f)
        drawRect(Brush.radialGradient(listOf(light.copy(.56f),light.copy(0f)), center, 130f), size = Size(520f,204f))
        scale(minOf(1f,sy/sx), minOf(1f,sx/sy), center) { drawCircle(moon, 32f, center) }
        repeat(18) {
            val x = 70+noise()*450
            val y = 90+noise()*60
            val w = 12+noise()*98
            shape(light.copy(.1f+noise()*.15f), x-w,y, x-.42f*w,y-1, x-.28f*w,y-2.7f, x,y-2, x+.6f*w,y)
        }
        ridge(far,0, 0,105, 119,122, 177,94, 228,134, 252,120, 286,150, 305,143, 334,161, 391,112, 405,118, 440,92, 524,130)
        ridge(mid,0, 0,112, 151,96, 169,113, 187,118, 218,145, 250,154, 306,177, 332,174, 386,149, 401,154, 466,103, 524,129)
        ridge(near,7, 0,126, 102,97, 160,134, 200,144, 245,168, 294,181, 323,193, 385,173, 450,146, 524,90)
        ridge(pine,19, 0,122, 133,142, 166,163, 209,167, 249,190, 270,200, 344,205, 395,192, 464,171, 524,132)
        drawRect(Brush.verticalGradient(0f to light,.18f to dusk,.62f to near,1f to pine, startY=202f,endY=280f),
            Offset(0f,202f), Size(520f,78f))
        repeat(330) {
            drawRect((if (noise()>.5f) pine else light).copy(.08f+noise()*.26f),
                Offset(120+noise()*400,202+noise()*78),Size(2+noise()*35,.3f+noise()*.85f))
        }
        repeat(94) {
            val t = noise()
            drawRect(moon.copy((1-t)*(.12f+noise()*.8f)), Offset(center.x-6+(noise()-.5f)*(12+t*78),202+t*62),
                Size(2+noise()*18,.4f+noise()*.96f))
        }
        shape(pine,0f,176f,167f,191f,232f,199f,292f,216f,213f,221f,183f,234f,276f,257f,365f,280f,0f,280f)
        shape(pine,520f,119f,490f,177f,442f,198f,372f,220f,441f,222f,461f,226f,408f,241f,307f,280f,520f,280f)
        repeat(36) {
            val x = 430+noise()*98
            tree(x,216-(x-430)*.28f,12+(x-420)*noise()*.77f,pine)
        }
        shape(pine,379f,217f,414f,206f,470f,204f,515f,222f)
        drawRect(base,Offset(400f,191f),Size(34f,19f))
        shape(base,394f,193f,409f,178f,430f,178f,440f,193f)
        shape(near,399f,193f,409f,182f,419f,193f)
        drawRect(base,Offset(425f,174f),Size(4f,8f))
        for (x in listOf(405f,419f,427f)) drawRect(if (online) moon else light, Offset(x,195f), Size(5f,6f))
        repeat(27) {
            val x = 73+noise()*164
            tree(x,245+(x-160)*.3f,25+noise()*64,pine)
        }
        for (x in listOf(465f,481f,494f,517f)) tree(x,270f,82+(x-460)*1.8f,base)
        shape(base,0f,222f,154f,213f,210f,240f,244f,243f,257f,255f,274f,252f,295f,265f,353f,280f,0f,280f)
        shape(base,305f,280f,360f,260f,378f,259f,406f,242f,434f,243f,465f,224f,508f,226f,520f,207f,520f,280f)
        for (x in listOf(182f,201f,228f,247f)) tree(x,249f,42+noise()*48,base)
        drawRect(Brush.horizontalGradient(0f to base,.23f to base.copy(.95f),.47f to base.copy(.65f),
            .71f to base.copy(0f), endX=520f), size=Size(520f,280f))
        if (background.luminance() < .5f) drawRect(Brush.verticalGradient(listOf(background,background.copy(0f)),
            endY=58f),size=Size(520f,58f))
        drawRect(Brush.verticalGradient(listOf(background.copy(0f),background),startY=231f,endY=280f),
            Offset(0f,231f),Size(520f,49f))
    }
}
