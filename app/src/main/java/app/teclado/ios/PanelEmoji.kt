package app.teclado.ios

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.OverScroller
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Emoji(val c: String, val f: String, val nombre: String, val nombreEn: String, val variantes: List<Emoji>) {
    /** El nombre en español e inglés, en minúsculas y sin acentos, para buscar. */
    val clave: String by lazy { DatosEmoji.normalizar("$nombre $nombreEn") }
}

class CategoriaEmoji(val id: String, val nombre: String, val tab: String, val emojis: List<Emoji>)

/** Los emojis de Apple (archivos .webp de 96 px en `assets/emoji`) y su orden y categorías (`assets/emoji.json`). */
object DatosEmoji {
    private const val PREFS = "teclado_emoji"
    private const val RECIENTES = "recientes"
    private const val MAX_RECIENTES = 30

    /** «Más frecuentes» de fábrica: los del teclado de iOS, en el orden en que llenan las columnas. */
    private const val DE_FABRICA = "😂 ❤ 😍 😒 👌 ☺ 😊 😘 😭 😩 💕 😔 😏 😁 😳 👍 ✌ 😉 😌 💁 🙈 😎 🎶 👀 😑 😴 😄 😜 😋 👏"

    private val TABS = mapOf(
        "recents" to "tab_recientes", "people" to "tab_caras", "nature" to "tab_animales", "food" to "tab_comida",
        "activity" to "tab_actividad", "travel" to "tab_viajes", "objects" to "tab_objetos", "symbols" to "tab_simbolos",
        "flags" to "tab_banderas",
    )

    class Todo(val categorias: List<CategoriaEmoji>, val porArchivo: Map<String, Emoji>, val porTexto: Map<String, Emoji>)

    @Volatile private var cache: Todo? = null

    fun cargar(ctx: Context): Todo {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val json = JSONObject(ctx.assets.open("emoji.json").bufferedReader().use { it.readText() })
            val arr = json.getJSONArray("categories")
            val porArchivo = HashMap<String, Emoji>(5000)
            val porTexto = HashMap<String, Emoji>(5000)
            val cats = ArrayList<CategoriaEmoji>()
            fun leer(o: JSONObject): Emoji {
                val vs = o.optJSONArray("v")
                val variantes = if (vs == null) emptyList() else List(vs.length()) { leer(vs.getJSONObject(it)) }
                val e = Emoji(o.getString("c"), o.getString("f"), o.optString("n", ""), o.optString("ne", ""), variantes)
                porArchivo[e.f] = e
                porTexto[e.c.replace("\uFE0F", "")] = e
                return e
            }
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                val lista = o.optJSONArray("emojis")
                val emojis = if (lista == null) emptyList() else List(lista.length()) { leer(lista.getJSONObject(it)) }
                cats += CategoriaEmoji(id, o.optString("name_es", id), TABS[id] ?: "tab_caras", emojis)
            }
            return Todo(cats, porArchivo, porTexto).also { cache = it }
        }
    }

    fun recientes(ctx: Context): List<Emoji> {
        val t = cargar(ctx)
        val guardado = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(RECIENTES, null)
        val lista = if (guardado.isNullOrEmpty()) DE_FABRICA.split(" ").mapNotNull { t.porTexto[it.replace("\uFE0F", "")] }
        else guardado.split(",").mapNotNull { t.porArchivo[it] }
        return lista.take(MAX_RECIENTES)
    }

    fun normalizar(t: String): String =
        java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /**
     * Busca por nombre (español e inglés). Cada palabra escrita tiene que estar en el nombre; van primero los que
     * empiezan con lo escrito y los que lo tienen como comienzo de una palabra. Sin nada escrito, los más frecuentes.
     */
    fun buscar(ctx: Context, consulta: String): List<Emoji> {
        val tokens = normalizar(consulta).split(" ").filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return recientes(ctx)
        val resultado = ArrayList<Pair<Emoji, Int>>()
        for (cat in cargar(ctx).categorias) {
            if (cat.id == "recents") continue
            for (e in cat.emojis) {
                val k = e.clave
                var puntos = 0
                var todos = true
                for (t in tokens) {
                    val i = k.indexOf(t)
                    if (i < 0) { todos = false; break }
                    puntos += if (i == 0) 4 else if (k[i - 1] == ' ') 3 else 1
                }
                if (todos) resultado += e to puntos
            }
        }
        return resultado.sortedByDescending { it.second }.take(80).map { it.first }
    }

    fun usar(ctx: Context, e: Emoji): List<Emoji> {
        val nueva = (listOf(e) + recientes(ctx).filter { it.f != e.f }).take(MAX_RECIENTES)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(RECIENTES, nueva.joinToString(",") { it.f }).apply()
        return nueva
    }
}

