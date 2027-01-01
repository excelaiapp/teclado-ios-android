package app.teclado.ios

import android.content.Context
import android.content.res.Configuration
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
import android.os.SystemClock
import android.util.SparseArray
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * El teclado de iPhone, dibujado con Canvas en puntos de iOS (la vista escala por ancho / 390) a partir de las medidas
 * de [Medidas]. Arriba de la tarjeta hay un aire transparente donde salen la burbuja y los acentos de la fila 1.
 */
class TecladoView(ctx: Context, private val escucha: Escucha) : View(ctx), PiezaDeVidrio {

    interface Escucha {
        fun escribir(texto: String)
        fun borrar()
        fun borrarMantenido(veces: Int)
        fun retorno()
        fun cambiarIdioma()
        fun selectorDeTeclados()
        fun abrirEmoji()
        fun dictar()
        fun sugerencia(i: Int)
        fun moverCursor(pasos: Int)
        fun probabilidades(): ((String) -> Float)?
        fun mayusCambio(m: Mayus)
        fun dobleEspacio(): Boolean
        /** Se tocó el resultado número [indice] del buscador de emojis. */
        fun elegirResultado(indice: Int)

        /* «Borrar deslizando»: el texto que hay antes del cursor (null si no se puede), marcarlo, borrarlo o dejarlo como estaba. */
        fun contextoDeBorrado(): String?
        fun seleccionarAtras(unidades: Int)
        fun confirmarBorrado(unidades: Int)
        fun cancelarBorrado()
    }

    /* ── estado ───────────────────────────────────────────────────────── */

    var pantalla = Pantalla.LETRAS
        private set
    var mayus = Mayus.NO
        private set
    var idioma = "es"
        private set
    var retorno = Retorno.INTRO
        private set
    var retornoActivo = true
        private set
    var dictando = false
        set(v) { field = v; invalidate() }
    var sugerencias: List<String> = listOf("", "", "")
        set(v) { field = v; invalidate() }

    private var tema = Tema(esOscuro())
    private var teclas: List<Tecla> = emptyList()

    private var s = 1f
    private var navPx = 0f
    /** Radio de las esquinas de la pantalla, en px: la tarjeta de abajo sigue la curva del teléfono hasta el borde. */
    private var radioPantallaPx = Medidas.RADIO_PANTALLA_POR_DEFECTO

    /* ── modo «buscar emoji»: el campo flota sobre la tarjeta y los resultados van en la barra de sugerencias ── */
    private var busqueda = false
    val enBusqueda get() = busqueda
    var consulta = ""
        set(v) { field = v; invalidate() }
    var resultados: List<Emoji> = emptyList()
        set(v) { field = v; scrollRes = 0f; invalidate() }
    private var scrollRes = 0f

    /** Aire transparente sobre la tarjeta: 24 pt para las burbujas; 62 con el campo de búsqueda de emojis. */
    private val aire: Float get() = if (busqueda) Medidas.AIRE_BUSQUEDA else Medidas.AIRE_ARRIBA

    fun ponerBusqueda(activa: Boolean) {
        busqueda = activa
        consulta = ""
        resultados = emptyList()
        requestLayout()
        invalidate()
    }

    /** Arriba de la tarjeta, en px: lo que se le pasa al sistema como «contenido» del teclado. */
    override val topeTarjetaPx get() = (aire * s).roundToInt()

    /** El vidrio real de la tarjeta (captura de la app de atrás + shader de SYB). */
    private val vidrio = VidrioReal(this)

    private val handler = Handler(Looper.getMainLooper())

    /** Lo que la configuración tiene prendido y apagado. */
    private var aj: Ajustes.Foto = Ajustes.foto(ctx)

    fun ponerAjustes(f: Ajustes.Foto) {
        val otraDistribucion = aj.puntoYComa != f.puntoYComa || aj.numerosRapidos != f.numerosRapidos
        aj = f
        tema = Tema(esOscuro(), f.tinte)
        if (otraDistribucion) reconstruir()
        if (!f.borrarDeslizando && regla != null) terminarRegla(false)
        actualizarBlur()
        pedirFondo(true)
        invalidate()
    }

    /** ¿Se está dibujando el vidrio real (con la captura de la app de atrás)? */
    private val vidrioListo: Boolean get() = aj.vidrioReal && vidrio.listo()

    /** Pide una captura nueva de la app que está detrás, para el vidrio real (si hace falta y se puede). */
    fun pedirFondo(forzar: Boolean = false) { if (aj.vidrioReal) vidrio.pedir(forzar) }

    /** Llegó (o cambió) la captura de atrás: el vidrio real ya se puede dibujar. */
    override fun alFondoListo() { actualizarBlur(); invalidate() }

    private val formaBlur = Path()

