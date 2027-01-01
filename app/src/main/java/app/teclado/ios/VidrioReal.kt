package app.teclado.ios

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * El vidrio líquido de SYB, con refracción, sobre la tarjeta del teclado.
 *
 * Es el mismo material de `VidrioLiquido` de SYB (syb-android, ui/theme), pieza por pieza y con los mismos números: lo de atrás
 * se mira más ADENTRO cerca del canto (el borde de una lupa, 1 − √(1 − (1 − t)²), banda de ¼ del lado corto hasta 20 y desvío de
 * la mitad hasta 60), se mezcla con una versión muy difuminada de sí mismo (en claro se queda con el más claro, en oscuro con el
 * más oscuro, al 92 %; el difuminado pesa 0,48 y 0,50), pasa por la curva de la cara, el deslizador de Liquid Glass y, encima, el
 * canto fino arriba y abajo. Las dos pasadas de SYB (refracción y cara) y la mezcla quedaron en un solo shader AGSL.
 *
 * Lo que cambia con SYB: allá lo de atrás es la propia app, que se graba en una capa; un teclado no puede leer la app que tiene
 * detrás (otra ventana, otro proceso). Acá lo de atrás sale de una CAPTURA de la ventana de la app, que saca el servicio de
 * accesibilidad [VidrioAccesibilidad] (`takeScreenshotOfWindow`, Android 14) sin el teclado encima. Si el servicio no está
 * activado o la captura falla, [listo] da false y el teclado se dibuja como antes (vidrio traslúcido + desenfoque de Samsung).
 *
 * La captura se recorta a la tarjeta y se achica de a mitades (como una pirámide): 1/8 hace de «lo nítido» (el de SYB para un
 * panel tiene sigma de 6 dp) y 1/32 de relleno difuminado (sigma de 15 dp).
 */
class VidrioReal(pieza: PiezaDeVidrio) {

    /** Lo de atrás, recortado a la tarjeta, en dos versiones: [nitido] a 1/8 y [suave] a 1/32 del tamaño. */
    private class Fondo(val nitido: Bitmap, val suave: Bitmap)

    private val pieza = WeakReference(pieza)
    init { synchronized(activas) { activas += WeakReference(this) } }
    @Volatile private var fondo: Fondo? = null
    @Volatile private var capturando = false
    private var ultima = 0L
    private var pendiente: Runnable? = null

