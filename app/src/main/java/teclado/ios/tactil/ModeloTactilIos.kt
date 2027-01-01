/*
 * ModeloTactil.kt — elección de tecla al tocar, reescrita en Kotlin propio a partir de la lectura
 * (desensamblado + descompilador) de iOS 27.0 simulador (build 24A434):
 *
 *   UIKitCore      -[UIKeyboardLayoutStar keyHitTest:] / keyHitTestClosestToPoint:inKeys: /
 *                  performHitTestForTouchInfo:touchStage:executionContextPassingUIKBTree: /
 *                  updateKeyCentroids / hitBuffer / _pointAllowedInStaticHitBuffer:
 *   TextInput      -[TIKeyboardInputManagerStub performHitTestForTouchEvent:...]  (solo reenvía)
 *   TextInputCore  -[TIKeyboardInputManager performHitTestForTouchEvent:keyboardState:] -> addTouch:shouldHitTest:
 *                  TIInputManager::add_touch -> TI::Favonius::FavoniusStrokeBuildManager::add_touch_down_or_drag
 *                  -> perform_search -> TI::Favonius::BeamSearch (ctor 0x14886c) -> BeamSearch::choose_hit_test_node
 *                  Geometría: CMGeometryParameters, CMGeometryParametersForTouch,
 *                  CMTouchHistory::initialize_key_matches (+ bloque), KeyboardLayout::median_key_half_width
 *                  Lenguaje: SearchNode (+0x88 lenguaje, +0x90 geometría), UnigramTypingModel (modelo de tecleo por prefijo)
 *
 * Sin dependencias de Android ni de nada fuera de la librería estándar de Kotlin/JVM.
 * Direcciones entre paréntesis: vmaddr dentro del binario TextInputCore.framework (arm64, iOS 27.0 sim),
 * salvo que diga "UIKitCore" (vmaddr dentro del dyld shared cache del simulador).
 *
 * Etiquetas:  [LEIDO]   = número/regla leído directamente del código de máquina.
 *             [DEDUCIDO]= inferido de leer el código pero no confirmado de punta a punta.
 *             [SUSTITUTO]= lo que usamos porque el dato real (modelo entrenado) no está en el runtime.
 *
 * Idea central (resumen; el detalle está en LEEME-modelo-tactil.md):
 *   1. A cada tecla del layout se le asigna una verosimilitud geométrica gaussiana respecto del toque
 *      (con "zona muerta" horizontal para teclas anchas). Se guardan las 13 mejores.
 *   2. Cada tecla candidata es un "nodo" con  geo = logLik  y  lang = ln P(tecla | prefijo de la palabra).
 *      Se ordenan por  geo + 0.24 * lang  (el lenguaje "agranda" de forma invisible el área de las letras probables).
 *   3. Se recorren en ese orden con choose_hit_test_node: el primero queda de ganador y un posterior lo reemplaza si
 *      (a) la geometría del ganador es peor que 4 veces la del nuevo (loglik) -> equivale a distancia ganador > 2x distancia nueva,
 *      (b) el nuevo está geométricamente más cerca Y  geo + 0.18*lang  es mayor.
 *   Resultado práctico: una tecla "probable por lenguaje" gana siempre que su distancia (con zona muerta) sea
 *   <= 2 veces la de la tecla geométricamente más cercana.
 */
package teclado.ios.tactil

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

// =====================================================================================================
// Constantes
// =====================================================================================================
object ConstTactil {
    // --- Conversión mm <-> puntos (CMGeometryParameters::kb_points_per_mm 0x161868, kb_mm_per_point 0x16188c) [LEIDO]
    const val PUNTOS_POR_MM_IPHONE = 6.3f      // dato @0x208c60
    const val PUNTOS_POR_MM_IPAD = 5.3f        // dato @0x208c64

