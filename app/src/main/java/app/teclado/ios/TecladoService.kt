package app.teclado.ios

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import java.util.concurrent.Executors

/**
 * El servicio del teclado: recibe lo que pasa en [TecladoView] y lo escribe en el campo, arma las tres sugerencias de arriba
 * y la mayúscula automática, y conecta el globo (idioma) y el micrófono (dictado).
 */
class TecladoService : InputMethodService(), TecladoView.Escucha, PanelEmoji.Escucha {

    private var vista: TecladoView? = null
    private var panel: PanelEmoji? = null
    private val ui = Handler(Looper.getMainLooper())
    private val ejecutor = Executors.newSingleThreadExecutor()

    private val idiomas = listOf("es", "en")
    private var iIdioma = 0
    private val lenguajes = HashMap<String, Lenguaje>()

    private var info: EditorInfo? = null
    private var sugerible = true
    @Volatile private var probSiguiente: Map<Char, Float> = emptyMap()
    private var correccion: String? = null
    /** La última autocorrección (palabra tipeada, corregida, lo que se escribió después), para deshacerla con borrar. */
    private var deshacer: Triple<String, String, String>? = null

    /** Buscador de emojis: lo que se escribe va al campo flotante y no al texto de la app. */
    private var buscandoEmoji = false
    private var consultaEmoji = ""
    private var ultimoEspacio = 0L
    private lateinit var dictado: Dictado

    /** «Borrar deslizando»: dónde estaba el cursor al empezar (índice absoluto en el campo, o -1) y si hay una regla abierta. */
    private var anclaBorrado = -1
    private var deslizandoBorrado = false
    private var selFin = -1