    companion object {

    private const val TAG = "VidrioReal"

    private val ui = Handler(Looper.getMainLooper())
    private val ejecutor = Executors.newSingleThreadExecutor()

    /** Entre una captura y la siguiente, mientras sólo se escribe (lo de atrás casi no cambia): 2,5 s. Al abrir el teclado, sin espera. */
    private const val ENTRE_CAPTURAS_MS = 2500L
    private const val DEMORA_MINIMA_MS = 350L

    /**
     * Si lo de atrás se mueve (la app se desplaza, cambia): una captura cada 0,38 s como mucho. Android no deja sacar capturas de una
     * ventana más seguido que cada 0,33 s, así que ése es el techo: unas 2 o 3 por segundo.
     */
    private const val ENTRE_CAPTURAS_VIVO_MS = 380L

    /** Los vidrios que hay (el teclado y el panel de emojis): el servicio les avisa cuando algo se mueve detrás. */
    private val activas = ArrayList<WeakReference<VidrioReal>>()

    /** Lo llama el servicio de accesibilidad cuando la app de atrás se desplazó o cambió. */
    fun hayCambioAtras() {
        val vivas = synchronized(activas) {
            activas.removeAll { it.get() == null }
            activas.mapNotNull { it.get() }
        }
        for (v in vivas) ui.post { v.pedirEnVivo() }
    }

    /* ── el shader ────────────────────────────────────────────────────── */

    /*
      Una sola pasada, en píxeles de la vista. `fondo` es lo de atrás a 1/8 y `suave` a 1/32, los dos estirados a la tarjeta.
        d       distancia con signo a la tarjeta (negativa adentro), con una esquina distinta arriba y abajo
        n       la normal, del gradiente de d
        c       lo de atrás leído en el lugar refractado (cerca del canto se mira más adentro)
        F       lo de atrás muy difuminado, en su lugar de siempre
        cm      mezcla de c y F (blur_fill de Apple)
        col     la cara: a + b·l + c·l² sobre el brillo, conservando el color; la recta del deslizador; y el canto
    */
    private const val FUENTE = """
uniform shader fondo;
uniform shader suave;
uniform float4 caja;
uniform float4 radios;
uniform float banda;
uniform float desvio;
uniform float3 cara;
uniform float croma;
uniform float2 relleno;
uniform float4 canto;
uniform float abajo;
uniform float3 mezcla;

float radioEn(float2 p, float4 r) {
    if (p.y < 0.0) {
        return p.x < 0.0 ? r.x : r.y;
    }
    return p.x < 0.0 ? r.w : r.z;
}

float distCaja(float2 p, float2 b, float4 rr) {
    float r = radioEn(p, rr);
    float2 q = abs(p) - b + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;
}

half4 main(float2 coord) {
    float2 centro = (caja.xy + caja.zw) * 0.5;
    float2 b = (caja.zw - caja.xy) * 0.5;
    float2 p = coord - centro;
    float d = distCaja(p, b, radios);
    float cob = clamp(0.5 - d, 0.0, 1.0);
    if (cob <= 0.0) {
        return half4(0.0);
    }
    float prof = max(-d, 0.0);

    float e = 0.75;
    float2 g = float2(
        distCaja(p + float2(e, 0.0), b, radios) - distCaja(p - float2(e, 0.0), b, radios),
        distCaja(p + float2(0.0, e), b, radios) - distCaja(p - float2(0.0, e), b, radios));
    float2 n = g / max(length(g), 0.0001);

    float t = clamp(prof / max(banda, 1.0), 0.0, 1.0);
    float k = 1.0 - sqrt(max(1.0 - (1.0 - t) * (1.0 - t), 0.0));
    half3 c = fondo.eval(coord - n * (desvio * k)).rgb;
    half3 F = suave.eval(coord).rgb;

    half3 extremo = mezcla.y > 0.0 ? max(c, F) : min(c, F);
    float peso = mezcla.y + mezcla.z;
    half3 cm = half(1.0 - mezcla.x) * (half(peso) * extremo + half(1.0 - peso) * c) + half(mezcla.x) * F;

    half l = dot(cm, half3(0.2126, 0.7152, 0.0722));
    half3 col = half(cara.x) + half(cara.y) * l + half(cara.z) * l * l + half(croma) * (cm - l);
    col = col * half(relleno.x) + half(relleno.y);

    float lado = n.y < 0.0 ? 1.0 : abajo;
    float luz = canto.x * exp(-prof / canto.z) + canto.y * exp(-prof / canto.w);
    col += half(pow(abs(n.y), 3.0) * lado * luz);

    col = clamp(col, 0.0, 1.0);
    return half4(col * half(cob), half(cob));
}
"""

    private val programa: RuntimeShader? by lazy {
        if (Build.VERSION.SDK_INT < 33) null
        else runCatching { RuntimeShader(FUENTE) }
            .onFailure { Log.e(TAG, "el shader del vidrio no compiló: ${it.message}") }
            .getOrNull()
    }

    /** El servicio de accesibilidad está activado (sin él no hay capturas). */
    val servicioActivo: Boolean get() = VidrioAccesibilidad.instancia != null

    private val camino = Path()
    private val marco = RectF()
    private val matrizA = Matrix()
    private val matrizB = Matrix()
    private val pVidrio = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pHilo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    // Los números del panel de SYB (lado corto de 160 dp o más): la tarjeta del teclado mide unos 300.
    private val CARA_CLARO = floatArrayOf(0.533f, 0.585f, -0.122f)
    private val CARA_OSCURO = floatArrayOf(0.125f, 0.964f, -0.611f)

    }

    /* ── lo que usa la vista ──────────────────────────────────────────── */

    /** ¿Hay captura y shader? Si es false, la vista se dibuja como antes. */
    fun listo(): Boolean = Build.VERSION.SDK_INT >= 33 && fondo != null && programa != null