    // --- CMGeometryParameters::CMGeometryParameters(layout) 0x16194c [LEIDO]
    // Vectores (en puntos = mm * 6.3 en iPhone; = mm * 5.3 en iPad) @0x208ae0 (iPhone V1), 0x208af0 (iPad V1),
    // 0x208b00 (iPhone V2), 0x208b10 (iPad V2). El código elige iPad o iPhone por s_interface_idiom_is_pad.
    val V1_IPHONE = floatArrayOf(18.9f, 64.575f, 69.3f, 13.86f)   // 3.0mm, 10.25mm, 11.0mm, 2.2mm
    val V1_IPAD = floatArrayOf(15.9f, 54.325f, 58.3f, 11.66f)
    val V2_IPHONE = floatArrayOf(20.79f, 20.16f, 28.35f, 59.22f)  // 3.3mm, 3.2mm, 4.5mm, 9.4mm
    val V2_IPAD = floatArrayOf(17.49f, 16.96f, 23.85f, 49.82f)
    const val DIVISOR_SEMIANCHO = 15f          // clamp(semiAnchoMediano/15, 1, 4)
    const val CLAMP_MIN = 1f
    const val CLAMP_MAX = 4f
    const val EXPONENTE_ESCALA = 0.66f         // @0x208c70: g = clamp^0.66

    // --- Estadística de layout (KeyboardLayout::median_key_half_width 0x1381a8 / half_height 0x13822c) [LEIDO]
    const val SEMIANCHO_MEDIANO_SIN_TECLAS = 15f   // 0x41700000
    const val SEMIALTO_MEDIANO_SIN_TECLAS = 22f    // 0x41b00000
    const val MIN_LETRAS_ALFABETICO = 11           // layout "alfabético" si #letras > 11 o #teclas/2 < #letras

    // --- CMGeometryParametersForTouch(params, toque, ...) 0x161b48 [LEIDO]
    const val RADIO_SUP = 12f                  // radio de contacto >= 12 => factor 1.0
    const val RADIO_INF = 6.5f                 // radio <= 6.5 => factor 0.0
    const val RADIO_SPAN = 5.5f                // entre medio: (r-6.5)/5.5
    const val T_RAPIDO = 0.15                  // @0x2086f8: intervalo medio < 0.15 s => factor 1.0
    const val T_LENTO = 0.35                   // @0x208700: >= 0.35 s => 0.0
    const val T_SPAN = 0.2                     // @0x208708
    const val PESO_RADIO_EN_TIEMPO = 0.7       // @0x208710
    const val PESO_RADIO_DIRECTO = 0.3         // @0x208718

    // --- CMTouchHistory (ctor 0x196834, initialize_touch_interval 0x196f2c) [LEIDO]
    const val INTERVALO_MAX = 0.5              // el intervalo entre toques se recorta a [0, 0.5] s (si no, 0.5)
    const val PROMEDIO_INICIAL = 0.35          // intervalo promedio sin toque previo
    const val ALFA_PROMEDIO = 0.2f             // promedio += 0.2 * (intervalo - promedio)  (@0x208748)

    // --- initialize_key_matches (bloque 0x197ef8) [LEIDO]
    const val MAX_TECLAS_CERCANAS = 13         // se conservan las 13 de mayor loglik (0xd)

    // --- BeamSearch::choose_hit_test_node 0x14b1d8 [LEIDO]
    const val FACTOR_DOMINANCIA_GEO = 4.0f     // nodo viejo pierde si geoViejo < 4 * geoNuevo
    const val PESO_LENGUAJE_ELECCION = 0.18f   // @0x208c5c

    // --- Peso del lenguaje en el puntaje del nodo (SearchParameters 0x208390/0x208394) [LEIDO el valor; el recorrido hasta el nodo es DEDUCIDO]
    const val PESO_LENGUAJE_CON_CONTEXTO = 0.24f   // k_linguistic_context_power
    const val PESO_LENGUAJE_ORTOGRAFICO = 0.35f    // k_predictive_spell_power (si el lookup es "predictive spell")

    // --- Poda de la búsqueda (BeamSearch::update 0x14a988, ctor 0x14886c) [LEIDO]
    const val PODA_ALFABETICO = 0.24f          // @0x208c48 (flag=false)
    const val PODA_ALFABETICO_FLAG = 0.12f     // @0x208c4c (flag=true)
    const val PODA_NO_ALFABETICO = 0.02f       // @0x208c50
    const val LN_UMBRAL_PODA = -5.9914646f     // ln(0.0025) @0x208c54: corte = puntajeMejor + LN * poda
    const val NODOS_MIN = 30L                  // BeamSearchAlgorithm campo +0x10 (dato @0x2089f0)
    const val NODOS_MAX = 90L                  // BeamSearchAlgorithm campo +0x18 (dato @0x2089f8)
    const val PRESUPUESTO_TIEMPO_1 = 0.010     // s @0x208688 (TIKeyboardInputManager initWithConfig)
    const val PRESUPUESTO_TIEMPO_2 = 0.015     // s @0x208690

