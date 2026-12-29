package com.lazyexec.sift.home

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.view.View
import com.lazyexec.sift.R
import com.lazyexec.sift.app
import com.lazyexec.sift.core.str
import com.lazyexec.sift.main
import com.lazyexec.sift.toast
import com.lazyexec.sift.ui.EASE
import com.lazyexec.sift.ui.Smooth
import com.lazyexec.sift.ui.Ui
import java.io.File
import kotlin.concurrent.thread

/** The picture on the Home card: the user's own, or dunes in the app's colour (grey for black and white). */
object Cover {
    private const val WIDEST = 1440
    private val file
        get() = File(app.filesDir, "cover.jpg")

    @Volatile
    var picture: Bitmap? = null
        private set

    private var asked = false
    val own
        get() = file.exists()

    /** Reads the saved picture once; [done] runs on the main thread, only if there is one. */
    fun load(done: () -> Unit) {
        if (asked) return
        asked = true
        if (own)
            thread {
                runCatching { BitmapFactory.decodeFile(file.path) }
                    .getOrNull()
                    ?.let { b ->
                        main.post {
                            picture = b
                            done()
                        }
                    }
            }
    }

    /** Keeps a small copy, so it stays when the original is moved or deleted. */
    fun set(uri: Uri, done: () -> Unit) {
        thread {
            val b = runCatching { read(uri) }.getOrNull()
            val saved =
                b != null &&
                    runCatching {
                        val part = File(file.path + ".part")
                        part.outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
                        check(part.renameTo(file))
                    }
                        .isSuccess
            main.post {
                if (saved) {
                    asked = true
                    picture = b
                    done()
                } else toast(str(R.string.picture_bad))
            }
        }
    }

    fun clear() {
        file.delete()
        picture = null
    }

    private fun read(uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28)
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val most = maxOf(info.size.width, info.size.height)
                if (most > WIDEST)
                    d.setTargetSize(
                        maxOf(1, info.size.width * WIDEST / most),
                        maxOf(1, info.size.height * WIDEST / most),
                    )
            }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > WIDEST) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        return app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o)!! }
    }
}

/** Draws [Cover], bright while Sift is watching, grey and dark while it is not. */
class CoverView(private val ui: Ui, private var lit: Float) : View(ui.a) {
    private val shape = Smooth(Color.BLACK, ui.dp(28).toFloat())
    private val inside = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint()
    private val hills = ArrayList<Pair<Path, Int>>()
    private val to = RectF()
    private val hsv = FloatArray(3).also { Color.colorToHSV(ui.accent, it) }
    private var sky: Shader? = null
    private val grey = ColorMatrix()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        light(lit)
    }

    fun turn(on: Float) {
        if (on == lit) return
        ValueAnimator.ofFloat(lit, on).apply {
            duration = 450
            interpolator = EASE
            addUpdateListener { light(it.animatedValue as Float) }
            start()
        }
    }

    private fun light(v: Float) {
        lit = v
        val k = .6f + .4f * v
        grey.setSaturation(.12f + .88f * v)
        grey.postConcat(ColorMatrix().apply { setScale(k, k, k, 1f) })
        p.colorFilter = if (v >= 1f) null else ColorMatrixColorFilter(grey)
        invalidate()
    }

    private val plain = hsv[1] < .15f || ui.accent == Ui.ACCENTS[0].first

    private fun tone(s: Float, v: Float) = Color.HSVToColor(floatArrayOf(hsv[0], if (plain) 0f else s, v))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val x = w.toFloat()
        val y = h.toFloat()
        shape.setBounds(0, 0, w, h)
        // Eased by hand: a plain two-colour fade shows where it starts. In the dark theme it ends in the page itself.
        val end = if (ui.dark) ui.bg else 0xFF14161A.toInt()
        shade.shader =
            LinearGradient(
                0f,
                y * .12f,
                0f,
                y,
                intArrayOf(
                    ui.tint(end, 0),
                    ui.tint(end, 0x24),
                    ui.tint(end, 0x73),
                    ui.tint(end, 0xC7),
                    ui.tint(end, 0xF2),
                    end,
                ),
                floatArrayOf(0f, .22f, .45f, .68f, .86f, 1f),
                Shader.TileMode.CLAMP,
            )
        sky = LinearGradient(0f, 0f, 0f, y * .8f, tone(.78f, .36f), tone(.42f, .92f), Shader.TileMode.CLAMP)
        hills.clear()
        fun hill(color: Int, from: Float, vararg c: Float) =
            hills.add(
                Path().apply {
                    moveTo(0f, y * from)
                    for (i in c.indices step 6) cubicTo(
                        x * c[i],
                        y * c[i + 1],
                        x * c[i + 2],
                        y * c[i + 3],
                        x * c[i + 4],
                        y * c[i + 5],
                    )
                    lineTo(x, y)
                    lineTo(0f, y)
                    close()
                } to color
            )
        hill(tone(.52f, .62f), .56f, .16f, .52f, .26f, .34f, .40f, .36f, .56f, .38f, .66f, .60f, 1f, .46f)
        hill(tone(.64f, .46f), .70f, .20f, .72f, .40f, .62f, .58f, .50f, .72f, .42f, .84f, .56f, 1f, .60f)
        hill(tone(.74f, .32f), .62f, .14f, .60f, .30f, .74f, .48f, .78f, .68f, .82f, .84f, .70f, 1f, .74f)
        hill(tone(.82f, .19f), .90f, .24f, .80f, .44f, .84f, .62f, .92f, .78f, .98f, .90f, .92f, 1f, .88f)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Everything is painted first and cut to shape once: clipping each layer by itself leaves a bright line around
        // the corners.
        val all = c.saveLayer(0f, 0f, w, h, null)
        shape.draw(c)
        c.saveLayer(0f, 0f, w, h, inside)
        val b = Cover.picture
        if (b != null) {
            // Fills the card; what is cut off comes more from below, faces are mostly at the top.
            val k = maxOf(w / b.width, h / b.height)
            val bw = b.width * k
            val bh = b.height * k
            val l = (w - bw) / 2
            val t = (h - bh) * .35f
            to.set(l, t, l + bw, t + bh)
            p.shader = null
            p.color = Color.BLACK
            c.drawBitmap(b, null, to, p)
        } else {
            p.shader = sky
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
            p.color = 0x26FFFFFF
            c.drawCircle(w * .5f, h * .29f, h * .19f, p)
            p.color = if (plain) 0xFFF1F1F1.toInt() else 0xFFFFD48A.toInt()
            c.drawCircle(w * .5f, h * .29f, h * .125f, p)
            for ((path, color) in hills) {
                p.color = color
                c.drawPath(path, p)
            }
        }
        c.drawRect(0f, 0f, w, h, shade)
        c.restoreToCount(all)
    }
}
