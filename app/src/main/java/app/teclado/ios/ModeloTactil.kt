package app.teclado.ios

import teclado.ios.tactil.Interaccion
import teclado.ios.tactil.SesionTactil
import teclado.ios.tactil.Rect as RectIos
import teclado.ios.tactil.Tecla as TeclaIos
import teclado.ios.tactil.Toque as ToqueIos
import teclado.ios.tactil.ModeloLenguaje as LenguajeIos

/**
 * El modelo táctil de iOS: elige qué tecla se quiso tocar.
 *
 * El motor es el que se leyó del código de iOS 27 (descompilado/ModeloTactil.kt, en `teclado/ios/tactil`): a cada tecla le da
 * una verosimilitud gaussiana respecto del toque (más ancha si el dedo es gordo o se teclea rápido), le suma el peso del lenguaje
 * (0,24 × ln P(tecla | lo escrito), así que, de forma invisible, la letra probable «agranda» su área) y se queda con la ganadora
 * con la regla de `choose_hit_test_node`: una tecla que el lenguaje favorece gana si su distancia es hasta 2 veces la de la más
 * cercana. Lo que sale más lejos de 17 pt de cualquier tecla no cuenta.
 *
 * Acá sólo se arma lo que el motor pide: las teclas con su marco de toque (la tecla más la mitad de la separación) y el lenguaje.
 * El léxico entrenado de iOS no está en el runtime: la probabilidad de la próxima letra sale de las palabras de Apple en español.
 */
object ModeloTactil {

    private var sesion: SesionTactil? = null
    private var claveDeLayout = ""
    @Volatile private var probabilidad: ((String) -> Float)? = null

    private val lenguaje = LenguajeIos { _, t ->
        val p = probabilidad
        when {
            p == null -> 1.0
            t.esLetra -> p(t.texto).toDouble().coerceAtLeast(1e-4)
            t.interaccion == Interaccion.ESPACIO -> 0.05
            // La coma y el punto junto a la barra espaciadora: sin peso propio, la barra (0,05) se llevaría los toques del borde.
            t.texto == "," || t.texto == "." -> 0.02
            else -> 1e-4
        }
    }

    private fun interaccion(t: Tipo) = when (t) {
        Tipo.LETRA, Tipo.SIMBOLO -> Interaccion.TEXTO
        Tipo.BORRAR -> Interaccion.BORRAR
        Tipo.SHIFT -> Interaccion.SHIFT
        Tipo.MODO, Tipo.SIMBOLOS_NUMEROS -> Interaccion.MAS
        Tipo.EMOJI -> Interaccion.GLOBO
        Tipo.ESPACIO -> Interaccion.ESPACIO
        Tipo.RETORNO -> Interaccion.RETURN
    }

    /** El marco de toque de iOS: la tecla más media separación; las de las puntas llegan hasta el borde. */
    private fun convertir(teclas: List<Tecla>): List<TeclaIos> = teclas.mapIndexed { i, k ->
        val izq = if (k.x < 8f) 0f else k.x - Medidas.SEP_H / 2f
        val der = if (k.derecha > Medidas.ANCHO - 8f) Medidas.ANCHO else k.derecha + Medidas.SEP_H / 2f
        val arr = k.y - Medidas.SEP_V / 2f
        val aba = k.abajo + Medidas.SEP_V / 2f
        TeclaIos(
            indice = i,
            texto = if (k.escribe) k.salida.lowercase() else "",
            rect = RectIos(izq.toDouble(), arr.toDouble(), (der - izq).toDouble(), (aba - arr).toDouble()),
            interaccion = interaccion(k.tipo),
        )
    }

    /**
     * @param x,y el toque en pt, relativo a la tarjeta; [radioPt] el radio de contacto; [tSeg] el instante, en segundos.
     * @param clave identifica la distribución (cambia al cambiar de pantalla, idioma o tecla de retorno).
     * @param prob probabilidad de que la próxima letra sea esta (0..1), o null si el toque inteligente está apagado.
     */
    fun elegir(
        x: Float, y: Float, radioPt: Float, tSeg: Double, teclas: List<Tecla>, clave: String, prob: ((String) -> Float)?,
    ): Tecla? {
        if (sesion == null || clave != claveDeLayout) {
            sesion = SesionTactil(convertir(teclas), lenguaje)
            claveDeLayout = clave
        }
        probabilidad = prob
        val r = sesion!!.elegirTecla("", ToqueIos(x.toDouble(), y.toDouble(), radioPt.toDouble(), tSeg))
        return r.tecla?.let { teclas.getOrNull(it.indice) }
    }
}