    // --- Lenguaje: piso de la probabilidad de letra (UnigramTypingModel::Hypothesis::unigram_probability_of_letter_key 0x1478f0) [LEIDO]
    const val PISO_PROB_LETRA = 1e-4f          // @0x208c38

    // --- Capa de UI (UIKitCore, UIKeyboardLayoutStar) [LEIDO]
    const val DIST_MAX_TECLA_CERCANA = 17.0    // keyHitTestClosestToPoint:inKeys: (fmov d0,#17.0): más lejos => nada (si shouldIgnoreDistantKey)
    const val BUFFER_ESTATICO_INFERIOR = 17.0  // deviceSpecificStaticHitBuffer (+[UIKeyboardImpl ...] 0x1c467a8f0): 17 pt inferiores; solo actúa en layouts de ancho REGULAR (iPad)
    const val BUFFER_DINAMICO_FACTOR = 0.6     // hitBuffer = 0.6 * keyboardBarHeight  (t < 0.2 s desde el último toque)
    const val BUFFER_T_PLENO = 0.2             // hasta 0.2 s: buffer completo
    const val BUFFER_T_FIN = 0.35              // entre 0.2 y 0.35 s decae lineal a 0  (dividido por 0.15)
    const val BUFFER_T_SPAN = 0.15
    const val INSET_IPAD_SIN_CARGA = -20.0     // iPad/regular width sin "key charging": el toque debe caer en la tecla expandida 20 pt
}

// =====================================================================================================
// Datos de entrada
// =====================================================================================================
data class Rect(val x: Double, val y: Double, val w: Double, val h: Double) {
    val minX get() = x
    val maxX get() = x + w
    val minY get() = y
    val maxY get() = y + h
    val midX get() = x + w / 2
    val midY get() = y + h / 2
    fun contiene(px: Double, py: Double) = px >= minX && px < maxX && py >= minY && py < maxY   // CGRectContainsPoint
    /** UIDistanceBetweenPointAndRect: 0 si está dentro, si no distancia euclídea al rect. */
    fun distanciaAPunto(px: Double, py: Double): Double {
        val dx = when { px < minX -> minX - px; px > maxX -> px - maxX; else -> 0.0 }
        val dy = when { py < minY -> minY - py; py > maxY -> py - maxY; else -> 0.0 }
        return hypot(dx, dy)
    }
    companion object { val CERO = Rect(0.0, 0.0, 0.0, 0.0) }
}

/** Códigos de KBinteractionType leídos del .dat (iPhone-PortraitChoco-QWERTY-Spanish). */
object Interaccion {
    const val TEXTO = 2        // letras, números, signos
    const val BORRAR = 4
    const val DICTADO = 5
    const val GLOBO = 9        // International-Key
    const val MAS = 11         // More-Key (123 / ABC)
    const val RETURN = 13
    const val SHIFT = 14
    const val ESPACIO = 15

    /** UIKBTree isExemptFromInputManagerHitTesting (UIKitCore 0x1c4510640): máscara 0x5fe9 sobre el tipo (<=16); >16 exento. [LEIDO] */
    fun exentaDeHitTestIM(tipo: Int) = if (tipo > 16) true else ((0x5fe9 ushr tipo) and 1) == 1
    /** UIKBTree isExemptFromInputManagerLayout (0x1c45105f8): máscara 0x7a9 (<=17); >17 exento. Esas teclas se registran con rect CERO. [LEIDO] */
    fun exentaDeLayoutIM(tipo: Int) = if (tipo > 17) true else ((0x7a9 ushr tipo) and 1) == 1
}

/**
 * Una tecla del teclado. [rect] es el paddedFrame (en el .dat: Shape.paddedFrame) en puntos y en el mismo sistema que los toques.
 * [texto]: representedString (una letra/signo) o "" para teclas de función.
 * [interaccion]: KBinteractionType (ver [Interaccion]).
 */
