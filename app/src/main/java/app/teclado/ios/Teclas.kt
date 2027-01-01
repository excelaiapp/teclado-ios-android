package app.teclado.ios

enum class Pantalla { LETRAS, NUMEROS, SIMBOLOS }

enum class Mayus { NO, SI, BLOQ }

enum class Tipo { LETRA, SIMBOLO, SHIFT, BORRAR, MODO, SIMBOLOS_NUMEROS, EMOJI, ESPACIO, RETORNO }

/** Lo que hace la tecla de abajo a la derecha, según el campo (los textos son los de iOS en español). */
enum class Retorno(val etiqueta: String, val prendido: Boolean) {
    INTRO("intro", false),
    IR("ir", true),
    BUSCAR("buscar", true),
    ENVIAR("enviar", true),
    SIGUIENTE("siguiente", true),
    HECHO("aceptar", true),
}

/** Una tecla, con su rectángulo en puntos relativo a la tarjeta. */
class Tecla(
    val tipo: Tipo,
    /** Lo que se dibuja. */
    val etiqueta: String,
    /** Lo que escribe (vacío para las que no escriben). */
    val salida: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    /** El número rápido de esta letra (1 a 0 en la fila de arriba), o null. */
    val numero: String? = null,
) {
    val cx get() = x + w / 2f
    val cy get() = y + h / 2f
    val derecha get() = x + w
    val abajo get() = y + h
    val escribe get() = tipo == Tipo.LETRA || tipo == Tipo.SIMBOLO
}

object Distribucion {

    private const val ES_FILA_1 = "qwertyuiop"
    private const val ES_FILA_2 = "asdfghjklñ"
    private const val EN_FILA_2 = "asdfghjkl"
    private const val FILA_3 = "zxcvbnm"

    private const val NUM_FILA_1 = "1234567890"
    private val NUM_FILA_2 = listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\"")
    private val NUM_FILA_3 = listOf(".", ",", "?", "!", "'")

    private val SIM_FILA_1 = listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "=")
    private val SIM_FILA_2 = listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•")

    fun yFila(fila: Int) = Medidas.TOPE_FILA_1 + fila * Medidas.PASO_FILA

    fun construir(
        p: Pantalla, mayus: Boolean, idioma: String, ret: Retorno,
        puntoYComa: Boolean = false, numerosRapidos: Boolean = false,
    ): List<Tecla> {
        val out = ArrayList<Tecla>(40)
        val wl = Medidas.ANCHO_LETRA
        val paso = wl + Medidas.SEP_H
        val h = Medidas.ALTO_TECLA

        fun fila(y: Float, x0: Float, simbolos: List<String>, ancho: Float, paso: Float, tipo: Tipo) {
            simbolos.forEachIndexed { i, s ->
                out += Tecla(tipo, s, s, x0 + i * paso, y, ancho, h)
            }
        }

        fun letras(texto: String): List<String> =
            texto.map { c -> if (mayus) c.uppercaseChar().toString() else c.toString() }

        when (p) {
            Pantalla.LETRAS -> {
                letras(ES_FILA_1).forEachIndexed { i, l ->
                    out += Tecla(
                        Tipo.LETRA, l, l, Medidas.MARGEN + i * paso, yFila(0), wl, h,
                        if (numerosRapidos) NUM_FILA_1[i].toString() else null,
                    )
                }
                val f2 = if (idioma == "es") ES_FILA_2 else EN_FILA_2
                // En inglés la fila 2 son 9 teclas, centradas.
                val x2 = if (f2.length == 10) Medidas.MARGEN else Medidas.MARGEN + paso / 2f
                fila(yFila(1), x2, letras(f2), wl, paso, Tipo.LETRA)
                val y3 = yFila(2)
                out += Tecla(Tipo.SHIFT, "", "", Medidas.MARGEN, y3, Medidas.ANCHO_ESPECIAL, h)
                fila(y3, Medidas.MARGEN + Medidas.ANCHO_ESPECIAL + Medidas.HUECO_ESPECIAL, letras(FILA_3), wl, paso, Tipo.LETRA)
            }
            Pantalla.NUMEROS, Pantalla.SIMBOLOS -> {
                val f1 = if (p == Pantalla.NUMEROS) NUM_FILA_1.map { it.toString() } else SIM_FILA_1
                val f2 = if (p == Pantalla.NUMEROS) NUM_FILA_2 else SIM_FILA_2
                fila(yFila(0), Medidas.MARGEN, f1, wl, paso, Tipo.SIMBOLO)
                fila(yFila(1), Medidas.MARGEN, f2, wl, paso, Tipo.SIMBOLO)
                val y3 = yFila(2)
                val etiqueta = if (p == Pantalla.NUMEROS) "#+=" else "123"
                out += Tecla(Tipo.SIMBOLOS_NUMEROS, etiqueta, "", Medidas.MARGEN, y3, Medidas.ANCHO_ESPECIAL, h)
                // 5 teclas más anchas entre el cambio y el borrar: 47,67 pt con 6 de separación.
                val x0 = Medidas.MARGEN + Medidas.ANCHO_ESPECIAL + Medidas.HUECO_ESPECIAL
                fila(y3, x0, NUM_FILA_3, 47.67f, 53.67f, Tipo.SIMBOLO)
            }
        }
        out += Tecla(Tipo.BORRAR, "", "", Medidas.ANCHO - Medidas.MARGEN - Medidas.ANCHO_ESPECIAL, yFila(2), Medidas.ANCHO_ESPECIAL, h)

        // Fila de abajo.
        val y4 = yFila(3)
        var x = Medidas.MARGEN
        out += Tecla(Tipo.MODO, if (p == Pantalla.LETRAS) "123" else "ABC", "", x, y4, Medidas.ANCHO_123, h)
        x += Medidas.ANCHO_123 + Medidas.SEP_H
        out += Tecla(Tipo.EMOJI, "", "", x, y4, Medidas.ANCHO_EMOJI, h)
        x += Medidas.ANCHO_EMOJI + Medidas.SEP_H
        val wr = Medidas.ANCHO_RETORNO
        val finEspacio = Medidas.ANCHO - Medidas.MARGEN - wr - Medidas.SEP_H
        if (puntoYComa && p == Pantalla.LETRAS) {
            // La coma a la izquierda de la barra espaciadora y el punto a la derecha: la barra se achica lo que ocupan.
            val wp = Medidas.ANCHO_PUNTUACION
            out += Tecla(Tipo.SIMBOLO, ",", ",", x, y4, wp, h)
            x += wp + Medidas.SEP_H
            val xPunto = finEspacio - wp
            out += Tecla(Tipo.ESPACIO, idioma.uppercase(), " ", x, y4, xPunto - Medidas.SEP_H - x, h)
            out += Tecla(Tipo.SIMBOLO, ".", ".", xPunto, y4, wp, h)
        } else {
            out += Tecla(Tipo.ESPACIO, idioma.uppercase(), " ", x, y4, finEspacio - x, h)
        }
        out += Tecla(Tipo.RETORNO, ret.etiqueta, "\n", Medidas.ANCHO - Medidas.MARGEN - wr, y4, wr, h)
        return out
    }
}
