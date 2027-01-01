package app.teclado.ios

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * El vidrio líquido de SYB, para una pieza chica sobre algo que no se puede leer.
 *
 * Es la versión «sin fondo que muestrear» de `VidrioLiquido` y `SuperficieLiquida` de SYB (syb-android, ui/theme): la que se
 * usa en Android 8 a 12 y en las piezas que viven adentro de lo que se graba. Un teclado no puede leer la app que tiene
 * detrás (otra ventana, otro proceso), así que acá no hay refracción ni difuminado; sí está todo lo demás, con los números
 * que SYB midió en el simulador de iOS 27 (30/10/2026): la cara (el velo), el canto (un brillo fino arriba y abajo), el hilo
 * oscuro de un píxel por fuera y la sombra de 32 capas.
 *
 * Las medidas están en dp de SYB; acá el lienzo va en puntos de iOS, que son casi lo mismo (390 pt contra 384 dp).
 */
object VidrioSyb {

    private const val CHICA = 64f
    private const val PANEL = 160f

    /** El brillo fino del filo y la cola, en cada modo (0–1). */
    internal fun brilloFino(oscuro: Boolean) = if (oscuro) 0.21f else 0.135f
    internal fun brilloCola(oscuro: Boolean) = if (oscuro) 0.06f else 0.043f
    internal const val CAIDA_FINA = 0.67f
    internal const val CAIDA_COLA = 2.9f
    /** El brillo de abajo, relativo al de arriba. */
    internal const val ABAJO = 0.85f

    /** La línea oscura de afuera: alfa y ancho (un píxel del iPhone). */
    internal fun hilo(oscuro: Boolean) = if (oscuro) 0.14f else 0.26f
    internal const val ANCHO_HILO = 0.38f

    private fun cuantoPanel(lado: Float) = ((lado - CHICA) / (PANEL - CHICA)).coerceIn(0f, 1f)

    private fun sombra(lado: Float, oscuro: Boolean): Float {
        val t = cuantoPanel(lado)
        val chica = if (oscuro) 0f else 0.012f
        return chica + (0.08f - chica) * t
    }

    private fun alcanceDeSombra(lado: Float) = 6f + 30f * cuantoPanel(lado)

    /** La recta (k, b) que lleva la cara de lo de fábrica a ese punto del deslizador de Liquid Glass (0 a 1). */
    internal fun relleno(oscuro: Boolean, tinte: Float): Pair<Float, Float> {
        val t = tinte.coerceIn(0f, 1f)
        return if (oscuro) {
            val a = (t - 0.5f).coerceAtLeast(0f)
            val gris = 0.25f * a
            (1f - a) to a * gris
        } else {
            val a = if (t <= 0.5f) 0.4f * t else 0.2f + 0.6f * (t - 0.5f)
            val k = (1f - a) / 0.8f
            k to (a - 0.2f * k)
        }
    }

    /**
     * El velo que imita la cara sin muestrear nada: sobre el fondo liso de la app da la misma cara que el iPhone (250 en
     * claro, 51 en oscuro). Es `VidrioLiquido.velo` de SYB, cuenta por cuenta.
     */
    fun velo(oscuro: Boolean, lado: Float, tinte: Float = 0.5f): Int {
        val t = cuantoPanel(lado)
        val (g, a) = if (oscuro) (0.281f + (0.21f - 0.281f) * t) to (0.60f + 0.20f * t)
        else (0.986f + (0.99f - 0.986f) * t) to (0.66f + 0.16f * t)
        val (k, b) = relleno(oscuro, tinte)
        val a2 = (1f - k * (1f - a)).coerceIn(0.05f, 1f)
        val g2 = ((k * a * g + b) / a2).coerceIn(0f, 1f)
        val canal = (g2 * 255f).roundToInt()
        val azul = if (oscuro) ((g2 + 0.004f).coerceAtMost(1f) * 255f).roundToInt() else canal
        return Color.argb((a2 * 255f).roundToInt(), canal, canal, azul)
    }

    private val camino = Path()
    private val trazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val cara = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val capa = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val marco = RectF()