data class Tecla(
    val indice: Int,
    val texto: String,
    val rect: Rect,
    val interaccion: Int = Interaccion.TEXTO,
    val visible: Boolean = true,
    val fantasma: Boolean = false,
    val displayType: Int = 0,
    val variantType: Int = 0,
    val semiSticky: Boolean = false
) {
    /** UIKeyboardLayoutStar shouldHitTestKey: visible && !fantasma && displayType != 0xc [LEIDO, 0x1c4597d38 (el caso "ghost" depende de otro flag del layout; se simplifica)] */
    val hitTesteable: Boolean get() = visible && !fantasma && displayType != 0xc
    /** UIKBTree isExemptFromInputManagerHitTesting completo: displayType 0x31, variantType 10..13, semi-sticky, o tipo de interacción exento. [LEIDO] */
    val exentaDeHitTestIM: Boolean get() =
        displayType == 0x31 || variantType in 10..13 || semiSticky || Interaccion.exentaDeHitTestIM(interaccion)
    /** isExemptFromInputManagerLayout: displayType 0x31 o tipo exento. [LEIDO] */
    val exentaDeLayoutIM: Boolean get() = displayType == 0x31 || Interaccion.exentaDeLayoutIM(interaccion)
    /**
     * Lo que la UI manda al motor (updateKeyCentroids 0x1c45afa1c): rect CERO si la tecla está exenta de layout o no es hitTesteable;
     * si no, su paddedFrame. Las teclas de rect cero igual ocupan un lugar (índice) y cuentan en las estadísticas del layout.
     */
    val rectMotor: Rect get() = if (exentaDeLayoutIM || !hitTesteable) Rect.CERO else rect
    val esLetra: Boolean get() = texto.length >= 1 && texto.codePointCount(0, texto.length) == 1 &&
            Character.isLetter(texto.codePointAt(0))   // [DEDUCIDO] KeyClassification: Lu/Ll/Lt/Lo/Mn/Mc (máscara 0x16e)
}

/** Un toque. [radioPt] = radio de contacto (UITouch.majorRadius en puntos). [t] = timestamp en segundos. */
data class Toque(val x: Double, val y: Double, val radioPt: Double = 0.0, val t: Double = 0.0)

// =====================================================================================================
// Modelo de lenguaje (interfaz) y sustituto
// =====================================================================================================
/**
 * P(tecla | texto escrito antes). En iOS es el UnigramTypingModel: probabilidad de que la tecla extienda el prefijo de la
 * palabra actual según un léxico (estático + dinámico del usuario) [LEIDO]. Ese léxico entrenado NO está en el runtime
 * (LinguisticData/RequiredAssets_es.bundle/AssetData vacío), así que hay que pasar uno propio.
 */
fun interface ModeloLenguaje {
    /** Probabilidad (0..1] de que [tecla] sea la siguiente, dado [textoAntes]. */
    fun probabilidad(textoAntes: String, tecla: Tecla): Double
}

/**
 * [SUSTITUTO] Léxico de prefijos: P(letra c | prefijo p) = frec(p+c...)/frec(p...) con piso 1e-4 (el piso SÍ es del código original).
 * Espacio: P(terminar palabra) = frec(p exacta)/frec(p...). Teclas sin texto: piso.
 */
class ModeloLenguajeLexico(palabras: Map<String, Double>, private val piso: Double = ConstTactil.PISO_PROB_LETRA.toDouble()) : ModeloLenguaje {
    private val conteoPrefijo = HashMap<String, Double>()
    private val conteoExacto = HashMap<String, Double>()
    private var total = 0.0
    init {
        for ((pal, f) in palabras) {
            val p = pal.lowercase()
            total += f
            conteoExacto[p] = (conteoExacto[p] ?: 0.0) + f
            for (i in 0..p.length) { val k = p.substring(0, i); conteoPrefijo[k] = (conteoPrefijo[k] ?: 0.0) + f }
        }
    }
    private fun prefijoActual(textoAntes: String): String {
        var i = textoAntes.length
        while (i > 0 && textoAntes[i - 1].isLetter()) i--
        return textoAntes.substring(i).lowercase()
    }
    override fun probabilidad(textoAntes: String, tecla: Tecla): Double {
        val pre = prefijoActual(textoAntes)
        val base = conteoPrefijo[pre] ?: return piso
        if (base <= 0.0) return piso
        val t = tecla.texto.lowercase()
        val p = when {
            tecla.interaccion == Interaccion.ESPACIO -> (conteoExacto[pre] ?: 0.0) / base
            t.length == 1 && t[0].isLetter() -> (conteoPrefijo[pre + t] ?: 0.0) / base
            else -> 0.0
        }
        return if (p <= 0.0) piso else max(p, piso)
    }
}

