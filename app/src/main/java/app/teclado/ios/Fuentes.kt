package app.teclado.ios

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface

/** La tipografía de iOS (SF, la de `SFUI.ttf` del runtime) y los íconos del teclado (SF Symbols, en PNG). */
object Fuentes {
    @Volatile private var sf: Typeface? = null

    fun sf(ctx: Context): Typeface {
        sf?.let { return it }
        val t = runCatching { Typeface.createFromAsset(ctx.assets, "fonts/SFUI.ttf") }
            .getOrElse { Typeface.create("sans-serif", Typeface.NORMAL) }
        sf = t
        return t
    }

    /** Un Paint de texto con SF en ese peso (100 a 900) y alineado al centro. */
    fun paint(ctx: Context, tamanoPt: Float, peso: Int = 400, color: Int = 0xFF000000.toInt()): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = sf(ctx)
            textSize = tamanoPt
            this.color = color
            textAlign = Paint.Align.CENTER
            runCatching { fontVariationSettings = "'wght' $peso" }
        }
}

object Iconos {
    /** Ancho / alto del ícono original, para dibujarlo sin deformarlo. */
    fun proporcion(ctx: Context, nombre: String): Float = original(ctx, nombre)?.let { it.width.toFloat() / it.height } ?: 1f

    private val originales = HashMap<String, Bitmap?>()
    private val escalados = HashMap<String, Bitmap>()

    private fun original(ctx: Context, nombre: String): Bitmap? = synchronized(originales) {
        originales.getOrPut(nombre) {
            runCatching { ctx.assets.open("iconos/$nombre.png").use { BitmapFactory.decodeStream(it) } }.getOrNull()
        }
    }

    /**
     * Un ícono de `assets/iconos/<nombre>.png` (negro con transparencia, se tiñe al dibujarlo) de EXACTAMENTE ancho x alto
     * píxeles. Se achica de a mitades y con filtro: achicar de golpe una imagen de 400 px a 75 deja los bordes dentados.
     * Se dibuja después sin escalar, alineado al píxel.
     */
    fun de(ctx: Context, nombre: String, ancho: Int, alto: Int): Bitmap? {
        val clave = "$nombre@${ancho}x$alto"
        synchronized(escalados) { escalados[clave]?.let { return it } }
        var b = original(ctx, nombre) ?: return null
        while (b.width / 2 >= ancho && b.height / 2 >= alto) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        if (b.width != ancho || b.height != alto) b = Bitmap.createScaledBitmap(b, ancho, alto, true)
        synchronized(escalados) { escalados[clave] = b }
        return b
    }
}
