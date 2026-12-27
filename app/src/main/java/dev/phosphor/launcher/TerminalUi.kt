package dev.phosphor.launcher

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.*

/** Use [dim] for secondary text and [border] for subdued lines and decoration. */
data class Ink(
    val name: String,
    val bg: Int,
    val faint: Int,
    val border: Int,
    val dim: Int,
    val fg: Int,
    val accent: Int,
    val bright: Int,
    val warn: Int,
    val print: Boolean = false
) {
    internal val trim = when (name) {
        "soviet_86", "paper_terminal" -> Trim.PRINT
        "nostromo", "blackbox" -> Trim.HULL
        "submarine", "deep_space" -> Trim.SCOPE
        "numitron", "radio_shack" -> Trim.DIAL
        "arctic_base", "tokyo_2099" -> Trim.RAIL
        else -> Trim.CLASSIC
    }
}

internal enum class Trim { CLASSIC, PRINT, HULL, SCOPE, DIAL, RAIL }

object Inks {
    private fun opaque(rgb: Int) = rgb or (0xff shl 24)

    private fun ink(name: String, bg: Int, faint: Int, border: Int, dim: Int, fg: Int,
                    accent: Int, bright: Int, warn: Int, print: Boolean = false) =
        Ink(name, opaque(bg), opaque(faint), opaque(border), opaque(dim),
            opaque(fg), opaque(accent), opaque(bright), opaque(warn), print)

    val all = listOf(
        ink("phosphor", 0x000000, 0x0a1a3a, 0x3a5f9e, 0x6386c6, 0x9dbeff, 0x0068ff, 0xe8f1ff, 0xff5a4e),
        ink("amber",    0x000000, 0x2a1800, 0x8a5a10, 0xb07c2c, 0xffc266, 0xff9900, 0xfff0d6, 0xff4040),
        ink("matrix",   0x000000, 0x052a10, 0x1e7a3a, 0x389f56, 0x7cffa0, 0x00e05a, 0xe0ffe8, 0xff5050),
        ink("ice",      0x000000, 0x16191e, 0x5e6672, 0x7c8490, 0xc9d1dc, 0xffffff, 0xffffff, 0xff5a4e),
        ink("crimson",  0x000000, 0x2a060a, 0x8a2030, 0xca5c6b, 0xff8f9c, 0xff2a44, 0xffe4e8, 0xffb000),
        ink("violet",   0x000000, 0x170a2e, 0x5a3d9a, 0x8a70c6, 0xc7b2ff, 0x8b5cff, 0xf1ebff, 0xff5a7a),
        ink("cyan",     0x000000, 0x032226, 0x1d6e78, 0x3d949e, 0x8cf3ff, 0x00d8f0, 0xe6fdff, 0xff6a4e),
        ink("sakura",   0x000000, 0x2a0c1e, 0x8e3c6a, 0xb86893, 0xffb3d9, 0xff5cb0, 0xffeef7, 0xffb000),
        ink("toxic",    0x000000, 0x162600, 0x587a10, 0x739626, 0xd8ff7a, 0xb6ff00, 0xf6ffe0, 0xff4d4d),
        ink("navy",     0x0b1628, 0x1b2b47, 0x6f6553, 0xa49276, 0xdcc09a, 0xc8955c, 0xf7ead5, 0xe8644a),
        ink("paper",    0xf3eee2, 0xe0d8c6, 0x968b74, 0x645c4b, 0x2f2a20, 0x0068ff, 0x120f09, 0xd5381f, print = true),
        ink("chalk",    0xf6f7f9, 0xe1e5eb, 0x8a93a3, 0x5d6472, 0x2a303b, 0xff5a1f, 0x0a0d12, 0xd92d3a, print = true),
        ink("riso",     0xf5f0e8, 0xe6ddd8, 0x8c86a0, 0x5f5e7b, 0x22294a, 0xff4f86, 0x0e1433, 0xe8590c, print = true),
        ink("forest",   0xf2ecda, 0xddd6be, 0x87907a, 0x4c604d, 0x24402f, 0x2e6b4a, 0x10241a, 0xb8452a, print = true),
        ink("polar_night", 0x030d20, 0x102942, 0x396581, 0x91b6d2, 0xc3e6ff, 0x53f4ca, 0xf1fbff, 0xff9580),
        ink("soviet_winter", 0x10171e, 0x24323b, 0x566873, 0xa2b9c3, 0xe4ddca, 0xffae49, 0xffe6af, 0xff7661),
        ink("fir_tree", 0x031c16, 0x10392c, 0x39765b, 0x92c9a7, 0xd2f3d9, 0xffd568, 0xfffae1, 0xff766a),
        ink("midnight_eve", 0x24130f, 0x44221a, 0x89503c, 0xd2a88a, 0xf6daba, 0xffb358, 0xffefd1, 0xff796a),
        ink("soviet_86", 0x0d140c, 0x18251a, 0x537658, 0x91b69a, 0xcdf9bd, 0xe9dc80, 0xf8ffda, 0xff8e75),
        ink("nostromo", 0x0b1213, 0x182728, 0x4d7673, 0x97b2ae, 0xbfeae1, 0xf5c268, 0xeafff5, 0xff7961),
        ink("submarine", 0x100405, 0x26090c, 0x943236, 0xd58475, 0xffb3a5, 0xff6048, 0xffe6c1, 0xffbf43),
        ink("numitron", 0x160d08, 0x29170a, 0x885631, 0xd0a47c, 0xffbb83, 0xff892e, 0xffdaae, 0xff7466),
        ink("arctic_base", 0x061625, 0x102d44, 0x3e708f, 0x99bcd1, 0xc6f3ff, 0x72dbfe, 0xf1fcff, 0xff9a62),
        ink("blackbox", 0x181916, 0x27291f, 0x8a6e43, 0xc3b192, 0xf7dfb4, 0xff9942, 0xfffaeb, 0xff6c4a),
        ink("radio_shack", 0x201710, 0x34251a, 0x8b6646, 0xc6ad8f, 0xf4dfbb, 0x70e2ae, 0xfff7ce, 0xff8b6a),
        ink("tokyo_2099", 0x100920, 0x241535, 0x7842a2, 0xbb9fe0, 0x69edff, 0xff6ab3, 0xffeefe, 0xff986f),
        ink("paper_terminal", 0xece9df, 0xddd9cb, 0x827d72, 0x5b5750, 0x26221b, 0x872b1a, 0x090806, 0xb11512, print = true),
        ink("deep_space", 0x050614, 0x111730, 0x465481, 0x95a3d8, 0xbfcaff, 0x9de8d6, 0xfafaff, 0xff847e)
    )
    fun get(name: String?) = all.firstOrNull { it.name == name } ?: all[0]
}
data class SwipeAction(val label: String, val run: () -> Unit)
data class TouchTarget(val rect: RectF, val label: String, val click: () -> Unit,
                       val hold: (() -> Unit)? = null, val swipeUp: SwipeAction? = null,
                       val swipeSideways: (() -> Unit)? = null)