/** Sin información de lenguaje: todas igual de probables (queda solo la geometría). */
object SinLenguaje : ModeloLenguaje { override fun probabilidad(textoAntes: String, tecla: Tecla) = 1.0 }

// =====================================================================================================
// Geometría: CMGeometryParameters / CMGeometryParametersForTouch / key matches
// =====================================================================================================
/** Estadísticas del layout registrado en el motor (KeyboardLayout::add_key 0x1370fc). Cuenta TODAS las teclas, incluidas las de rect cero. */
class ParametrosGeometria(teclas: List<Tecla>, val esIpad: Boolean = false) {
    val semiAnchoMediano: Float
    val semiAltoMediano: Float
    /** p0: layout alfabético (CMGeometryParameters+0): #letras > 11 || #teclas/2 < #letras */
    val alfabetico: Boolean
    val zonaMuerta: Float   // +4  = clamp * V1[0]
    val rho0: Float         // +8  = g * V1[1]
    val rho1: Float         // +0xc= g * V1[2]
    val sx0: Float          // +0x10 = g * V1[3]
    val sx1: Float          // +0x14 = g * V2[0]
    val sy0: Float          // +0x18 = g * V2[1]
    val sy1: Float          // +0x1c = g * V2[2]
    val syFijo: Float       // +0x20 = g * V2[3]

    init {
        val reg = teclas.map { it.rectMotor }
        semiAnchoMediano = mediano(reg.map { (it.w.toFloat()) * 0.5f }, ConstTactil.SEMIANCHO_MEDIANO_SIN_TECLAS)
        semiAltoMediano = mediano(reg.map { (it.h.toFloat()) * 0.5f }, ConstTactil.SEMIALTO_MEDIANO_SIN_TECLAS)
        val letras = teclas.count { it.esLetra }
        alfabetico = letras > ConstTactil.MIN_LETRAS_ALFABETICO || teclas.size / 2 < letras
        val r = semiAnchoMediano / ConstTactil.DIVISOR_SEMIANCHO
        val c = if (r >= ConstTactil.CLAMP_MIN) (if (r > ConstTactil.CLAMP_MAX) ConstTactil.CLAMP_MAX else r) else ConstTactil.CLAMP_MIN
        val g = c.pow(ConstTactil.EXPONENTE_ESCALA)
        val v1 = if (esIpad) ConstTactil.V1_IPAD else ConstTactil.V1_IPHONE
        val v2 = if (esIpad) ConstTactil.V2_IPAD else ConstTactil.V2_IPHONE
        zonaMuerta = c * v1[0]
        rho0 = g * v1[1]; rho1 = g * v1[2]; sx0 = g * v1[3]
        sx1 = g * v2[0]; sy0 = g * v2[1]; sy1 = g * v2[2]; syFijo = g * v2[3]
    }

    /** std::map<float,int> acumulado + recorrido: elemento ordenado de índice N/2 (N = #teclas). */
    private fun mediano(v: List<Float>, defecto: Float): Float {
        if (v.isEmpty()) return defecto
        val s = v.sorted()
        return s[min(v.size / 2, s.size - 1)]
    }
}

/** CMGeometryParametersForTouch: precisión gaussiana efectiva para ESTE toque (depende del radio de contacto y la velocidad de tecleo). */
class ParametrosPorToque(p: ParametrosGeometria, radioPt: Float, intervaloPromedio: Double) {
    /** A = -1/(4*sigmaX^2). La verosimilitud de una tecla es A*(dx'^2 + dy^2). */
    val a: Float
    /** -1/(4*sigmaY^2) (solo interviene en el umbral de poda de las correcciones, no en la elección de tecla). */
    val a2: Float
    /** rho: radio de poda en puntos (no se usa para elegir tecla). */
    val rho: Float

