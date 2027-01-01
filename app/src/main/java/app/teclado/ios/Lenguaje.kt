package app.teclado.ios

import android.content.Context
import teclado.lenguaje.ModeloLenguaje

/**
 * Las palabras del teclado: completar lo que se escribe, corregir, saber si una palabra existe y qué letra viene después.
 *
 * Usa el léxico real de Apple (Unigrams + Delta de `/System/Library/LinguisticData`, decodificado por el agente de lenguaje;
 * ver `descompilado/lenguaje`), recortado a las palabras más usadas (logp10 ≥ −6,9: ≈ 200 mil en español, ≈ 150 mil en inglés).
 * Los bigramas reales de iOS no están en esos archivos: «siguiente palabra» sale de las frases nombradas y, si no hay, de las
 * palabras más frecuentes.
 *
 * Además guarda en el teléfono las palabras que la persona rechazó al deshacer una corrección (el «diccionario propio»),
 * para no volver a corregírselas: «Agus» no se vuelve «agua».
 */
class Lenguaje(private val ctx: Context, val codigo: String) {

    private var modelo: ModeloLenguaje? = null
    private val propias = HashSet<String>()
    @Volatile var listo = false
        private set

    fun cargar() {
        runCatching {
            ctx.assets.open("lenguaje/palabras-$codigo.tsv").use { modelo = ModeloLenguaje.cargar(it, umbralLogP = UMBRAL) }
            runCatching { ctx.assets.open("lenguaje/frases-$codigo.tsv").use { modelo?.cargarFrases(it) } }
        }.onFailure { android.util.Log.e("Teclado", "no cargó el léxico $codigo: ${it.message}") }
        synchronized(propias) {
            propias += ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(CLAVE, emptySet()).orEmpty()
        }
        listo = true
    }

    /** Vuelve a leer las palabras aprendidas (la configuración las puede haber borrado). */
    fun recargarPropias() {
        val nuevas = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(CLAVE, emptySet()).orEmpty()
        synchronized(propias) { propias.clear(); propias += nuevas }
    }

    fun esPalabra(p: String): Boolean {
        if (p.isEmpty()) return true
        if (synchronized(propias) { p.lowercase() in propias }) return true
        return modelo?.esPalabra(p) ?: true
    }

    fun completar(prefijo: String, n: Int): List<String> = if (prefijo.isEmpty()) emptyList() else modelo?.completar(prefijo, n).orEmpty()

    fun corregir(palabra: String, n: Int = 3): List<String> =
        if (palabra.length < 2) emptyList() else modelo?.corregir(palabra, n).orEmpty()

    /** Cuánto pesa cada letra como siguiente, dado lo que se lleva escrito de la palabra (alimenta al modelo táctil). */
    fun siguienteLetra(escrito: String): Map<Char, Float> = modelo?.siguienteLetra(escrito).orEmpty()

    fun siguientePalabra(previa: String, n: Int): List<String> = modelo?.siguientePalabra(previa, n).orEmpty()

    fun inicios(n: Int): List<String> = INICIOS[codigo].orEmpty().take(n)

    /** La persona rechazó la corrección de [palabra]: no se la corrige más. */
    fun aprender(palabra: String) {
        val w = palabra.lowercase()
        if (w.length < 2) return
        val copia = synchronized(propias) { propias += w; HashSet(propias) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(CLAVE, copia).apply()
    }

    companion object {
        private const val UMBRAL = -6.9
        const val PREFS = "teclado_lenguaje"
        const val CLAVE = "propias"

        private val INICIOS = mapOf(
            "es" to listOf("Hola", "Gracias", "Yo"),
            "en" to listOf("I", "The", "I'm"),
        )
    }
}