class TerminalUi(val canvas: Canvas, val ink: Ink, val width: Float, val height: Float, val time: Float, val fontScale: Float = 1f, val frames: Boolean = true, val lines: String = "full") {
    val targets = ArrayList<TouchTarget>()
    internal val accessText = ArrayList<TerminalText>()
    internal var weatherRasterBounds: RectF? = null
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        isFakeBoldText = ink.trim == Trim.PRINT || ink.trim == Trim.HULL
    }
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    fun text(value: String, x: Float, y: Float, size: Float = 20f, color: Int = ink.fg, maxWidth: Float = Float.MAX_VALUE) {
        paint.textSize = size * fontScale
        val label = if (maxWidth == Float.MAX_VALUE) value else fitLabel(value, maxWidth)
        if (label.isNotEmpty()) drawLabel(label, x, y + paint.textSize * .8f, color)
    }

    private fun drawLabel(value: String, x: Float, baseline: Float, color: Int) {
        paint.color = color
        paint.clearShadowLayer()
        canvas.drawText(value, x, baseline, paint)
    }

    private fun fitLabel(value: String, maxWidth: Float): String {
        if (maxWidth <= 0f) return ""
        if (paint.breakText(value, true, maxWidth, null) == value.length) return value
        val ellipsis = "…"
        val remaining = maxWidth - paint.measureText(ellipsis)
        if (remaining < 0f) return ""
        val end = paint.breakText(value, true, remaining, null)
        return value.substring(0, end) + ellipsis
    }
    fun textWidth(value: String, size: Float = 20f): Float { paint.textSize = size * fontScale; return paint.measureText(value) }
    fun rect(x: Float, y: Float, w: Float, h: Float, color: Int) { shape.color=color; shape.style=Paint.Style.FILL; canvas.drawRect(x,y,x+w,y+h,shape) }
    fun line(x1: Float,y1: Float,x2: Float,y2: Float,color: Int=ink.border,stroke:Float=1f) { shape.color=color;shape.style=Paint.Style.STROKE;shape.strokeWidth=stroke;canvas.drawLine(x1,y1,x2,y2,shape);shape.style=Paint.Style.FILL }
    fun dot(x: Float,y:Float,r:Float=1.2f,color:Int=ink.fg) { shape.color=color;shape.style=Paint.Style.FILL;canvas.drawCircle(x,y,r,shape) }
    fun panel(title: String,x:Float,y:Float,w:Float,h:Float,right:String="",titleSize:Float=20f) {
        if (frames && h > 9f) bezel(x, y + 9f, w, h - 9f)
        if (lines == "bare") return
        val leftEdge = x + 28f
        val rightEdge = x + w - 20f
        val available = rightEdge - leftEdge
        if (available <= 0f) return

        val showRight = right.isNotEmpty() && lines == "full"
        val gap = 20f
        val shared = available - gap
        // Reserve room for a trailing caption without letting a long one crowd out the title.
        val titleRoom = if (showRight && shared > 0f) shared - min(textWidth(right, 18f), shared / 2f)
                        else available
        val titleWidth = panelCaption(title, leftEdge, y, titleRoom, titleSize, trailing = false)
        if (showRight) {
            val rightRoom = available - titleWidth - if (titleWidth > 0f) gap else 0f
            panelCaption(right, rightEdge, y, rightRoom, 18f, trailing = true)
        }
    }

    private fun bezel(x: Float, y: Float, w: Float, h: Float) {
        val right = x+w
        val base = y+h
        val inset = min(9f, min(w,h)/4f)
        when (ink.trim) {
            Trim.HULL -> {
                line(x+inset, y, right, y)
                line(right, y, right, base-inset)
                line(right, base-inset, right-inset, base, ink.accent, 2f)
                line(right-inset, base, x, base)
                line(x, base, x, y+inset)
                line(x, y+inset, x+inset, y, ink.accent, 2f)
            }
            Trim.SCOPE -> {
                for (i in 0..3) {
                    val left = i % 2 == 0
                    val top = i < 2
                    val a = if (left) x else right
                    val b = if (top) y else base
                    line(a, b, a + if (left) inset*2 else -inset*2, b, ink.accent, 1.5f)
                    line(a, b, a, b + if (top) inset*2 else -inset*2, ink.border, 1.5f)
                }
                line(x, y+h/2, x+inset/2, y+h/2)
                line(right-inset/2, y+h/2, right, y+h/2)
            }
            Trim.PRINT -> {
                line(x, y, right, y, ink.fg, 1.6f)
                line(x, base-3, right, base-3)
                line(x, base, right, base, ink.fg)
            }
            Trim.RAIL -> {
                line(x, y, x, base, ink.accent, 2f)
                line(x, y, right, y)
                line(right, y, right, base, ink.border)
                line(x, base, right, base)
                rect(right-20, base-2, 20f, 2f, ink.accent)
            }
            Trim.DIAL, Trim.CLASSIC -> {
                val r = if (ink.trim == Trim.DIAL) 13f else 4f
                shape.style=Paint.Style.STROKE;shape.color=ink.border;shape.strokeWidth=.9f
                canvas.drawRoundRect(x,y,right,base,r,r,shape);shape.style=Paint.Style.FILL
                if (ink.trim == Trim.DIAL) for (i in -4..4) {
                    val dx = x+w/2+i*inset*.65f
                    line(dx,base,dx,base-if (i == 0) 6f else 3f,if (i == 0) ink.accent else ink.border)
                }
            }
        }
    }

    private fun panelCaption(value: String, edge: Float, y: Float, maxWidth: Float, size: Float, trailing: Boolean): Float {
        paint.textSize = size * fontScale
        val label = fitLabel(value, maxWidth)
        if (label.isEmpty()) return 0f
        val w = paint.measureText(label)
        val x = if (trailing) edge - w else edge
        val baselineOffset = paint.textSize * .8f - if (trailing) 0f else 1f
        val leftPad = if (trailing) 7f else 10f
        val rightPad = if (trailing) 10f else 12f
        rect(x - leftPad, y, w + leftPad + rightPad, max(23f, baselineOffset + paint.descent() + 3f), ink.bg)
        drawLabel(label, x, y + baselineOffset, if (trailing) ink.dim else ink.accent)
        return w
    }
    /** The editor draws block bodies without their normal hits, so gestures and
     *  TalkBack cannot trigger block actions while a draft is being edited. */
    var recordHits=true
    fun hit(label:String,x:Float,y:Float,w:Float,h:Float,hold:(()->Unit)?=null,click:()->Unit) { if(recordHits)targets.add(TouchTarget(RectF(x,y,x+w,y+h),label,click,hold)) }
    fun button(label:String,x:Float,y:Float,w:Float,h:Float=40f,click:()->Unit) {
        if (ink.trim == Trim.DIAL) {
            shape.color = ink.faint
            canvas.drawRoundRect(x,y,x+w,y+h,h*.4f,h*.4f,shape)
        } else rect(x, y, w, h, ink.faint)
        if (ink.trim != Trim.CLASSIC) bezel(x+1, y+1, w-2, h-2)
        paint.textSize = 19f * fontScale
        val padding = 6f
        val visible = fitLabel(label, w - 2f * padding)
        if (visible.isNotEmpty()) {
            val start = x + max(padding, (w - paint.measureText(visible)) / 2f)
            val baseline = y + h / 2f - (paint.ascent() + paint.descent()) / 2f
            drawLabel(visible, start, baseline, ink.fg)
        }
        hit(label, x, y, w, h, click = click)
    }
    fun bar(x:Float,y:Float,w:Float,h:Float,value:Float,color:Int=ink.accent) {
        rect(x,y,w,h,ink.faint);rect(x,y,w*value.coerceIn(0f,1f),h,color)
        val sheen=(time*.19f%1f)*w
        if(sheen<w*value)rect(x+sheen,y,min(15f,w*value-sheen),h,withAlpha(ink.bright,140))
    }
    fun clock(value:String,x:Float,y:Float,w:Float,h:Float,color:Int=ink.bright,glow:Boolean=true,blinkColon:Boolean=false,shadow:Boolean=false,style:String="block") {
        if(value.isEmpty()||w<=0f||h<=0f)return
        if(style=="ascii"){
            val size=min(h*.8f,w/(value.length*.72f))
            paint.textSize=size;paint.color=color;paint.clearShadowLayer();paint.textAlign=Paint.Align.CENTER
            if(glow&&!ink.print)paint.setShadowLayer(10f,0f,0f,withAlpha(color,150))
            canvas.drawText(value,x+w/2,y+h/2+size*.35f,paint);paint.clearShadowLayer();paint.textAlign=Paint.Align.LEFT
            return
        }
        val units=(value.length*4-value.count { it==':' }*2-1).toFloat()
        val offset=if(shadow)min(6f,min(w/units,h/5f)*.22f) else 0f
        val cell=min((w-offset)/units,(h-offset)/5f)
        val ox=x+(w-units*cell-offset)/2
        val colonVisible=!blinkColon||(time*2).toLong()%2L==0L
        // Complete the hard shadow before any foreground blocks, including the colon.
        if(shadow)clockGlyphs(value,ox+offset,y+offset,cell,if(ink.print)ink.border else ink.accent,false,colonVisible,false,style)
        clockGlyphs(value,ox,y,cell,color,glow,colonVisible,!shadow,style)
    }
    private fun clockGlyphs(value:String,x:Float,y:Float,cell:Float,color:Int,glow:Boolean,colonVisible:Boolean,printShadow:Boolean,style:String) {
        var dx=x
        for(ch in value){
            if(ch==':') {
                if(colonVisible){
                    block(dx,y+cell,cell,cell,color,glow,printShadow,style)
                    block(dx,y+3*cell,cell,cell,color,glow,printShadow,style)
                }
                dx+=2*cell
                continue
            }
            val glyph=CLOCK_GLYPHS[ch] ?: CLOCK_GLYPHS['0']!!
            for(row in 0..4)for(col in 0..2)if(glyph[row][col]=='1')block(dx+col*cell,y+row*cell,cell,cell,color,glow,printShadow,style)
            dx+=4*cell
        }
    }
    private fun block(x:Float,y:Float,w:Float,h:Float,color:Int,glow:Boolean,printShadow:Boolean,style:String) {
        shape.color=color;shape.style=Paint.Style.FILL
        if(glow&&!ink.print){shape.setShadowLayer(9f,0f,0f,withAlpha(color,150));drawCell(x,y,w,h,style);shape.clearShadowLayer()}
        if(printShadow&&ink.print){shape.color=withAlpha(ink.accent,65);drawCell(x+4,y+5,w,h,style);shape.color=color}
        drawCell(x,y,w,h,style)
    }
    private fun drawCell(x:Float,y:Float,w:Float,h:Float,style:String) {
        when(style){
            "round" -> canvas.drawRoundRect(x+1.2f,y+1.2f,x+w-1.2f,y+h-1.2f,min(w,h)*.3f,min(w,h)*.3f,shape)
            "led" -> canvas.drawCircle(x+w/2,y+h/2,min(w,h)*.36f,shape)
            else -> canvas.drawRect(x,y,x+w,y+h,shape)
        }
    }
    companion object {
        fun withAlpha(color:Int,alpha:Int)=(color and 0x00ffffff) or (alpha.coerceIn(0,255) shl 24)
        private val CLOCK_GLYPHS=mapOf(
            '-' to arrayOf("000","000","111","000","000"),
            '0' to arrayOf("111","101","101","101","111"),'1' to arrayOf("010","110","010","010","111"),
            '2' to arrayOf("111","001","111","100","111"),'3' to arrayOf("111","001","111","001","111"),
            '4' to arrayOf("101","101","111","001","001"),'5' to arrayOf("111","100","111","001","111"),
            '6' to arrayOf("111","100","111","101","111"),'7' to arrayOf("111","001","001","001","001"),
            '8' to arrayOf("111","101","111","101","111"),'9' to arrayOf("111","101","111","001","111")
        )
    }
}