    init {
        val r = radioPt
        val fr: Double = when {
            r > ConstTactil.RADIO_SUP -> 1.0
            r > ConstTactil.RADIO_INF -> ((r - ConstTactil.RADIO_INF) / ConstTactil.RADIO_SPAN).toDouble()
            else -> 0.0
        }
        val t = intervaloPromedio
        val ft: Double = when {
            t < ConstTactil.T_RAPIDO -> 1.0
            t < ConstTactil.T_LENTO -> ((ConstTactil.T_LENTO - t) / ConstTactil.T_SPAN).toFloat().toDouble()
            else -> 0.0
        }
        // s = min(1, ft * (1 + 0.7*fr) + 0.3*fr)
        val s = min(1f, (ft * (ConstTactil.PESO_RADIO_EN_TIEMPO * fr + 1.0) + fr * ConstTactil.PESO_RADIO_DIRECTO).toFloat())
        val sx = p.sx0 + s * (p.sx1 - p.sx0)
        a = -1f / (sx * sx * 4f)
        val sy = if (p.alfabetico) p.sy0 + s * (p.sy1 - p.sy0) else p.syFijo
        a2 = -1f / (sy * sy * 4f)
        // factor de poda por tiempo (misma rampa 0.15..0.35 pero solo del promedio, sin radio)
        val g = when {
            t < ConstTactil.T_RAPIDO -> 1f
            t < ConstTactil.T_LENTO -> ((ConstTactil.T_LENTO - t) / ConstTactil.T_SPAN).toFloat()
            else -> 0f
        }
        rho = p.rho0 + g * (p.rho1 - p.rho0)
    }
}

data class CoincidenciaTecla(val tecla: Tecla, val dx: Double, val dy: Double, val logLik: Float)

object Geometria {
    /**
     * CMTouchHistory::initialize_key_matches [LEIDO]:
     *   dx = toque.x - centroX ; dy = toque.y - centroY   (centroide del rect que se registró en el motor)
     *   mitad = ancho/2 ; si mitad <= zonaMuerta : dx' = dx
     *                    si no: e = mitad - zonaMuerta ; dx' = dx-e (dx>e) | dx+e (dx<-e) | 0
     *   logLik = A * (dx'^2 + dy^2)   (float)
     * Se ordenan de mayor a menor logLik y se dejan 13.
     */
    fun coincidencias(t: Toque, teclas: List<Tecla>, p: ParametrosGeometria, pt: ParametrosPorToque): List<CoincidenciaTecla> {
        val r = ArrayList<CoincidenciaTecla>(teclas.size)
        for (k in teclas) {
            val rc = k.rectMotor
            val dx = t.x - rc.midX
            val dy = t.y - rc.midY
            val mitad = (rc.w.toFloat() * 0.5f)
            val dxp: Double = if (mitad <= p.zonaMuerta) dx else {
                val e = (mitad - p.zonaMuerta).toDouble()
                if (dx > e) dx - e else if (dx < -e) dx + e else 0.0
            }
            val q = (dy * dy + dxp * dxp).toFloat()
            r += CoincidenciaTecla(k, dxp, dy, pt.a * q)
        }
        r.sortByDescending { it.logLik }
        return if (r.size > ConstTactil.MAX_TECLAS_CERCANAS) r.subList(0, ConstTactil.MAX_TECLAS_CERCANAS).toList() else r
    }
}

// =====================================================================================================
// Elección de nodo (choose_hit_test_node) y búsqueda simplificada
// =====================================================================================================
enum class RazonElegida { PRIMERO, GEOMETRIA_DOMINA, GEOMETRIA_Y_PUNTAJE, CONSISTENCIA, UI_GEOMETRICA, EXENTA_DE_IM, SIN_RESULTADO_MOTOR }

private class Nodo(val m: CoincidenciaTecla, val geo: Float, val lang: Float, val lw: Float) {
    val puntaje get() = geo + lang * lw                               // SearchNode+0x9c  [LEIDO]
    val puntajeEleccion get() = geo + ConstTactil.PESO_LENGUAJE_ELECCION * lang // choose_hit_test_node [LEIDO]
}

data class Resultado(val tecla: Tecla?, val razon: RazonElegida, val coincidencias: List<CoincidenciaTecla> = emptyList())