/** Las imágenes de los emojis: se cargan de a poco, en segundo plano, y las últimas quedan en memoria. */
object ImagenesEmoji {
    private val cache = object : LruCache<String, Bitmap>(700) {}
    private val ejecutor = Executors.newFixedThreadPool(2)
    private val cargando = HashSet<String>()

    /** La imagen si ya está; si no, la pide y avisa con [alCargar] cuando llegue (devuelve null mientras tanto). */
    fun obtener(ctx: Context, f: String, alCargar: () -> Unit): Bitmap? {
        cache.get(f)?.let { return it }
        synchronized(cargando) { if (!cargando.add(f)) return null }
        val app = ctx.applicationContext
        ejecutor.execute {
            val bmp = runCatching { app.assets.open("emoji/$f.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull()
            if (bmp != null) cache.put(f, bmp)
            synchronized(cargando) { cargando.remove(f) }
            alCargar()
        }
        return null
    }
}

/**
 * El teclado de emojis: un buscador arriba, secciones que se deslizan de costado (5 filas), «Más frecuentes» primero,
 * pestañas de categoría abajo, ABC para volver y borrar. Medido sobre el de iOS 27 (390 pt de ancho).
 */
class PanelEmoji(ctx: Context, private val escucha: Escucha) : View(ctx), PiezaDeVidrio {

    interface Escucha {
        fun emoji(texto: String)
        fun borrar()
        fun borrarMantenido(veces: Int)
        fun letras()
        fun buscar()
    }

    private companion object {
        const val ALTO_CONTENIDO = 309f
        const val PILDORA_X = 9.1f
        const val PILDORA_Y = 7f
        const val PILDORA_W = 371.7f
        const val PILDORA_H = 39.8f

        const val COL_0 = 10.2f
        const val PASO_COL = 45.9f
        const val GAP_SECCION = 14.6f
        const val FILA_0 = 79.4f
        const val PASO_FILA = 38.5f
        const val FILAS = 5
        const val TAM_EMOJI = 31.7f
        const val BASE_ENCABEZADO = 69f

        const val TAB_X_0 = 66f
        const val TAB_PASO = 32.4f
        const val TAB_Y = 289f
        const val TAB_ALTO = 16f
        const val TAB_CIRCULO = 29.5f

        const val ABC_X = 27f
        const val BORRAR_X = 366.7f

    }

    private class Seccion(val cat: CategoriaEmoji, val x0: Float, val columnas: Int)

    private var s = 1f
    private var tema = Tema(esOscuro(), Ajustes.leerTinte(ctx))
    private val datos = DatosEmoji.cargar(ctx)
    private var secciones: List<Seccion> = emptyList()
    private var ancho = 0f
    private var scroll = 0f

    private val handler = Handler(Looper.getMainLooper())
    private val rueda = OverScroller(ctx)
    private var velocidad: VelocityTracker? = null

    private var radioPantallaPx = Medidas.RADIO_PANTALLA_POR_DEFECTO

    /** El panel no necesita aire sobre la tarjeta: el popup de tonos cabe adentro. */
    override val topeTarjetaPx get() = 0

    /** El vidrio real de la tarjeta (captura de la app de atrás + shader de SYB), si el servicio de accesibilidad está activado. */
    private val vidrio = VidrioReal(this)
    private val vidrioPrendido get() = Ajustes.leer(context, Ajustes.VIDRIO_REAL)
    private val vidrioListo get() = vidrioPrendido && vidrio.listo()

    override fun alFondoListo() { actualizarBlur(); invalidate() }

    private val pCaja = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pTrazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pBmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pIcono = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pEncabezado = Fuentes.paint(ctx, 12.5f, 600).apply { textAlign = Paint.Align.LEFT; letterSpacing = 0.04f }
    private val pBuscar = Fuentes.paint(ctx, 17f).apply { textAlign = Paint.Align.LEFT }
    private val pAbc = Fuentes.paint(ctx, 17f)
    private val rect = RectF()
    private val camino = Path()

    // Toque en curso
    private var inicioX = 0f
    private var inicioY = 0f
    private var ultimoX = 0f
    private var zona = Zona.NADA
    private var moviendo = false
    private var pulsado: Emoji? = null
    private var tonos: List<Emoji>? = null
    private var tonoX = 0f
    private var tonoElegido = -1
    private var tonoY = 0f
    private var repeticiones = 0
    private var repetir: Runnable? = null
    private var largo: Runnable? = null

    private enum class Zona { NADA, BUSCADOR, GRILLA, PESTANAS, ABC, BORRAR }

    init { reiniciar() }

    private fun esOscuro() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val formaBlur = Path()

    private fun actualizarBlur() {
        if (width <= 0 || height <= 0) return
        // Con el vidrio real la tarjeta ya trae su difuminado (sale de la captura): no se le suma el de Samsung.
        if (!Ajustes.leer(context, Ajustes.BLUR) || vidrioListo) { BlurSamsung.quitar(this); return }
        val rs = Medidas.RADIO_SUPERIOR * s
        val ri = radioPantallaPx
        formaBlur.reset()
        formaBlur.addRoundRect(
            RectF(0f, 0f, width.toFloat(), height.toFloat()),
            floatArrayOf(rs, rs, rs, rs, ri, ri, ri, ri), Path.Direction.CW,
        )
        BlurSamsung.aplicar(this, formaBlur, Ajustes.RADIO_BLUR)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        actualizarBlur()
        if (vidrioPrendido) vidrio.pedir(true)
    }

    /** Se llama cada vez que se abre: vuelve a «Más frecuentes» y relee los recientes y el tema. */
    fun reiniciar() {
        tema = Tema(esOscuro(), Ajustes.leerTinte(context))
        if (vidrioPrendido) vidrio.pedir(true)
        armar(DatosEmoji.recientes(context))
        scroll = 0f
        rueda.forceFinished(true)
        invalidate()
    }

    private fun armar(recientes: List<Emoji>) {
        val cats = datos.categorias.map { if (it.id == "recents") CategoriaEmoji(it.id, it.nombre, it.tab, recientes) else it }
        var x = COL_0
        val lista = ArrayList<Seccion>()
        for (c in cats) {
            val cols = max(1, ceil(c.emojis.size / FILAS.toDouble()).toInt())
            lista += Seccion(c, x, cols)
            x += cols * PASO_COL + GAP_SECCION
        }
        secciones = lista
        ancho = x - GAP_SECCION + COL_0
    }

    private fun maximoScroll() = max(0f, ancho - Medidas.ANCHO)

    private fun altoTarjetaPt() = ALTO_CONTENIDO + Medidas.ABAJO_MINIMO

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        s = w / Medidas.ANCHO
        setMeasuredDimension(w, (altoTarjetaPt() * s).roundToInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val r = rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius
            if (r != null && r > 0) radioPantallaPx = r.toFloat()
        }
        actualizarBlur()
    }

    /* ── dibujo ───────────────────────────────────────────────────────── */

    override fun onDraw(canvas: Canvas) {
        // El vidrio real se dibuja en píxeles, antes de pasar a puntos de iOS.
        val real = vidrioPrendido &&
            vidrio.dibujar(canvas, width.toFloat(), 0f, height.toFloat(), Medidas.RADIO_SUPERIOR * s, radioPantallaPx, tema.oscuro, tema.tinte, s)
        canvas.save()
        canvas.scale(s, s)
        dibujarTarjeta(canvas, real)
        dibujarBuscador(canvas)
        dibujarGrilla(canvas)
        dibujarPestanas(canvas)
        dibujarTonos(canvas)
        canvas.restore()
    }

    private fun dibujarTarjeta(c: Canvas, real: Boolean) {
        val bajo = altoTarjetaPt()
        rect.set(0f, 0f, Medidas.ANCHO, bajo)
        val rs = Medidas.RADIO_SUPERIOR
        val ri = radioPantallaPx / s
        camino.reset()
        camino.addRoundRect(rect, floatArrayOf(rs, rs, rs, rs, ri, ri, ri, ri), Path.Direction.CW)
        if (real) return   // el vidrio real ya trae la cara, el canto y el hilo
        pCaja.style = Paint.Style.FILL
        pCaja.color = tema.tarjeta
        c.drawPath(camino, pCaja)
        pTrazo.strokeWidth = 0.67f
        pTrazo.shader = LinearGradient(
            0f, 0f, 0f, bajo,
            intArrayOf(tema.canto, 0, 0, (tema.canto and 0x00FFFFFF) or 0x30000000),
            floatArrayOf(0f, 0.10f, 0.9f, 1f), Shader.TileMode.CLAMP,
        )
        c.save(); c.clipPath(camino); c.drawPath(camino, pTrazo); c.restore()
        pTrazo.shader = null
    }

    private fun dibujarBuscador(c: Canvas) {
        rect.set(PILDORA_X, PILDORA_Y, PILDORA_X + PILDORA_W, PILDORA_Y + PILDORA_H)
        VidrioSyb.pieza(c, rect, PILDORA_H / 2f, tema.oscuro, tema.tinte)
        icono(c, "magnifyingglass", 37f, PILDORA_Y + PILDORA_H / 2f, 17f, tema.marcador)
        pBuscar.color = tema.marcador
        c.drawText("Buscar emoji", 53f, PILDORA_Y + PILDORA_H / 2f + 6f, pBuscar)
    }

    private fun dibujarGrilla(c: Canvas) {
        c.save()
        // La grilla se recorta a la tarjeta (esquinas redondeadas) y a su franja: nada se sale del borde al deslizar.
        c.clipPath(camino)
        c.clipRect(0f, 48f, Medidas.ANCHO, 270f)
        for ((i, sec) in secciones.withIndex()) {
            val izq = sec.x0 - scroll
            val der = izq + sec.columnas * PASO_COL
            if (der < -10f || izq > Medidas.ANCHO + 10f) continue
            // Encabezado: se queda a la izquierda mientras la sección está a la vista.
            val siguiente = secciones.getOrNull(i + 1)?.x0?.minus(scroll) ?: Float.MAX_VALUE
            pEncabezado.color = tema.encabezado
            val texto = sec.cat.nombre.uppercase()
            val anchoTexto = pEncabezado.measureText(texto)
            val xTexto = min(max(izq, COL_0), siguiente - GAP_SECCION - anchoTexto).coerceAtLeast(izq.coerceAtMost(COL_0))
            c.drawText(texto, xTexto, BASE_ENCABEZADO, pEncabezado)

            val desde = max(0, ((-izq - PASO_COL) / PASO_COL).toInt())
            val hasta = min(sec.columnas - 1, ((Medidas.ANCHO - izq) / PASO_COL).toInt())
            for (col in desde..hasta) {
                for (fila in 0 until FILAS) {
                    val idx = col * FILAS + fila
                    val e = sec.cat.emojis.getOrNull(idx) ?: break
                    val x = izq + col * PASO_COL
                    val y = FILA_0 + fila * PASO_FILA
                    if (pulsado === e) {
                        pCaja.color = tema.pestanaSeleccionada
                        pCaja.alpha = 120
                        rect.set(x - 7f, y - 3f, x + TAM_EMOJI + 7f, y + TAM_EMOJI + 3f)
                        c.drawRoundRect(rect, 9f, 9f, pCaja)
                        pCaja.alpha = 255
                    }
                    imagen(e.f)?.let {
                        rect.set(x, y, x + TAM_EMOJI, y + TAM_EMOJI)
                        c.drawBitmap(it, null, rect, pBmp)
                    }
                }
            }
        }
        c.restore()
    }

    private fun seccionActual(): Int {
        var r = 0
        for ((i, sec) in secciones.withIndex()) if (sec.x0 - scroll <= 40f) r = i
        return r
    }

    private fun dibujarPestanas(c: Canvas) {
        val actual = seccionActual()
        for ((i, sec) in secciones.withIndex()) {
            val cx = TAB_X_0 + i * TAB_PASO
            if (i == actual) {
                pCaja.color = tema.pestanaSeleccionada
                c.drawCircle(cx, TAB_Y, TAB_CIRCULO / 2f, pCaja)
            }
            icono(c, sec.cat.tab, cx, TAB_Y, TAB_ALTO, if (i == actual) tema.texto else tema.pestana)
        }
        pAbc.color = tema.texto
        c.drawText("ABC", ABC_X, TAB_Y + 6f, pAbc)
        icono(c, "delete_left", BORRAR_X, TAB_Y, Medidas.ICONO_BORRAR_H, tema.texto, ancho = Medidas.ICONO_BORRAR_W)
    }

    private fun dibujarTonos(c: Canvas) {
        val lista = tonos ?: return
        val n = lista.size
        val w = n * Medidas.ACENTO_CELDA + 2 * Medidas.ACENTO_RELLENO
        val x = (tonoX - w / 2f).coerceIn(2f, Medidas.ANCHO - w - 2f)
        val y = tonoY
        rect.set(x, y, x + w, y + 54f)
        pCaja.color = tema.acentosFondo
        pCaja.setShadowLayer(6f, 0f, 2f, tema.sombra)
        c.drawRoundRect(rect, Medidas.BURBUJA_RADIO, Medidas.BURBUJA_RADIO, pCaja)
        pCaja.clearShadowLayer()
        for (i in 0 until n) {
            val cx = x + Medidas.ACENTO_RELLENO + i * Medidas.ACENTO_CELDA + Medidas.ACENTO_CELDA / 2f
            if (i == tonoElegido) {
                pCaja.color = tema.acentosSeleccion
                rect.set(cx - Medidas.ACENTO_CELDA / 2f, y + 5f, cx + Medidas.ACENTO_CELDA / 2f, y + 49f)
                c.drawRoundRect(rect, 9f, 9f, pCaja)
            }
            imagen(lista[i].f)?.let {
                rect.set(cx - TAM_EMOJI / 2f - 1f, y + 27f - TAM_EMOJI / 2f, cx + TAM_EMOJI / 2f + 1f, y + 27f + TAM_EMOJI / 2f)
                c.drawBitmap(it, null, rect, pBmp)
            }
        }
    }

    /** Ícono sin deformar: [alto] pt de alto, o [ancho] pt de ancho si se pide. */
    private fun icono(c: Canvas, nombre: String, cx: Float, cy: Float, alto: Float, color: Int, ancho: Float? = null) {
        val prop = Iconos.proporcion(context, nombre)
        val wPt = ancho ?: (alto * prop)
        val wp = (wPt * s).roundToInt().coerceAtLeast(1)
        val hp = (alto * s).roundToInt().coerceAtLeast(1)
        val bmp = Iconos.de(context, nombre, wp, hp) ?: return
        pIcono.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        val izq = (cx * s - wp / 2f).roundToInt().toFloat()
        val arr = (cy * s - hp / 2f).roundToInt().toFloat()
        c.save()
        c.scale(1f / s, 1f / s)
        c.drawBitmap(bmp, izq, arr, pIcono)
        c.restore()
    }

    private fun imagen(f: String): Bitmap? = ImagenesEmoji.obtener(context, f) { postInvalidate() }

    /* ── toques ───────────────────────────────────────────────────────── */

    private fun haptica() { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    private fun zonaDe(x: Float, y: Float): Zona = when {
        y < 48f -> Zona.BUSCADOR
        y in 262f..316f && x < 52f -> Zona.ABC
        y in 262f..316f && x > 330f -> Zona.BORRAR
        y in 262f..316f -> Zona.PESTANAS
        y in 48f..262f -> Zona.GRILLA
        else -> Zona.NADA
    }

    private fun emojiEn(x: Float, y: Float): Pair<Emoji, Float>? {
        val fila = ((y - (FILA_0 - 3.4f)) / PASO_FILA).toInt()
        if (y < FILA_0 - 3.4f || fila !in 0 until FILAS) return null
        for (sec in secciones) {
            val rel = x + scroll - sec.x0 + (PASO_COL - TAM_EMOJI) / 2f
            if (rel < 0f || rel >= sec.columnas * PASO_COL) continue
            val col = (rel / PASO_COL).toInt()
            val e = sec.cat.emojis.getOrNull(col * FILAS + fila) ?: return null
            return e to (sec.x0 + col * PASO_COL - scroll + TAM_EMOJI / 2f)
        }
        return null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x / s
        val y = e.y / s
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                rueda.forceFinished(true)
                velocidad?.recycle(); velocidad = VelocityTracker.obtain(); velocidad?.addMovement(e)
                inicioX = x; inicioY = y; ultimoX = x
                moviendo = false
                zona = zonaDe(x, y)
                when (zona) {
                    Zona.GRILLA -> {
                        val par = emojiEn(x, y)
                        pulsado = par?.first
                        if (par != null && par.first.variantes.isNotEmpty()) programarTonos(par.first, par.second, y)
                    }
                    Zona.BORRAR -> { escucha.borrar(); haptica(); programarRepeticion() }
                    else -> Unit
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                velocidad?.addMovement(e)
                if (tonos != null) {
                    val n = tonos!!.size
                    val w = n * Medidas.ACENTO_CELDA + 2 * Medidas.ACENTO_RELLENO
                    val x0 = (tonoX - w / 2f).coerceIn(2f, Medidas.ANCHO - w - 2f)
                    val nuevo = ((x - x0 - Medidas.ACENTO_RELLENO) / Medidas.ACENTO_CELDA).toInt().coerceIn(0, n - 1)
                    if (nuevo != tonoElegido) { tonoElegido = nuevo; haptica(); invalidate() }
                } else if (zona == Zona.GRILLA) {
                    if (!moviendo && abs(x - inicioX) > 8f) {
                        moviendo = true
                        largo?.let { handler.removeCallbacks(it) }
                        pulsado = null
                    }
                    if (moviendo) {
                        scroll = (scroll - (x - ultimoX)).coerceIn(0f, maximoScroll())
                        invalidate()
                    }
                }
                ultimoX = x
            }
            MotionEvent.ACTION_UP -> {
                velocidad?.addMovement(e)
                largo?.let { handler.removeCallbacks(it) }
                repetir?.let { handler.removeCallbacks(it) }
                val t = tonos
                if (t != null) {
                    t.getOrNull(tonoElegido)?.let { poner(it) }
                    tonos = null
                } else when (zona) {
                    Zona.GRILLA -> if (moviendo) lanzar() else emojiEn(x, y)?.first?.let { poner(it) }
                    Zona.PESTANAS -> {
                        val i = ((x - TAB_X_0 + TAB_PASO / 2f) / TAB_PASO).toInt()
                        if (i in secciones.indices) irA(i)
                    }
                    Zona.ABC -> escucha.letras()
                    Zona.BUSCADOR -> escucha.buscar()
                    else -> Unit
                }
                pulsado = null
                velocidad?.recycle(); velocidad = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                largo?.let { handler.removeCallbacks(it) }
                repetir?.let { handler.removeCallbacks(it) }
                tonos = null; pulsado = null
                velocidad?.recycle(); velocidad = null
                invalidate()
            }
        }
        return true
    }

    private fun poner(e: Emoji) {
        escucha.emoji(e.c)
        haptica()
        // Los recientes se reordenan al cerrar el panel (así no se mueve la grilla mientras se toca).
        DatosEmoji.usar(context, e)
    }

    private fun programarTonos(e: Emoji, cx: Float, y: Float) {
        val r = Runnable {
            if (moviendo) return@Runnable
            tonos = listOf(e) + e.variantes
            tonoX = cx
            tonoY = max(2f, y - 75f)
            tonoElegido = 0
            pulsado = null
            haptica()
            invalidate()
        }
        largo = r
        handler.postDelayed(r, 375L)
    }

    private fun programarRepeticion() {
        repeticiones = 0
        val r = object : Runnable {
            override fun run() {
                repeticiones++
                val palabra = repeticiones > 20
                if (palabra) escucha.borrarMantenido(repeticiones) else escucha.borrar()
                handler.postDelayed(this, if (palabra) 350L else 100L)
            }
        }
        repetir = r
        handler.postDelayed(r, 500L)
    }

    private fun irA(i: Int) {
        val destino = (secciones[i].x0 - COL_0).coerceIn(0f, maximoScroll())
        rueda.forceFinished(true)
        rueda.startScroll((scroll * 100).roundToInt(), 0, ((destino - scroll) * 100).roundToInt(), 0, 380)
        postInvalidateOnAnimation()
    }

    private fun lanzar() {
        val v = velocidad ?: return
        v.computeCurrentVelocity(1000)
        val vx = -v.xVelocity / s
        rueda.fling((scroll * 100).roundToInt(), 0, (vx * 100).roundToInt(), 0, 0, (maximoScroll() * 100).roundToInt(), 0, 0)
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (rueda.computeScrollOffset()) {
            scroll = (rueda.currX / 100f).coerceIn(0f, maximoScroll())
            postInvalidateOnAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        largo?.let { handler.removeCallbacks(it) }
        repetir?.let { handler.removeCallbacks(it) }
        super.onDetachedFromWindow()
    }
}