    /** Desenfoca lo que hay detrás de la tarjeta (no del aire de arriba), con su misma forma de esquinas redondeadas. */
    private fun actualizarBlur() {
        if (width <= 0 || height <= 0) return
        if (!aj.blur) { BlurSamsung.quitar(this); return }
        val rs = Medidas.RADIO_SUPERIOR * s
        val ri = radioPantallaPx
        formaBlur.reset()
        // Con el vidrio real la tarjeta ya trae su propio difuminado (sale de la captura de atrás): no se le suma el de Samsung.
        if (!vidrioListo) formaBlur.addRoundRect(
            RectF(0f, aire * s, width.toFloat(), height.toFloat()),
            floatArrayOf(rs, rs, rs, rs, ri, ri, ri, ri), Path.Direction.CW,
        )
        // Con el buscador de emojis abierto, el campo que flota sobre la tarjeta también es vidrio desenfocado.
        if (busqueda) {
            formaBlur.addRoundRect(
                RectF(9.1f * s, 10f * s, (9.1f + 371.7f) * s, 50f * s), 20f * s, 20f * s, Path.Direction.CW,
            )
        }
        if (formaBlur.isEmpty) BlurSamsung.quitar(this) else BlurSamsung.aplicar(this, formaBlur, Ajustes.RADIO_BLUR)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        actualizarBlur()
        pedirFondo(true)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) pedirFondo(true)
    }

    private class Toque(val id: Int, var tecla: Tecla?, val inicio: Long) {
        var x = 0f
        var y = 0f
        var barra = -1
        var xInicioBarra = 0f
        var xAnterior = 0f
        var movioBarra = false
        var acentos: Acentos.Grupo? = null
        var opcion = -1
        var largo = false
        var cursor = false
        var xCursor = 0f
        var repeticiones = 0
        var repetir: Runnable? = null
        var tocoLargo: Runnable? = null
        var xIni = 0f
        var deslizando = false
        var sinRegla = false
    }

    private val toques = SparseArray<Toque>()
    private var ultimoShift = 0L

    /** La regla de «borrar deslizando», mientras el dedo la arrastra. */
    private class Regla(val texto: ReglaBorrado) {
        var desplazamiento = 0f
        var unidades = -1
        var caracteres = 0
    }
    private var regla: Regla? = null
    private val caminoPista = Path()

    companion object {
        /** Tiempo para el segundo toque del shift que bloquea las mayúsculas: 0,3 s, el de iOS (Shift.DOBLE_TOQUE_BLOQUEO_S). */
        const val VENTANA_DOBLE_SHIFT_MS = 300L
    }
    private var cursorActivo = false

    /* ── pinceles ─────────────────────────────────────────────────────── */

    private val pCaja = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pTrazo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pLetra = Fuentes.paint(ctx, Medidas.TAMANO_LETRA)
    private val pModo = Fuentes.paint(ctx, Medidas.TAMANO_MODO)
    private val pRetorno = Fuentes.paint(ctx, 17f)
    private val pSugerencia = Fuentes.paint(ctx, Medidas.TAMANO_SUGERENCIA)
    private val pBurbuja = Fuentes.paint(ctx, Medidas.TAMANO_BURBUJA)
    private val pAcento = Fuentes.paint(ctx, 26f)
    private val pIdioma = Fuentes.paint(ctx, 13f).apply { textAlign = Paint.Align.RIGHT; textScaleX = 0.66f }
    private val pIcono = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pBmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pCampo = Fuentes.paint(ctx, 17f).apply { textAlign = Paint.Align.LEFT }
    private val pNumero = Fuentes.paint(ctx, Medidas.TAMANO_NUMERO).apply { textAlign = Paint.Align.RIGHT }

    private val rect = RectF()
    private val camino = Path()

    init {
        reconstruir()
        setOnApplyWindowInsetsListener { _, insets ->
            val nav = if (android.os.Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            leerRadioDePantalla(insets)
            if (nav.toFloat() != navPx) { navPx = nav.toFloat(); requestLayout() }
            insets
        }
    }

    private fun leerRadioDePantalla(insets: WindowInsets?) {
        if (android.os.Build.VERSION.SDK_INT < 31 || insets == null) return
        val r = insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius
            ?: insets.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius
        if (r != null && r > 0 && r.toFloat() != radioPantallaPx) { radioPantallaPx = r.toFloat(); actualizarBlur(); invalidate() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        leerRadioDePantalla(rootWindowInsets)
    }

    private fun esOscuro() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /* ── lo que cambia la pantalla ────────────────────────────────────── */

    private fun reconstruir() {
        teclas = Distribucion.construir(pantalla, mayus != Mayus.NO, idioma, retorno, aj.puntoYComa, aj.numerosRapidos)
        invalidate()
    }

    fun ponerPantalla(p: Pantalla) { pantalla = p; reconstruir() }

    fun ponerMayus(m: Mayus) { if (mayus != m) { mayus = m; reconstruir() } }

    fun ponerIdioma(i: String) { idioma = i; reconstruir() }

    fun ponerRetorno(r: Retorno, activo: Boolean = true) { retorno = r; retornoActivo = activo; reconstruir() }

    fun actualizarTema() { tema = Tema(esOscuro(), aj.tinte); invalidate() }

    /* ── medidas ──────────────────────────────────────────────────────── */

    /** Alto de la tarjeta: las cuatro filas y, abajo, el margen (como mínimo el que pide la barra de navegación del teléfono). */
    private fun altoTarjetaPt() = Medidas.FIN_FILA_4 + max(Medidas.ABAJO_MINIMO, navPx / s + 8f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        s = w / Medidas.ANCHO
        val h = ((aire + altoTarjetaPt()) * s).roundToInt()
        setMeasuredDimension(w, h)
    }

    /* ── dibujo ───────────────────────────────────────────────────────── */

    override fun onDraw(canvas: Canvas) {
        // El vidrio real se dibuja en píxeles, antes de pasar a puntos de iOS.
        val real = aj.vidrioReal &&
            vidrio.dibujar(canvas, width.toFloat(), aire * s, height.toFloat(), Medidas.RADIO_SUPERIOR * s, radioPantallaPx, tema.oscuro, tema.tinte, s)
        canvas.save()
        canvas.scale(s, s)
        canvas.translate(0f, aire)

        dibujarTarjeta(canvas, real)
        if (busqueda) { dibujarCampoDeBusqueda(canvas); dibujarResultados(canvas) } else dibujarBarra(canvas)
        dibujarTeclas(canvas)

        for (i in 0 until toques.size()) {
            val t = toques.valueAt(i)
            val k = t.tecla ?: continue
            if (t.acentos != null) dibujarAcentos(canvas, t, k)
            else if (k.tipo == Tipo.LETRA && !cursorActivo && aj.burbuja) dibujarBurbuja(canvas, k)
        }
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
        pCaja.shader = null
        c.drawPath(camino, pCaja)
        // El canto del vidrio: un brillo fino arriba y abajo, nada en los costados.
        pTrazo.strokeWidth = 0.67f
        pTrazo.shader = LinearGradient(
            0f, 0f, 0f, bajo,
            intArrayOf(tema.canto, 0, 0, (tema.canto and 0x00FFFFFF) or 0x30000000),
            floatArrayOf(0f, 0.10f, 0.9f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.save()
        c.clipPath(camino)
        c.drawPath(camino, pTrazo)
        c.restore()
        pTrazo.shader = null
    }

    /** El campo «Buscar emoji», flotando sobre la tarjeta. */
    private fun dibujarCampoDeBusqueda(c: Canvas) {
        val y0 = -aire + 10f
        rect.set(9.1f, y0, 9.1f + 371.7f, y0 + 40f)
        VidrioSyb.pieza(c, rect, 20f, tema.oscuro, tema.tinte)
        icono(c, "magnifyingglass", 37f, y0 + 20f, 17f, 17f, tema.marcador)
        val base = y0 + 26f
        if (consulta.isEmpty()) {
            pCampo.color = tema.marcador
            c.drawText("Buscar emoji", 53f, base, pCampo)
        } else {
            pCampo.color = tema.texto
            c.drawText(consulta, 53f, base, pCampo)
            val w = pCampo.measureText(consulta)
            pCaja.color = 0xFF007AFF.toInt()
            c.drawRect(53f + w + 1f, y0 + 9f, 53f + w + 2.5f, y0 + 31f, pCaja)
        }
    }

    private fun maximoResultados() = max(0f, resultados.size * Medidas.PASO_RESULTADO + 20f - Medidas.ANCHO)

    /** Los emojis que coinciden, en fila y deslizables, en el lugar de las tres palabras sugeridas. */
    private fun dibujarResultados(c: Canvas) {
        c.save()
        // Se recorta con la forma de la tarjeta (esquinas de arriba redondeadas), no con un rectángulo: así, al deslizar,
        // los emojis de las puntas no se salen del borde redondeado.
        c.clipPath(camino)
        c.clipRect(0f, 2f, Medidas.ANCHO, Medidas.ALTO_BARRA)
        if (resultados.isEmpty()) {
            pSugerencia.color = tema.marcador
            if (consulta.isNotEmpty()) c.drawText("Sin resultados", Medidas.ANCHO / 2f, Medidas.DIVISOR_CENTRO_Y + 6f, pSugerencia)
        } else {
            val cy = Medidas.DIVISOR_CENTRO_Y
            for ((i, e) in resultados.withIndex()) {
                val x = 10f + i * Medidas.PASO_RESULTADO - scrollRes
                if (x < -Medidas.PASO_RESULTADO || x > Medidas.ANCHO) continue
                val bmp = ImagenesEmoji.obtener(context, e.f) { postInvalidate() } ?: continue
                rect.set(x, cy - Medidas.TAM_RESULTADO / 2f, x + Medidas.TAM_RESULTADO, cy + Medidas.TAM_RESULTADO / 2f)
                c.drawBitmap(bmp, null, rect, pBmp)
            }
        }
        c.restore()
    }

    private fun dibujarBarra(c: Canvas) {
        pCaja.color = tema.divisor
        for (x in floatArrayOf(Medidas.DIVISOR_1, Medidas.DIVISOR_2)) {
            val y0 = Medidas.DIVISOR_CENTRO_Y - Medidas.DIVISOR_ALTO / 2f
            c.drawRect(x - 0.25f, y0, x + 0.25f, y0 + Medidas.DIVISOR_ALTO, pCaja)
        }
        pSugerencia.color = tema.textoSugerencia
        val centros = floatArrayOf(65f, 195f, 325f)
        val base = Medidas.DIVISOR_CENTRO_Y + Medidas.TAMANO_SUGERENCIA * 0.705f / 2f
        for (i in 0 until 3) {
            val txt = sugerencias.getOrNull(i).orEmpty()
            if (txt.isNotEmpty()) c.drawText(txt, centros[i], base, pSugerencia)
        }
    }

    private fun apretada(k: Tecla): Boolean {
        for (i in 0 until toques.size()) if (toques.valueAt(i).tecla === k) return true
        return false
    }

    private fun dibujarTeclas(c: Canvas) {
        val conRegla = regla != null
        val y3 = Distribucion.yFila(2)
        for (k in teclas) {
            // Con la regla de «borrar deslizando» la fila de abajo de las letras (shift, z…m, borrar) se vuelve la regla.
            if (conRegla && abs(k.y - y3) < 0.5f) continue
            val ap = apretada(k)
            val fondo = when {
                k.tipo == Tipo.RETORNO && dictando -> if (ap) 0xFFCC2F26.toInt() else tema.dictando
                k.tipo == Tipo.RETORNO && retorno.prendido && retornoActivo -> if (ap) 0xFF0062CC.toInt() else tema.retornoPrendido
                k.tipo == Tipo.RETORNO && retorno.prendido && !retornoActivo -> tema.retornoApagado
                ap -> tema.teclaApretada
                else -> tema.tecla
            }
            pCaja.color = fondo
            rect.set(k.x, k.y, k.derecha, k.abajo)
            c.drawRoundRect(rect, Medidas.RADIO_TECLA, Medidas.RADIO_TECLA, pCaja)
            if (cursorActivo && (k.tipo == Tipo.LETRA || k.tipo == Tipo.SIMBOLO)) continue
            dibujarEtiqueta(c, k)
            val n = k.numero
            if (n != null && aj.numerosRapidos && !ap) {
                pNumero.color = tema.numeroRapido
                c.drawText(n, k.derecha - Medidas.MARGEN_NUMERO, k.y + Medidas.BASE_NUMERO, pNumero)
            }
        }
        if (conRegla) dibujarRegla(c)
    }

    /** La regla de «borrar deslizando»: la pista con sus marcas, la zona ya recorrida en rosa y la tecla de borrar hecha perilla roja. */
    private fun dibujarRegla(c: Canvas) {
        val r = regla ?: return
        val y = Distribucion.yFila(2)
        val h = Medidas.ALTO_TECLA
        val x0 = Medidas.MARGEN
        val x1 = Medidas.ANCHO - Medidas.MARGEN
        val xPerilla = x1 - Medidas.ANCHO_ESPECIAL - r.desplazamiento
        val centroPerilla = xPerilla + Medidas.ANCHO_ESPECIAL / 2f

        rect.set(x0, y, x1, y + h)
        caminoPista.reset()
        caminoPista.addRoundRect(rect, Medidas.RADIO_TECLA, Medidas.RADIO_TECLA, Path.Direction.CW)
        pCaja.style = Paint.Style.FILL
        pCaja.shader = null
        pCaja.color = tema.pista
        c.drawPath(caminoPista, pCaja)

        c.save()
        c.clipPath(caminoPista)
        pCaja.color = tema.barrido
        c.drawRect(centroPerilla, y, x1, y + h, pCaja)
        pTrazo.shader = null
        pTrazo.strokeWidth = 1.2f
        pTrazo.strokeCap = Paint.Cap.ROUND
        var mx = x0 + Medidas.PASO_MARCA
        var i = 0
        while (mx < x1 - 6f) {
            val medio = if (i % 5 == 0) 8f else 5.5f
            pTrazo.color = if (mx > centroPerilla) tema.marcaBarrida else tema.marca
            c.drawLine(mx, y + h / 2f - medio, mx, y + h / 2f + medio, pTrazo)
            mx += Medidas.PASO_MARCA
            i++
        }
        c.restore()

        rect.set(xPerilla, y, xPerilla + Medidas.ANCHO_ESPECIAL, y + h)
        pCaja.color = tema.perilla
        pCaja.setShadowLayer(5f, 0f, 1.5f, tema.sombra)
        c.drawRoundRect(rect, Medidas.RADIO_TECLA, Medidas.RADIO_TECLA, pCaja)
        pCaja.clearShadowLayer()
        icono(c, "delete_left", rect.centerX(), rect.centerY(), Medidas.ICONO_BORRAR_W, Medidas.ICONO_BORRAR_H, 0xFFFFFFFF.toInt())
    }

    private fun dibujarEtiqueta(c: Canvas, k: Tecla) {
        when (k.tipo) {
            Tipo.LETRA, Tipo.SIMBOLO -> {
                if (apretada(k) && k.tipo == Tipo.LETRA) return   // la burbuja la reemplaza
                pLetra.color = tema.texto
                c.drawText(k.etiqueta, k.cx, k.y + Medidas.BASE_LETRA, pLetra)
            }
            Tipo.MODO, Tipo.SIMBOLOS_NUMEROS -> {
                pModo.color = tema.texto
                c.drawText(k.etiqueta, k.cx, k.y + Medidas.BASE_MODO, pModo)
            }
            Tipo.SHIFT -> {
                val nombre = when (mayus) { Mayus.NO -> "shift"; Mayus.SI -> "shift_fill"; Mayus.BLOQ -> "capslock_fill" }
                icono(c, nombre, k.cx, k.cy, Medidas.ICONO_SHIFT_W, Medidas.ICONO_SHIFT_H, tema.texto)
            }
            Tipo.BORRAR -> icono(c, "delete_left", k.cx, k.cy, Medidas.ICONO_BORRAR_W, Medidas.ICONO_BORRAR_H, tema.texto)
            Tipo.EMOJI -> icono(c, "emoji_ios", k.cx, k.cy, Medidas.ICONO_EMOJI, Medidas.ICONO_EMOJI, tema.texto)
            Tipo.ESPACIO -> {
                pIdioma.color = tema.idioma
                c.drawText(k.etiqueta, k.derecha - 6.3f, k.y + 36.7f, pIdioma)
            }
            Tipo.RETORNO -> {
                val color = if (retorno.prendido && retornoActivo) tema.textoRetornoPrendido
                else if (retorno.prendido) tema.textoRetornoPrendido and 0x00FFFFFF or 0x66000000
                else tema.texto
                if (dictando) icono(c, "mic", k.cx, k.cy, Medidas.ICONO_MIC_W, Medidas.ICONO_MIC_H, tema.textoRetornoPrendido)
                else if (retorno == Retorno.BUSCAR) icono(c, "magnifyingglass", k.cx, k.cy, 20f, 20f, color)
                else {
                    pRetorno.color = color
                    c.drawText(k.etiqueta, k.cx, k.y + 27f, pRetorno)
                }
            }
            else -> Unit
        }
    }

    /** Dibuja el ícono sin escalar: del tamaño exacto en píxeles y alineado al píxel, así queda nítido. */
    private fun icono(c: Canvas, nombre: String, cx: Float, cy: Float, w: Float, h: Float, color: Int) {
        val wp = (w * s).roundToInt().coerceAtLeast(1)
        val hp = (h * s).roundToInt().coerceAtLeast(1)
        val bmp = Iconos.de(context, nombre, wp, hp) ?: return
        pIcono.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        val izq = (cx * s - wp / 2f).roundToInt().toFloat()
        val arr = ((cy + aire) * s - hp / 2f).roundToInt().toFloat()
        c.save()
        // Deshace el «puntos de iOS» del lienzo para pintar en píxeles de la pantalla.
        c.translate(0f, -aire)
        c.scale(1f / s, 1f / s)
        c.drawBitmap(bmp, izq, arr, pIcono)
        c.restore()
    }

    /** La burbuja que sube sobre la tecla apretada: blanca, de 56 x 62,3 pt, con la letra en grande. */
    private fun dibujarBurbuja(c: Canvas, k: Tecla) {
        val w = max(Medidas.BURBUJA_ANCHO, k.w + 23.7f)
        val x = (k.cx - w / 2f).coerceIn(2f, Medidas.ANCHO - w - 2f)
        val y = k.y - Medidas.BURBUJA_SEPARACION - Medidas.BURBUJA_ALTO
        rect.set(x, y, x + w, y + Medidas.BURBUJA_ALTO)
        pCaja.color = tema.burbuja
        pCaja.setShadowLayer(6f, 0f, 2f, tema.sombra)
        c.drawRoundRect(rect, Medidas.BURBUJA_RADIO, Medidas.BURBUJA_RADIO, pCaja)
        pCaja.clearShadowLayer()
        pBurbuja.color = tema.texto
        c.drawText(k.etiqueta, rect.centerX(), y + Medidas.BURBUJA_ALTO * 0.70f, pBurbuja)
    }

    private fun geometriaAcentos(k: Tecla, g: Acentos.Grupo): FloatArray {
        val n = g.opciones.size
        val ancho = n * Medidas.ACENTO_CELDA + 2 * Medidas.ACENTO_RELLENO
        val hacia = if (g.direccion.contains("left")) -1 else 1
        var x = if (hacia > 0) k.cx - Medidas.ACENTO_RELLENO - Medidas.ACENTO_CELDA / 2f
        else k.cx + Medidas.ACENTO_RELLENO + Medidas.ACENTO_CELDA / 2f - ancho
        x = x.coerceIn(2f, Medidas.ANCHO - ancho - 2f)
        return floatArrayOf(x, ancho, hacia.toFloat())
    }

    private fun dibujarAcentos(c: Canvas, t: Toque, k: Tecla) {
        val g = t.acentos ?: return
        val (x, ancho, hacia) = geometriaAcentos(k, g).let { Triple(it[0], it[1], it[2]) }
        val y = k.y - Medidas.BURBUJA_SEPARACION - Medidas.BURBUJA_ALTO
        rect.set(x, y, x + ancho, y + Medidas.BURBUJA_ALTO)
        pCaja.color = tema.acentosFondo
        pCaja.setShadowLayer(6f, 0f, 2f, tema.sombra)
        c.drawRoundRect(rect, Medidas.BURBUJA_RADIO, Medidas.BURBUJA_RADIO, pCaja)
        pCaja.clearShadowLayer()
        val n = g.opciones.size
        for (i in 0 until n) {
            // Con dirección izquierda la primera opción queda en el extremo derecho, sobre la tecla.
            val pos = if (hacia > 0) i else n - 1 - i
            val cx = x + Medidas.ACENTO_RELLENO + pos * Medidas.ACENTO_CELDA + Medidas.ACENTO_CELDA / 2f
            if (i == t.opcion) {
                pCaja.color = tema.acentosSeleccion
                rect.set(cx - Medidas.ACENTO_CELDA / 2f, y + 5f, cx + Medidas.ACENTO_CELDA / 2f, y + Medidas.BURBUJA_ALTO - 5f)
                c.drawRoundRect(rect, 9f, 9f, pCaja)
            }
            pAcento.color = tema.texto
            c.drawText(g.opciones[i], cx, y + Medidas.BURBUJA_ALTO * 0.64f, pAcento)
        }
    }

    /* ── toques ───────────────────────────────────────────────────────── */

    private fun haptica() { if (aj.vibracion) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                abajo(e.getPointerId(i), e.getX(i), e.getY(i), e.getTouchMajor(i) / 2f / s, e.eventTime / 1000.0)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                mover(e.getPointerId(i), e.getX(i), e.getY(i), e.getTouchMajor(i) / 2f / s, e.eventTime / 1000.0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                arriba(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_CANCEL -> cancelarTodo()
        }
        return true
    }

    private fun aPt(px: Float, py: Float) = floatArrayOf(px / s, py / s - aire)

    private fun terciaBarra(x: Float) = if (x < Medidas.DIVISOR_1) 0 else if (x < Medidas.DIVISOR_2) 1 else 2

    /** El motor táctil de iOS (ver [ModeloTactil]): elige la tecla con la geometría del toque y el lenguaje. */
    private fun elegir(x: Float, y: Float, radioPt: Float, tSeg: Double): Tecla? =
        ModeloTactil.elegir(x, y, radioPt, tSeg, teclas, "$pantalla/$idioma/$retorno/${aj.puntoYComa}/${aj.numerosRapidos}", escucha.probabilidades())

    private fun abajo(id: Int, px: Float, py: Float, radioPt: Float, tSeg: Double) {
        val (x, y) = aPt(px, py).let { it[0] to it[1] }
        val t = Toque(id, null, SystemClock.uptimeMillis())
        t.x = x; t.y = y; t.xIni = x
        toques.put(id, t)
        if (y < Medidas.ALTO_BARRA) {
            t.barra = terciaBarra(x)
            t.xInicioBarra = x
            t.xAnterior = x
            return
        }
        val k = elegir(x, y, radioPt, tSeg) ?: return
        t.tecla = k
        haptica()
        when (k.tipo) {
            Tipo.BORRAR -> {
                escucha.borrar()
                programarRepeticion(t)
            }
            // Los tiempos son los de iOS 27 (ToqueLargo y Trackpad en descompilado/Comportamiento.kt): 0,375 s por defecto,
            // 0,3 s la tecla del globo (acá, la del emoji, que cambia de idioma).
            Tipo.LETRA, Tipo.SIMBOLO -> if (grupoLargo(k) != null) programarToqueLargo(t, if (k.numero != null && aj.numerosRapidos) 300L else 375L)
            Tipo.ESPACIO -> if (aj.cursorEnEspacio) programarToqueLargo(t, 375L)
            // Mantener apretado el emoji cambia de idioma; mantener apretado el retorno prende el dictado.
            Tipo.EMOJI -> if (aj.idiomaLargo) programarToqueLargo(t, 300L)
            Tipo.RETORNO -> if (aj.dictadoLargo) programarToqueLargo(t, 375L)
            else -> Unit
        }
        invalidate()
    }

    /**
     * Lo que sale al mantener apretada una tecla: los acentos de la letra y, si están prendidos los números rápidos, el número de la
     * fila de arriba primero (queda elegido: soltar escribe el número).
     */
    private fun grupoLargo(k: Tecla): Acentos.Grupo? {
        val ac = if (aj.acentos) Acentos.de(k.etiqueta) else null
        val n = if (aj.numerosRapidos) k.numero else null
        if (n == null) return ac
        val opciones = ArrayList<String>()
        opciones += n
        if (ac != null) opciones += ac.opciones.filter { it != n }
        return Acentos.Grupo(ac?.direccion ?: "right", opciones)
    }

    private fun programarRepeticion(t: Toque) {
        val r = object : Runnable {
            override fun run() {
                if (toques.get(t.id) !== t) return
                t.repeticiones++
                // iOS (BorrarMantenido): primer retraso 0,5 s; 20 repeticiones de a un carácter cada 0,1 s y después de a una
                // palabra cada 0,35 s.
                val palabra = t.repeticiones > 20
                if (palabra) escucha.borrarMantenido(t.repeticiones) else escucha.borrar()
                handler.postDelayed(this, if (palabra) 350L else 100L)
            }
        }
        t.repetir = r
        handler.postDelayed(r, 500L)
    }

    private fun programarToqueLargo(t: Toque, ms: Long) {
        val r = Runnable {
            if (toques.get(t.id) !== t) return@Runnable
            val k = t.tecla ?: return@Runnable
            t.largo = true
            when (k.tipo) {
                Tipo.LETRA, Tipo.SIMBOLO -> {
                    val g = grupoLargo(k) ?: return@Runnable
                    t.acentos = g
                    t.opcion = 0
                    haptica()
                }
                Tipo.ESPACIO -> {
                    t.cursor = true
                    t.xCursor = t.x
                    cursorActivo = true
                    haptica()
                }
                Tipo.EMOJI -> { escucha.cambiarIdioma(); haptica() }
                Tipo.RETORNO -> { escucha.dictar(); haptica() }
                else -> Unit
            }
            invalidate()
        }
        t.tocoLargo = r
        handler.postDelayed(r, ms)
    }

    private fun mover(id: Int, px: Float, py: Float, radioPt: Float, tSeg: Double) {
        val t = toques.get(id) ?: return
        val (x, y) = aPt(px, py).let { it[0] to it[1] }
        t.x = x; t.y = y
        if (t.barra >= 0) {
            if (busqueda) {
                if (abs(x - t.xInicioBarra) > 8f) t.movioBarra = true
                if (t.movioBarra) { scrollRes = (scrollRes - (x - t.xAnterior)).coerceIn(0f, maximoResultados()); invalidate() }
                t.xAnterior = x
            }
            return
        }
        val k0 = t.tecla ?: return
        if (k0.tipo == Tipo.BORRAR) { moverBorrado(t, x); return }
        if (t.cursor) {
            val paso = 9f
            val n = ((x - t.xCursor) / paso).toInt()
            if (n != 0) { escucha.moverCursor(n); t.xCursor += n * paso }
            invalidate()
            return
        }
        val g = t.acentos
        if (g != null) {
            val geo = geometriaAcentos(k0, g)
            val n = g.opciones.size
            val col = ((x - geo[0] - Medidas.ACENTO_RELLENO) / Medidas.ACENTO_CELDA).toInt().coerceIn(0, n - 1)
            val nueva = if (geo[2] > 0) col else n - 1 - col
            if (nueva != t.opcion) { t.opcion = nueva; haptica(); invalidate() }
            return
        }
        // Deslizar de una letra a otra mueve la burbuja.
        if (k0.escribe) {
            val k = elegir(x, y, radioPt, tSeg)
            if (k != null && k !== k0 && k.escribe) {
                t.tecla = k
                t.tocoLargo?.let { handler.removeCallbacks(it) }
                if (grupoLargo(k) != null) programarToqueLargo(t, if (k.numero != null && aj.numerosRapidos) 300L else 375L)
                haptica()
                invalidate()
            }
        }
    }

    private fun arriba(id: Int, px: Float, py: Float) {
        val t = toques.get(id) ?: return
        val (x, y) = aPt(px, py).let { it[0] to it[1] }
        toques.remove(id)
        t.tocoLargo?.let { handler.removeCallbacks(it) }
        t.repetir?.let { handler.removeCallbacks(it) }

        if (t.barra >= 0) {
            if (busqueda) {
                if (!t.movioBarra) {
                    val i = ((x + scrollRes - 10f) / Medidas.PASO_RESULTADO).toInt()
                    if (i in resultados.indices) escucha.elegirResultado(i)
                }
            } else if (y < Medidas.ALTO_BARRA && terciaBarra(x) == t.barra) escucha.sugerencia(t.barra)
            invalidate()
            return
        }
        val k = t.tecla
        if (t.deslizando) { terminarRegla(true); invalidate(); return }
        if (t.cursor) {
            cursorActivo = false
            invalidate()
            return
        }
        if (k == null) { invalidate(); return }
        val g = t.acentos
        if (g != null && t.opcion in g.opciones.indices) {
            escribirTecla(g.opciones[t.opcion])
            invalidate()
            return
        }
        // Si fue un toque largo ya hizo lo suyo (idioma o dictado): al soltar no se abre el emoji ni se escribe un salto.
        if (t.largo && (k.tipo == Tipo.EMOJI || k.tipo == Tipo.RETORNO)) { invalidate(); return }
        when (k.tipo) {
            Tipo.LETRA, Tipo.SIMBOLO -> escribirTecla(k.salida)
            Tipo.ESPACIO -> if (!escucha.dobleEspacio()) escucha.escribir(" ")
            Tipo.RETORNO -> if (dictando) escucha.dictar() else if (retornoActivo) escucha.retorno()
            Tipo.SHIFT -> alternarShift()
            Tipo.MODO -> ponerPantalla(if (pantalla == Pantalla.LETRAS) Pantalla.NUMEROS else Pantalla.LETRAS)
            Tipo.SIMBOLOS_NUMEROS -> ponerPantalla(if (pantalla == Pantalla.NUMEROS) Pantalla.SIMBOLOS else Pantalla.NUMEROS)
            Tipo.EMOJI -> escucha.abrirEmoji()
            Tipo.BORRAR -> Unit
        }
        invalidate()
    }

    /**
     * «Borrar deslizando». Con borrar apretado, arrastrar a la izquierda (más de [Medidas.UMBRAL_REGLA] pt) abre la regla: el dedo
     * mueve la perilla y el texto que se va a borrar queda marcado en el campo. Se borra al soltar. Si se vuelve a la derecha, la
     * marca se achica; si se vuelve al principio, no se borra nada.
     */
    private fun moverBorrado(t: Toque, x: Float) {
        if (!aj.borrarDeslizando || busqueda || t.sinRegla) return
        val corrido = (t.xIni - x).coerceIn(0f, Medidas.ANCHO - 2 * Medidas.MARGEN - Medidas.ANCHO_ESPECIAL)
        var r = regla
        if (r == null) {
            if (t.xIni - x < Medidas.UMBRAL_REGLA) return
            val texto = escucha.contextoDeBorrado()
            if (texto == null) { t.sinRegla = true; return }
            t.repetir?.let { handler.removeCallbacks(it) }
            r = Regla(ReglaBorrado(texto))
            regla = r
            t.deslizando = true
            haptica()
        }
        r.desplazamiento = corrido
        val u = r.texto.unidad(corrido)
        if (u != r.unidades) {
            r.unidades = u
            val car = r.texto.caracteres(u)
            if (car != r.caracteres) {
                r.caracteres = car
                escucha.seleccionarAtras(r.texto.utf16(car))
                if (aj.vibracion) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        invalidate()
    }

    private fun terminarRegla(confirmar: Boolean) {
        val r = regla ?: return
        regla = null
        if (confirmar && r.caracteres > 0) escucha.confirmarBorrado(r.texto.utf16(r.caracteres)) else escucha.cancelarBorrado()
        invalidate()
    }

    private fun escribirTecla(texto: String) {
        ultimoShift = 0L   // escribir corta el «doble toque» del shift
        escucha.escribir(texto)
        if (mayus == Mayus.SI) { mayus = Mayus.NO; reconstruir(); escucha.mayusCambio(mayus) }
    }

    /**
     * Un toque prende o apaga el shift; dos toques seguidos bloquean las mayúsculas, SIN IMPORTAR de dónde se venga: si la
     * mayúscula estaba prendida sola (principio de oración), el primer toque la apaga y el segundo, dentro de la ventana,
     * la bloquea. Estando bloqueado, un toque lo suelta.
     */
    private fun alternarShift() {
        val ahora = SystemClock.uptimeMillis()
        val seguido = ahora - ultimoShift < VENTANA_DOBLE_SHIFT_MS
        val nuevo = when {
            mayus == Mayus.BLOQ -> Mayus.NO
            seguido -> Mayus.BLOQ
            mayus == Mayus.SI -> Mayus.NO
            else -> Mayus.SI
        }
        // Si quedó bloqueado, el próximo toque ya no cuenta como «seguido» del anterior.
        ultimoShift = if (nuevo == Mayus.BLOQ) 0L else ahora
        mayus = nuevo
        reconstruir()
        escucha.mayusCambio(nuevo)
    }

    private fun cancelarTodo() {
        for (i in 0 until toques.size()) {
            val t = toques.valueAt(i)
            t.tocoLargo?.let { handler.removeCallbacks(it) }
            t.repetir?.let { handler.removeCallbacks(it) }
        }
        toques.clear()
        cursorActivo = false
        if (regla != null) terminarRegla(false)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelarTodo()
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        actualizarTema()
    }
}