    /**
     * Pide una captura nueva de lo que hay detrás de [v]. Sale unos instantes después (el teclado todavía puede estar subiendo)
     * y, salvo que sea [forzar], no antes de [ENTRE_CAPTURAS_MS] de la anterior.
     */
    fun pedir(forzar: Boolean = false) {
        if (Build.VERSION.SDK_INT < 34 || VidrioAccesibilidad.instancia == null) return
        if (pendiente != null) return
        val desdeLaUltima = SystemClock.uptimeMillis() - ultima
        val espera = if (forzar) DEMORA_MINIMA_MS else max(DEMORA_MINIMA_MS, ENTRE_CAPTURAS_MS - desdeLaUltima)
        val r = Runnable { pendiente = null; capturar() }
        pendiente = r
        ui.postDelayed(r, espera)
    }

    /** Algo se movió detrás: otra captura pronto (sólo si esta vista se ve y el vidrio está prendido). */
    private fun pedirEnVivo() {
        val v = pieza.get() as? View ?: return
        if (!v.isShown || fondo == null && !v.isAttachedToWindow) return
        if (Build.VERSION.SDK_INT < 34 || VidrioAccesibilidad.instancia == null || pendiente != null) return
        val espera = max(60L, ENTRE_CAPTURAS_VIVO_MS - (SystemClock.uptimeMillis() - ultima))
        val r = Runnable { pendiente = null; capturar() }
        pendiente = r
        ui.postDelayed(r, espera)
    }

