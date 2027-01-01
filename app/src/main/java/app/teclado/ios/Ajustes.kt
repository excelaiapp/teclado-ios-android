package app.teclado.ios

import android.content.Context
import android.content.SharedPreferences

/**
 * Lo que se puede prender y apagar en la configuración del teclado. Se guarda en el teléfono (SharedPreferences) y el
 * servicio lo lee al instante: al tocar un interruptor, el teclado ya lo aplica.
 */
object Ajustes {
    const val ARCHIVO = "teclado_ajustes"

    class Opcion(val clave: String, val titulo: String, val detalle: String, val porDefecto: Boolean = true)

    class Grupo(val titulo: String, val opciones: List<Opcion>)

    const val AUTOCORRECCION = "autocorreccion"
    const val SUGERENCIAS = "sugerencias"
    const val AUTO_MAYUS = "auto_mayus"
    const val DOBLE_ESPACIO = "doble_espacio"
    const val APRENDER = "aprender"
    const val TOQUE_INTELIGENTE = "toque_inteligente"
    const val BURBUJA = "burbuja"
    const val ACENTOS = "acentos"
    const val CURSOR_EN_ESPACIO = "cursor_espacio"
    const val VIBRACION = "vibracion"
    const val DICTADO_LARGO = "dictado_largo"
    const val IDIOMA_LARGO = "idioma_largo"
    const val BLUR = "desenfoque"
    /** Borrar deslizando (la regla del tuit de @heymikesun), los números rápidos y el punto y la coma junto al espacio. */
    const val BORRAR_DESLIZANDO = "borrar_deslizando"
    const val NUMEROS_RAPIDOS = "numeros_rapidos"
    const val PUNTO_Y_COMA = "punto_y_coma"
    /** El vidrio líquido de SYB con refracción: necesita el servicio de accesibilidad para ver la app de atrás. */
    const val VIDRIO_REAL = "vidrio_real"
    /** Cuánto desenfoca (unidad de la API de Samsung). */
    const val RADIO_BLUR = 60

    /** El deslizador de Liquid Glass: 0 más transparente, 1 más teñido (de fábrica 0,5, lo medido en iOS 27). */
    const val TINTE = "vidrio_tinte"
    const val TINTE_DE_FABRICA = 0.5f

    val grupos = listOf(
        Grupo(
            "Escritura",
            listOf(
                Opcion(AUTOCORRECCION, "Autocorrección", "Cambia una palabra mal escrita al cerrarla con espacio o un signo. Borrar enseguida la deshace."),
                Opcion(SUGERENCIAS, "Sugerencias de palabras", "Las tres palabras que aparecen sobre las teclas."),
                Opcion(AUTO_MAYUS, "Mayúscula automática", "Pone mayúscula al empezar una oración."),
                Opcion(DOBLE_ESPACIO, "Punto con doble espacio", "Dos espacios seguidos escriben un punto y un espacio."),
                Opcion(APRENDER, "Aprender palabras", "Si deshacés una corrección, no te la vuelve a hacer."),
            ),
        ),
        Grupo(
            "Teclas",
            listOf(
                Opcion(TOQUE_INTELIGENTE, "Toque inteligente", "Agranda, sin que se note, la tecla de la letra más probable. Apagado, cada tecla vale lo que mide."),
                Opcion(BURBUJA, "Vista previa de la tecla", "La burbuja que sube sobre la tecla apretada."),
                Opcion(ACENTOS, "Acentos al mantener apretado", "Mantené una letra para elegir á, é, ñ…"),
                Opcion(CURSOR_EN_ESPACIO, "Mover el cursor con el espacio", "Mantené la barra espaciadora y deslizá."),
                Opcion(
                    NUMEROS_RAPIDOS, "Números rápidos en las letras",
                    "Los números del 1 al 0 aparecen chicos sobre q w e r t y u i o p. Mantené apretada la letra y soltá: escribe el número.",
                ),
                Opcion(
                    PUNTO_Y_COMA, "Punto y coma junto al espacio",
                    "Dos teclas a los costados de la barra espaciadora para escribir . y , sin pasar a los números.",
                ),
                Opcion(VIBRACION, "Vibración al tocar", ""),
            ),
        ),
        Grupo(
            "Desenfoque",
            listOf(
                Opcion(BLUR, "Desenfocar el fondo", "Desenfoca lo que hay detrás del teclado y del buscador de emojis, como el vidrio de iOS. Usa la API de desenfoque de Samsung."),
                Opcion(
                    VIDRIO_REAL, "Vidrio líquido real",
                    "El vidrio de SYB con refracción: deforma lo que hay detrás del teclado, como el de iOS. Un teclado no puede ver la app de atrás " +
                        "por su cuenta: hace falta activar una vez el servicio «Teclado iOS: vidrio» en Accesibilidad (abajo, en Vidrio). " +
                        "Sin eso se ve el vidrio traslúcido de siempre.",
                ),
            ),
        ),
        Grupo(
            "Atajos",
            listOf(
                Opcion(DICTADO_LARGO, "Dictado con Enter", "Mantené apretado Enter para dictar por voz."),
                Opcion(IDIOMA_LARGO, "Idioma con el emoji", "Mantené apretado el botón de emoji para cambiar de idioma."),
                Opcion(
                    BORRAR_DESLIZANDO, "Borrar deslizando",
                    "Mantené apretado borrar y deslizá a la izquierda: aparece una regla, lo que se va a borrar queda marcado en el texto y " +
                        "al soltar se borra. Si volvés hacia la derecha, se achica; si volvés al principio, no se borra nada.",
                ),
            ),
        ),
    )