    /** Los ajustes de la configuración, siempre al día: al tocar un interruptor el teclado ya lo aplica. */
    private lateinit var aj: Ajustes.Foto
    private val alCambiarAjustes = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        aj = Ajustes.foto(this)
        vista?.ponerAjustes(aj)
        refrescar()
    }
    private val alCambiarPropias = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        lenguajes.values.forEach { it.recargarPropias() }
    }

    private val lenguaje: Lenguaje
        get() {
            val c = idiomas[iIdioma]
            return lenguajes.getOrPut(c) {
                Lenguaje(this, c).also { l -> ejecutor.execute { l.cargar(); ui.post { refrescar() } } }
            }
        }

    override fun onCreate() {
        super.onCreate()
        aj = Ajustes.foto(this)
        Ajustes.prefs(this).registerOnSharedPreferenceChangeListener(alCambiarAjustes)
        getSharedPreferences(Lenguaje.PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(alCambiarPropias)
        dictado = Dictado(
            this,
            alTexto = { texto, fin ->
                val ic = currentInputConnection
                if (ic != null) if (fin) ic.commitText("$texto ", 1) else ic.setComposingText(texto, 1)
                if (fin) despuesDeEscribir()
            },
            alEstado = { vista?.dictando = it },
        )
    }

    override fun onCreateInputView(): View {
        window.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val v = TecladoView(this, this)
        v.ponerAjustes(aj)
        v.ponerIdioma(idiomas[iIdioma])
        vista = v
        val p = PanelEmoji(this, this)
        p.visibility = View.GONE
        panel = p
        // Las dos vistas comparten el lugar: se ve una y la otra queda oculta (el teclado de letras o el de emojis).
        return android.widget.FrameLayout(this).apply {
            addView(v, android.widget.FrameLayout.LayoutParams(-1, -2))
            addView(p, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
    }

    /** Qué dice la tecla de abajo a la derecha según lo que pide el campo (ir, buscar, enviar…). */
    private fun retornoDe(editor: EditorInfo): Retorno {
        val accion = editor.imeOptions and EditorInfo.IME_MASK_ACTION
        val sinAccion = (editor.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        return if (sinAccion) Retorno.INTRO else when (accion) {
            EditorInfo.IME_ACTION_GO -> Retorno.IR
            EditorInfo.IME_ACTION_SEARCH -> Retorno.BUSCAR
            EditorInfo.IME_ACTION_SEND -> Retorno.ENVIAR
            EditorInfo.IME_ACTION_NEXT -> Retorno.SIGUIENTE
            EditorInfo.IME_ACTION_DONE -> Retorno.HECHO
            else -> Retorno.INTRO
        }
    }

    private fun mostrarLetras() {
        panel?.visibility = View.GONE
        vista?.visibility = View.VISIBLE
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val p = panel
        val enEmoji = p != null && p.visibility == View.VISIBLE
        val ref: View = (if (enEmoji) p else vista) ?: return
        val loc = IntArray(2)
        ref.getLocationInWindow(loc)
        // La tarjeta es lo que ocupa lugar: el aire de arriba, donde salen las burbujas, queda sobre la app sin empujarla.
        val tope = loc[1] + (if (enEmoji) p!!.topeTarjetaPx else vista!!.topeTarjetaPx)
        outInsets.contentTopInsets = tope
        outInsets.visibleTopInsets = tope
    }

    override fun onStartInputView(editor: EditorInfo, restarting: Boolean) {
        super.onStartInputView(editor, restarting)
        aj = Ajustes.foto(this)
        vista?.ponerAjustes(aj)
        if (buscandoEmoji) { buscandoEmoji = false; consultaEmoji = ""; vista?.ponerBusqueda(false) }
        mostrarLetras()
        info = editor
        val v = vista ?: return
        val clase = editor.inputType and android.text.InputType.TYPE_MASK_CLASS
        val variacion = editor.inputType and android.text.InputType.TYPE_MASK_VARIATION
        sugerible = clase == android.text.InputType.TYPE_CLASS_TEXT && variacion !in SIN_SUGERENCIAS &&
            (editor.inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0

        val accion = editor.imeOptions and EditorInfo.IME_MASK_ACTION
        val sinAccion = (editor.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        v.ponerRetorno(retornoDe(editor))
        v.ponerPantalla(
            if (clase == android.text.InputType.TYPE_CLASS_NUMBER || clase == android.text.InputType.TYPE_CLASS_PHONE ||
                clase == android.text.InputType.TYPE_CLASS_DATETIME) Pantalla.NUMEROS else Pantalla.LETRAS,
        )
        v.ponerMayus(Mayus.NO)
        v.actualizarTema()
        despuesDeEscribir()
        v.pedirFondo(true)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        dictado.parar()
        super.onFinishInputView(finishingInput)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        vista?.actualizarTema()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selFin = newSelEnd
        // Mientras la regla marca texto, la selección cambia sola a cada paso: no hay nada que sugerir todavía.
        if (!deslizandoBorrado) refrescar()
    }

    /* ── lo que escribe el teclado ────────────────────────────────────── */

    private fun antes(n: Int): String = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString().orEmpty()

    private fun palabraActual(): String = antes(40).takeLastWhile { it.isLetter() || it == '\'' || it == '’' }

    override fun escribir(texto: String) {
        if (buscandoEmoji) { consultaEmoji += texto; actualizarBusqueda(); return }
        val ic = currentInputConnection ?: return
        deshacer = null
        if (texto.length == 1 && !texto[0].isLetterOrDigit() && texto[0] != '\'' && texto[0] != '’') aplicarCorreccion(texto)
        ic.commitText(texto, 1)
        if (texto == " ") ultimoEspacio = SystemClock.uptimeMillis()
        despuesDeEscribir()
    }

    override fun dobleEspacio(): Boolean {
        val ic = currentInputConnection ?: return false
        if (buscandoEmoji || !aj.dobleEspacio) return false
        val a = antes(3)
        val ahora = SystemClock.uptimeMillis()
        if (a.length >= 2 && a.last() == ' ' && a[a.length - 2].isLetterOrDigit() && ahora - ultimoEspacio < 1200L) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            ultimoEspacio = 0L
            despuesDeEscribir()
            return true
        }
        return false
    }

    /**
     * Borrar justo después de una autocorrección la deshace (vuelve la palabra tal cual se tipeó) y la aprende, como en iOS;
     * en cualquier otro caso borra un carácter.
     */
    override fun borrar() {
        if (buscandoEmoji) { consultaEmoji = consultaEmoji.dropLast(1); actualizarBusqueda(); return }
        val d = deshacer
        deshacer = null
        val ic = currentInputConnection
        if (d != null && ic != null) {
            val (original, corregida, sufijo) = d
            if (antes(corregida.length + sufijo.length + 1).endsWith(corregida + sufijo)) {
                ic.deleteSurroundingText(corregida.length + sufijo.length, 0)
                ic.commitText(original + sufijo, 1)
                if (aj.aprender) lenguaje.aprender(original)
                despuesDeEscribir()
                return
            }
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        despuesDeEscribir()
    }

    /** Mantener apretado: pasa de borrar letra por letra a borrar palabra por palabra. */
    override fun borrarMantenido(veces: Int) {
        if (buscandoEmoji) { consultaEmoji = ""; actualizarBusqueda(); return }
        val ic = currentInputConnection ?: return
        val t = antes(40)
        var i = t.length
        while (i > 0 && t[i - 1].isWhitespace()) i--
        while (i > 0 && !t[i - 1].isWhitespace()) i--
        ic.deleteSurroundingText((t.length - i).coerceAtLeast(1), 0)
        despuesDeEscribir()
    }

    /* ── «borrar deslizando» ──────────────────────────────────────────── */

    /** La posición absoluta del cursor en el campo: se le pregunta al campo (siempre al día) y, si no contesta, la última conocida. */
    private fun posicionDelCursor(ic: android.view.inputmethod.InputConnection): Int {
        val ex = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
        return if (ex != null && ex.selectionEnd >= 0) ex.startOffset + ex.selectionEnd else selFin
    }

    override fun contextoDeBorrado(): String? {
        if (buscandoEmoji) return null
        val ic = currentInputConnection ?: return null
        // Si ya hay texto seleccionado, borrar borra eso: no hay regla.
        if (!ic.getSelectedText(0).isNullOrEmpty()) return null
        val t = ic.getTextBeforeCursor(400, 0)?.toString()
        if (t.isNullOrEmpty()) return null
        deshacer = null
        anclaBorrado = posicionDelCursor(ic)
        deslizandoBorrado = true
        return t
    }

    /** Marca [unidades] de texto hacia atrás desde donde estaba el cursor; con 0, vuelve a dejar sólo el cursor. */
    override fun seleccionarAtras(unidades: Int) {
        val ic = currentInputConnection ?: return
        if (anclaBorrado < 0) return
        ic.setSelection((anclaBorrado - unidades).coerceAtLeast(0), anclaBorrado)
    }

    override fun confirmarBorrado(unidades: Int) {
        val ic = currentInputConnection
        deslizandoBorrado = false
        if (ic != null && unidades > 0) {
            if (anclaBorrado >= 0 && !ic.getSelectedText(0).isNullOrEmpty()) {
                ic.commitText("", 1)
            } else {
                // El campo no dejó marcar: se borra por cantidad, desde el cursor.
                if (anclaBorrado >= 0) ic.setSelection(anclaBorrado, anclaBorrado)
                ic.deleteSurroundingText(unidades, 0)
            }
        }
        anclaBorrado = -1
        despuesDeEscribir()
    }

    override fun cancelarBorrado() {
        val ic = currentInputConnection
        deslizandoBorrado = false
        if (ic != null && anclaBorrado >= 0) ic.setSelection(anclaBorrado, anclaBorrado)
        anclaBorrado = -1
        refrescar()
    }

    override fun retorno() {
        if (buscandoEmoji) { salirBusqueda(); abrirEmoji(); return }
        val e = info ?: return
        aplicarCorreccion("\n")
        val accion = e.imeOptions and EditorInfo.IME_MASK_ACTION
        val sinAccion = (e.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!sinAccion && accion != EditorInfo.IME_ACTION_NONE && accion != EditorInfo.IME_ACTION_UNSPECIFIED) {
            currentInputConnection?.performEditorAction(accion)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
        despuesDeEscribir()
    }

    override fun moverCursor(pasos: Int) {
        if (buscandoEmoji) return
        val tecla = if (pasos < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(minOf(kotlin.math.abs(pasos), 12)) { sendDownUpKeyEvents(tecla) }
    }

    override fun mayusCambio(m: Mayus) {}

    override fun cambiarIdioma() {
        iIdioma = (iIdioma + 1) % idiomas.size
        vista?.ponerIdioma(idiomas[iIdioma])
        lenguaje
        refrescar()
    }

    override fun selectorDeTeclados() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    override fun abrirEmoji() {
        if (buscandoEmoji) salirBusqueda()
        val p = panel ?: return
        p.reiniciar()
        vista?.visibility = View.GONE
        p.visibility = View.VISIBLE
    }

    /* ── el panel de emojis ───────────────────────────────────────────── */

    override fun emoji(texto: String) = escribir(texto)

    override fun letras() = mostrarLetras()

    /** Tocaron el campo «Buscar emoji» del panel: aparece el teclado de letras con el campo flotando arriba. */
    override fun buscar() {
        buscandoEmoji = true
        consultaEmoji = ""
        panel?.visibility = View.GONE
        val v = vista ?: return
        v.visibility = View.VISIBLE
        v.ponerBusqueda(true)
        v.ponerPantalla(Pantalla.LETRAS)
        v.ponerMayus(Mayus.NO)
        v.ponerRetorno(Retorno.BUSCAR)
        actualizarBusqueda()
    }

    private fun actualizarBusqueda() {
        vista?.consulta = consultaEmoji
        vista?.resultados = DatosEmoji.buscar(this, consultaEmoji)
    }

    private fun salirBusqueda() {
        buscandoEmoji = false
        consultaEmoji = ""
        vista?.ponerBusqueda(false)
        info?.let { vista?.ponerRetorno(retornoDe(it)) }
    }

    /** Un resultado del buscador: se escribe el emoji en el texto de la app y se sigue buscando. */
    override fun elegirResultado(indice: Int) {
        val e = vista?.resultados?.getOrNull(indice) ?: return
        DatosEmoji.usar(this, e)
        currentInputConnection?.commitText(e.c, 1)
    }

    override fun dictar() {
        dictado.alternar(idiomas[iIdioma])
    }

    override fun probabilidades(): ((String) -> Float)? {
        val m = probSiguiente
        if (!aj.toqueInteligente || m.isEmpty()) return null
        return { s -> if (s.isEmpty()) 0f else (m[s[0]] ?: 0.001f) }
    }

    /* ── sugerencias y autocorrección ─────────────────────────────────── */

    override fun sugerencia(i: Int) {
        val ic = currentInputConnection ?: return
        val txt = vista?.sugerencias?.getOrNull(i)?.takeIf { it.isNotEmpty() } ?: return
        val pal = palabraActual()
        deshacer = null
        // Elegir la palabra literal entre comillas es decir «así está bien»: no se la vuelve a corregir.
        if (aj.aprender && txt.startsWith("“") && pal.isNotEmpty()) lenguaje.aprender(pal)
        if (pal.isNotEmpty()) ic.deleteSurroundingText(pal.length, 0)
        ic.commitText(txt.trim('“', '”') + " ", 1)
        ultimoEspacio = SystemClock.uptimeMillis()
        despuesDeEscribir()
    }

    /** Al cerrar una palabra con espacio o puntuación: si no existe y hay una corrección, se cambia. */
    private fun aplicarCorreccion(sufijo: String) {
        val ic = currentInputConnection ?: return
        val c = correccion ?: return
        val pal = palabraActual()
        if (!sugerible || pal.length < 2) return
        val nueva = igualarMayusculas(pal, c)
        ic.deleteSurroundingText(pal.length, 0)
        ic.commitText(nueva, 1)
        deshacer = Triple(pal, nueva, sufijo)
        correccion = null
    }

    private fun igualarMayusculas(escrita: String, candidata: String): String = when {
        escrita.length > 1 && escrita.all { it.isUpperCase() } -> candidata.uppercase()
        escrita.first().isUpperCase() -> candidata.replaceFirstChar { it.uppercaseChar() }
        else -> candidata
    }

    private fun despuesDeEscribir() {
        vista?.pedirFondo()
        if (buscandoEmoji) return
        val v = vista
        val e = info
        if (v != null && e != null && aj.autoMayus && v.mayus == Mayus.NO) {
            val modo = currentInputConnection?.getCursorCapsMode(e.inputType) ?: 0
            if (modo != 0) v.ponerMayus(Mayus.SI)
        }
        refrescar()
    }

    private fun refrescar() {
        if (buscandoEmoji) return
        val v = vista ?: return
        if (!sugerible || !(aj.sugerencias || aj.autocorreccion || aj.toqueInteligente)) {
            v.sugerencias = listOf("", "", "")
            probSiguiente = emptyMap()
            correccion = null
            return
        }
        val pal = palabraActual()
        val contexto = antes(60)
        val l = lenguaje
        ejecutor.execute {
            if (!l.listo) return@execute
            val prob = l.siguienteLetra(pal)
            var corr: String? = null
            val lista: List<String> = if (pal.isEmpty()) {
                // Sin palabra empezada: al principio de una oración los arranques típicos; en el medio, lo que suele seguir.
                val sinTexto = contexto.isBlank() || (contexto.trimEnd().lastOrNull()?.let { it in ".!?¿¡\n" } == true) || contexto.endsWith("\n")
                if (sinTexto) l.inicios(3) else l.siguientePalabra(contexto.trimEnd().takeLastWhile { !it.isWhitespace() }, 3)
            } else if (l.esPalabra(pal)) {
                listOf(pal) + l.completar(pal, 2).map { igualarMayusculas(pal, it) }
            } else {
                // Palabra que no existe. Con pocas letras se completa (ho → hoy, hola) en vez de «corregir» a otra palabra corta;
                // desde tres letras manda la corrección (tambien → también), que es la que se aplica al cerrar la palabra.
                val comp = l.completar(pal, 3).map { igualarMayusculas(pal, it) }
                val cs = if (pal.length >= 3 || comp.isEmpty()) l.corregir(pal, 3).map { igualarMayusculas(pal, it) } else emptyList()
                if (pal.length >= 3) corr = cs.firstOrNull()
                val ordenadas = if (pal.length <= 3 && comp.isNotEmpty()) comp + cs else cs + comp
                listOf("“$pal”") + ordenadas.distinct().take(2)
            }
            val tres = (lista + listOf("", "", "")).take(3)
            ui.post {
                probSiguiente = prob
                correccion = if (aj.autocorreccion) corr else null
                vista?.sugerencias = if (aj.sugerencias) tres else listOf("", "", "")
            }
        }
    }

    override fun onDestroy() {
        Ajustes.prefs(this).unregisterOnSharedPreferenceChangeListener(alCambiarAjustes)
        getSharedPreferences(Lenguaje.PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(alCambiarPropias)
        dictado.parar()
        ejecutor.shutdown()
        super.onDestroy()
    }

    companion object {
        private val SIN_SUGERENCIAS = setOf(
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
            android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            android.text.InputType.TYPE_TEXT_VARIATION_URI,
        )
    }
}