    private fun capturar() {
        val p = pieza.get() ?: return
        val v = p as View
        val servicio = VidrioAccesibilidad.instancia ?: return
        if (capturando) {
            // Todavía se está procesando la anterior: se vuelve a intentar enseguida, para no perder el último cambio.
            if (pendiente == null) {
                val r = Runnable { pendiente = null; capturar() }
                pendiente = r
                ui.postDelayed(r, 120L)
            }
            return
        }
        if (!v.isAttachedToWindow || !v.isShown || v.width <= 0) {
            Log.i(TAG, "captura saltada: capturando=$capturando visible=${v.isShown} ancho=${v.width}")
            return
        }
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val arriba = p.topeTarjetaPx
        val izq = loc[0]
        val arr = loc[1] + arriba
        val w = v.width
        val h = v.height - arriba
        if (w <= 0 || h <= 0) return
        val oscuro = (v.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        capturando = true
        val t0 = SystemClock.uptimeMillis()
        servicio.capturarApp(ejecutor) { cap ->
            var nuevo: Fondo? = null
            try {
                if (cap != null) nuevo = procesar(cap, izq, arr, w, h, oscuro)
                Log.i(TAG, "captura ${if (cap == null) "sin ventana o fallida" else "ok"}, fondo=${nuevo != null}, ${SystemClock.uptimeMillis() - t0} ms")
            } catch (e: Throwable) {
                Log.w(TAG, "no se pudo procesar la captura: $e")
            } finally {
                capturando = false
            }
            ui.post {
                ultima = SystemClock.uptimeMillis()
                if (nuevo != null) {
                    fondo = nuevo
                    pieza.get()?.alFondoListo()
                }
            }
        }
    }

    /** Recorta la captura a la tarjeta y arma las dos versiones achicadas de a mitades (con filtro: cada paso promedia 2 x 2). */
    private fun procesar(cap: VidrioAccesibilidad.Captura, izq: Int, arr: Int, w: Int, h: Int, oscuro: Boolean): Fondo? {
        val duro = Bitmap.wrapHardwareBuffer(cap.buffer, cap.espacio) ?: return null
        val blando = duro.copy(Bitmap.Config.ARGB_8888, false)
        duro.recycle()
        cap.buffer.close()
        blando ?: return null

        val base = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val lienzo = Canvas(base)
        // Si la ventana no llega hasta abajo (hay apps que se achican con el teclado), lo que falta queda del color liso del modo.
        lienzo.drawColor(if (oscuro) Color.BLACK else Color.WHITE)
        lienzo.drawBitmap(blando, (cap.izq - izq).toFloat(), (cap.arr - arr).toFloat(), null)
        blando.recycle()

        fun mitad(x: Bitmap, reciclar: Boolean): Bitmap {
            val y = Bitmap.createScaledBitmap(x, max(1, x.width / 2), max(1, x.height / 2), true)
            if (reciclar && y !== x) x.recycle()
            return y
        }
        val octavo = mitad(mitad(mitad(base, true), true), true)
        val treintaidosavo = mitad(mitad(octavo, false), true)
        return Fondo(octavo, treintaidosavo)
    }

    /* ── el dibujo ────────────────────────────────────────────────────── */

    /**
     * Dibuja la tarjeta de vidrio en píxeles de la vista: de [arriba] a [abajo], de punta a punta, con las esquinas de arriba de
     * [rs] y las de abajo de [ri] (las de la pantalla). @return false si todavía no hay captura (se dibuja el vidrio de siempre).
     */
    fun dibujar(
        c: Canvas, ancho: Float, arriba: Float, abajo: Float, rs: Float, ri: Float, oscuro: Boolean, tinte: Float, s: Float,
    ): Boolean {
        if (!listo()) return false
        val f = fondo ?: return false
        val p = programa ?: return false
        val alto = abajo - arriba
        if (alto <= 1f || ancho <= 1f) return false

        // Un cambio de tamaño de la tarjeta (otra barra de navegación, rotación) deja la captura vieja estirada: se pide otra.
        val lado = min(ancho, alto) / s

        marco.set(0f, arriba, ancho, abajo)
        camino.reset()
        camino.addRoundRect(marco, floatArrayOf(rs, rs, rs, rs, ri, ri, ri, ri), Path.Direction.CW)

        // El hilo oscuro de un píxel por fuera (va antes: la mitad de adentro del trazo la tapa la cara).
        pHilo.color = Color.argb((VidrioSyb.hilo(oscuro) * 255f).roundToInt(), 0, 0, 0)
        pHilo.strokeWidth = VidrioSyb.ANCHO_HILO * 2f * s
        c.drawPath(camino, pHilo)

        matrizA.setScale(ancho / f.nitido.width, alto / f.nitido.height)
        matrizA.postTranslate(0f, arriba)
        matrizB.setScale(ancho / f.suave.width, alto / f.suave.height)
        matrizB.postTranslate(0f, arriba)
        val nitido = BitmapShader(f.nitido, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
            setLocalMatrix(matrizA)
        }
        val suave = BitmapShader(f.suave, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
            setLocalMatrix(matrizB)
        }

        val banda = min(0.25f * lado, 20f) * s
        val desvio = min(0.5f * lado, 60f) * s
        val k = if (oscuro) CARA_OSCURO else CARA_CLARO
        val (rk, rb) = VidrioSyb.relleno(oscuro, tinte)
        p.setInputShader("fondo", nitido)
        p.setInputShader("suave", suave)
        p.setFloatUniform("caja", 0f, arriba, ancho, abajo)
        p.setFloatUniform("radios", rs, rs, ri, ri)
        p.setFloatUniform("banda", banda)
        p.setFloatUniform("desvio", desvio)
        p.setFloatUniform("cara", k[0], k[1], k[2])
        p.setFloatUniform("croma", if (oscuro) 1.03f else 0.94f)
        p.setFloatUniform("relleno", rk, rb)
        p.setFloatUniform(
            "canto",
            VidrioSyb.brilloFino(oscuro), VidrioSyb.brilloCola(oscuro), VidrioSyb.CAIDA_FINA * s, VidrioSyb.CAIDA_COLA * s,
        )
        p.setFloatUniform("abajo", VidrioSyb.ABAJO)
        // peso del difuminado, cuánto se queda con el más claro (claro) o con el más oscuro (oscuro).
        p.setFloatUniform("mezcla", if (oscuro) 0.50f else 0.48f, if (oscuro) 0f else 0.92f, if (oscuro) 0.92f else 0f)
        pVidrio.shader = p
        c.drawPath(camino, pVidrio)
        pVidrio.shader = null
        return true
    }
}

/** Una vista con tarjeta de vidrio (el teclado de letras y el panel de emojis): dónde empieza la tarjeta y qué hacer cuando llega la captura. */
interface PiezaDeVidrio {
    /** Cuánto aire transparente hay sobre la tarjeta, en px. */
    val topeTarjetaPx: Int

    /** Llegó (o cambió) la captura de la app de atrás. */
    fun alFondoListo()
}