/**
 * Sesión de tecleo: guarda el intervalo promedio entre toques (CMTouchHistory+0x40) para ajustar las sigmas.
 * Una instancia por teclado visible; crear una nueva (o llamar [reiniciar]) cuando cambia el layout.
 */
class SesionTactil(
    teclas: List<Tecla>,
    private val lm: ModeloLenguaje = SinLenguaje,
    private val esIpad: Boolean = false,
    /** true si el lookup usa contexto lingüístico (0.24), false => 0.35 [DEDUCIDO] */
    private val usaContextoLinguistico: Boolean = true,
    /** Peso del lenguaje a usar. null => el de arriba. FavoniusStrokeBuildManager::set_favonius_language_weight puede ponerlo (si está en [0,1]) */
    private val pesoLenguaje: Float? = null
) {
    private var teclas: List<Tecla> = teclas
    private var params = ParametrosGeometria(teclas, esIpad)
    private var tPrevio: Double? = null
    private var promedio: Double = ConstTactil.PROMEDIO_INICIAL

    fun reiniciar(nuevasTeclas: List<Tecla> = teclas) {
        teclas = nuevasTeclas; params = ParametrosGeometria(teclas, esIpad); tPrevio = null; promedio = ConstTactil.PROMEDIO_INICIAL
    }

    val parametros: ParametrosGeometria get() = params

    /** Actualiza el intervalo promedio (CMTouchHistory ctor) y devuelve el que se usa PARA este toque. */
    private fun intervaloPromedioPara(t: Toque): Double {
        val prev = tPrevio
        if (prev == null) { promedio = ConstTactil.PROMEDIO_INICIAL; tPrevio = t.t; return promedio }
        val dt = t.t - prev
        val intervalo = if (dt >= 0.0 && dt <= ConstTactil.INTERVALO_MAX) dt else ConstTactil.INTERVALO_MAX
        promedio = promedio + ConstTactil.ALFA_PROMEDIO * (intervalo - promedio)
        tPrevio = t.t
        return promedio
    }

    /** Solo el motor (TextInputCore): devuelve la tecla elegida o null si el motor no decide (la UI queda con su tecla geométrica). */
    fun elegirMotor(textoAntes: String, t: Toque): Resultado {
        if (teclas.isEmpty()) return Resultado(null, RazonElegida.SIN_RESULTADO_MOTOR)
        val avg = intervaloPromedioPara(t)
        val pt = ParametrosPorToque(params, t.radioPt.toFloat(), avg)
        val ms = Geometria.coincidencias(t, teclas, params, pt)
        if (ms.isEmpty()) return Resultado(null, RazonElegida.SIN_RESULTADO_MOTOR)
        val lw = pesoLenguaje ?: if (usaContextoLinguistico) ConstTactil.PESO_LENGUAJE_CON_CONTEXTO else ConstTactil.PESO_LENGUAJE_ORTOGRAFICO
        val nodos = ms.map { m ->
            val p = max(lm.probabilidad(textoAntes, m.tecla), 1e-12)
            Nodo(m, m.logLik, ln(p).toFloat(), lw)
        }.sortedByDescending { it.puntaje }                      // orden de salida de SearchNodeSourceQueue (por cota de puntaje)

        // Corte de la búsqueda (BeamSearch ctor): solo nodos con puntaje >= mejor + ln(0.0025) * poda  [LEIDO; falta el término del typing model: se asume 0]
        val poda = if (params.alfabetico) ConstTactil.PODA_ALFABETICO else ConstTactil.PODA_NO_ALFABETICO
        val corte = nodos[0].puntaje + ConstTactil.LN_UMBRAL_PODA * poda
        var ganador: Nodo? = null
        var razon = RazonElegida.PRIMERO
        for (n in nodos) {
            if (ganador != null && n.puntaje < corte) break
            val (g, r) = elegirNodo(ganador, n)
            if (g !== ganador) razon = r
            ganador = g
        }
        return Resultado(ganador?.m?.tecla, razon, ms)
    }

    /** BeamSearch::choose_hit_test_node con parámetro "forzada = null" y sin nodos de corrección de prefijo. [LEIDO] */
    private fun elegirNodo(mejor: Nodo?, cand: Nodo): Pair<Nodo, RazonElegida> {
        if (mejor == null) return cand to RazonElegida.PRIMERO
        val gB = mejor.m.logLik
        val gN = cand.m.logLik
        if (gB < gN * ConstTactil.FACTOR_DOMINANCIA_GEO) return cand to RazonElegida.GEOMETRIA_DOMINA
        if (gN > gB && cand.puntajeEleccion > mejor.puntajeEleccion) return cand to RazonElegida.GEOMETRIA_Y_PUNTAJE
        // Regla 3 (misma KeyMatch con distinta hipótesis de tipeo, consistente con el nodo elegido antes): no aplica con un solo prefijo.
        return mejor to RazonElegida.PRIMERO
    }

    /**
     * Cadena completa (UI + motor) para un toque que empieza (touch down).
     * [alturaBarraSugerencias] solo se usa si se pasan [tSinceUltimoToque] y [yRelativoAlTecladoSuperior].
     */
    fun elegirTecla(textoAntes: String, t: Toque, imManeja: Boolean = true): Resultado {
        // 1) keyHitTest: contiene -> si no, más cercana a <= 17 pt
        val candidatas = teclas.filter { it.hitTesteable }
        val ui = candidatas.firstOrNull { it.rect.contiene(t.x, t.y) }
            ?: candidatas.minByOrNull { it.rect.distanciaAPunto(t.x, t.y) }?.takeIf { it.rect.distanciaAPunto(t.x, t.y) <= ConstTactil.DIST_MAX_TECLA_CERCANA }
        if (ui == null) return Resultado(null, RazonElegida.UI_GEOMETRICA)
        // 2) si la tecla de la UI está exenta (shift, 123, globo, dictado, ...) no se consulta al motor
        if (!imManeja || ui.exentaDeHitTestIM) {
            // el estado interno igual avanza (el motor recibe el toque con forcedKeyCode) -> actualizar promedio
            intervaloPromedioPara(t)
            return Resultado(ui, RazonElegida.EXENTA_DE_IM)
        }
        // 3) motor
        val r = elegirMotor(textoAntes, t)
        return if (r.tecla == null) Resultado(ui, RazonElegida.UI_GEOMETRICA, r.coincidencias) else r
    }
}