    private val porDefecto: Map<String, Boolean> =
        grupos.flatMap { it.opciones }.associate { it.clave to it.porDefecto }

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE)

    fun leer(ctx: Context, clave: String): Boolean = prefs(ctx).getBoolean(clave, porDefecto[clave] ?: true)

    fun leerTinte(ctx: Context): Float = prefs(ctx).getFloat(TINTE, TINTE_DE_FABRICA).coerceIn(0f, 1f)

    fun ponerTinte(ctx: Context, v: Float) {
        prefs(ctx).edit().putFloat(TINTE, v.coerceIn(0f, 1f)).apply()
    }

    fun poner(ctx: Context, clave: String, valor: Boolean) {
        prefs(ctx).edit().putBoolean(clave, valor).apply()
    }

    /** Una foto de todos los ajustes, para no ir a leer el archivo en cada toque. */
    class Foto(
        val autocorreccion: Boolean,
        val sugerencias: Boolean,
        val autoMayus: Boolean,
        val dobleEspacio: Boolean,
        val aprender: Boolean,
        val toqueInteligente: Boolean,
        val burbuja: Boolean,
        val acentos: Boolean,
        val cursorEnEspacio: Boolean,
        val vibracion: Boolean,
        val dictadoLargo: Boolean,
        val idiomaLargo: Boolean,
        val tinte: Float,
        val blur: Boolean,
        val borrarDeslizando: Boolean,
        val numerosRapidos: Boolean,
        val puntoYComa: Boolean,
        val vidrioReal: Boolean,
    )

    fun foto(ctx: Context): Foto {
        val p = prefs(ctx)
        fun b(k: String) = p.getBoolean(k, porDefecto[k] ?: true)
        return Foto(
            b(AUTOCORRECCION), b(SUGERENCIAS), b(AUTO_MAYUS), b(DOBLE_ESPACIO), b(APRENDER), b(TOQUE_INTELIGENTE), b(BURBUJA),
            b(ACENTOS), b(CURSOR_EN_ESPACIO), b(VIBRACION), b(DICTADO_LARGO), b(IDIOMA_LARGO),
            p.getFloat(TINTE, TINTE_DE_FABRICA).coerceIn(0f, 1f),
            b(BLUR),
            b(BORRAR_DESLIZANDO), b(NUMEROS_RAPIDOS), b(PUNTO_Y_COMA), b(VIDRIO_REAL),
        )
    }
}