    /**
     * Dibuja una pieza de vidrio en [r] con esquinas de [radio]: sombra, hilo, cara y canto, en ese orden.
     * @param tinte el deslizador de Liquid Glass de iOS 27 / SYB (0 más transparente, 1 más teñido; de fábrica 0,5).
     */
    fun pieza(c: Canvas, r: RectF, radio: Float, oscuro: Boolean, tinte: Float = 0.5f) {
        val lado = min(r.width(), r.height())
        val cuanto = cuantoPanel(lado)
        camino.reset()
        camino.addRoundRect(r, radio, radio, Path.Direction.CW)

        sombraDeVidrio(c, r, radio, sombra(lado, oscuro), alcanceDeSombra(lado), 1f + 3f * cuanto)

        // El hilo va ANTES de la cara: la mitad de adentro del trazo queda tapada y se ve la línea de un píxel por fuera.
        trazo.shader = null
        trazo.color = Color.argb((hilo(oscuro) * 255f).roundToInt(), 0, 0, 0)
        trazo.strokeWidth = ANCHO_HILO * 2f
        c.drawPath(camino, trazo)

        cara.color = velo(oscuro, lado, tinte)
        c.drawPath(camino, cara)

        // El canto: dos trazos con un degradado vertical |n_y|³, recortados a la forma.
        val rad = radio.coerceIn(1f, r.height() / 2f)
        c.save()
        c.clipPath(camino)
        trazo.strokeWidth = CAIDA_FINA * 2.4f
        trazo.shader = brocha(r, rad, brilloFino(oscuro) * 0.8f)
        c.drawPath(camino, trazo)
        trazo.strokeWidth = CAIDA_COLA * 2.4f
        trazo.shader = brocha(r, rad, brilloCola(oscuro))
        c.drawPath(camino, trazo)
        c.restore()
        trazo.shader = null
    }

    /** Degradado vertical del brillo: lleno arriba y apagándose con el cubo hacia el medio; abajo lo mismo, al 85 %. */
    private fun brocha(r: RectF, radio: Float, intensidad: Float): LinearGradient {
        val pasos = 8
        val h = r.height()
        val paradas = ArrayList<Pair<Float, Int>>()
        for (i in 0..pasos) {
            val a = (1f - i / pasos.toFloat()).pow(3)
            paradas += (radio * i / pasos / h) to Color.argb((intensidad * a * 255f).roundToInt().coerceIn(0, 255), 255, 255, 255)
        }
        for (i in pasos downTo 0) {
            val a = (1f - i / pasos.toFloat()).pow(3) * ABAJO
            paradas += ((h - radio * i / pasos) / h) to Color.argb((intensidad * a * 255f).roundToInt().coerceIn(0, 255), 255, 255, 255)
        }
        val orden = paradas.distinctBy { it.first }.sortedBy { it.first }
        return LinearGradient(
            0f, r.top, 0f, r.bottom,
            IntArray(orden.size) { orden[it].second }, FloatArray(orden.size) { orden[it].first.coerceIn(0f, 1f) },
            Shader.TileMode.CLAMP,
        )
    }

    /**
     * La sombra de SYB: 32 rectángulos redondeados cada vez más grandes y más flojos (con 12 se ven aros, con 32 se funden),
     * con caída de campana, recortados por afuera de la pieza.
     */
    private fun sombraDeVidrio(c: Canvas, r: RectF, radio: Float, fuerza: Float, alcance: Float, bajada: Float) {
        if (fuerza <= 0.001f) return
        val pasos = 32
        val pesos = FloatArray(pasos) { exp(-3.2f * ((it + 1) / pasos.toFloat()).let { t -> t * t }) }
        val total = pesos.sum().coerceAtLeast(0.0001f)
        c.save()
        c.clipOutPath(camino)
        for (i in pasos downTo 1) {
            val extra = alcance * (i / pasos.toFloat())
            val alfa = fuerza * pesos[i - 1] / total
            capa.color = Color.argb((alfa * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
            marco.set(r.left - extra, r.top - extra + bajada, r.right + extra, r.bottom + extra + bajada)
            c.drawRoundRect(marco, radio + extra, radio + extra, capa)
        }
        c.restore()
    }
}