/** Conveniencia sin estado: un toque aislado (intervalo promedio inicial 0.35 s). */
fun elegirTecla(textoAntes: String, toque: Toque, teclas: List<Tecla>, lm: ModeloLenguaje = SinLenguaje): Tecla? =
    SesionTactil(teclas, lm).elegirTecla(textoAntes, toque).tecla

// =====================================================================================================
// Reglas de la capa de UI que descartan toques (no eligen tecla)
// =====================================================================================================
object ReglasUI {
    /** UIKeyboardLayoutStar hitBuffer (0x1c45a1f6c): zona superior que se ignora justo después de tipear. [LEIDO] */
    fun bufferDinamico(alturaBarraSugerencias: Double, segundosDesdeUltimoToque: Double): Double {
        val t = segundosDesdeUltimoToque
        if (t >= ConstTactil.BUFFER_T_FIN) return 0.0
        val pleno = ConstTactil.BUFFER_DINAMICO_FACTOR * alturaBarraSugerencias
        if (t < ConstTactil.BUFFER_T_PLENO) return pleno
        return pleno * ((ConstTactil.BUFFER_T_FIN - t) / ConstTactil.BUFFER_T_SPAN).toFloat().toDouble()
    }
    /**
     * _pointAllowedInStaticHitBuffer (UIKitCore 0x1c45a2024) [LEIDO]: solo se aplica cuando el layout es de ancho "regular" (iPad).
     * En iPhone (ancho compacto) siempre devuelve permitido. En regular, los [bufferEstatico] pt inferiores no responden,
     * salvo si el toque cae dentro del ancho de una tecla concreta (tecla del globo; en Kana nunca).
     */
    fun puntoPermitidoEnBufferEstatico(
        y: Double, alturaLayout: Double, anchoRegular: Boolean,
        bufferEstatico: Double = ConstTactil.BUFFER_ESTATICO_INFERIOR, xDentroDeTeclaExcepcion: Boolean = false
    ): Boolean {
        if (bufferEstatico <= 1.19e-7) return true
        if (!anchoRegular) return true
        if (y <= alturaLayout - bufferEstatico) return true
        return xDentroDeTeclaExcepcion
    }
}
