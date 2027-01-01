package app.teclado.ios

import java.text.BreakIterator

/**
 * El texto que hay antes del cursor, cortado en caracteres (como los ve una persona: un emoji con su tono de piel o una
 * bandera son uno solo) y en palabras. Con eso se sabe qué marca la regla de «borrar deslizando» según cuánto se corrió el dedo.
 *
 * Idea del tuit de @heymikesun (30/12/2026): mantener apretado borrar y deslizar; la tecla pasa a ser una perilla que corre
 * por una regla, el texto que se va a borrar queda marcado y al soltar se borra. Volver hacia atrás lo achica.
 *
 * Medida: hasta [Medidas.CARACTERES_FINOS] caracteres, uno cada [Medidas.PASO_CARACTER] pt (se afina de a una letra); de ahí en
 * más cada [Medidas.PASO_PALABRA] pt suma una palabra entera, así un texto largo entra en el recorrido de la regla.
 */
class ReglaBorrado(texto: String) {

    /** `cortes[g]`: unidades UTF-16 que hay que retroceder desde el cursor para marcar g caracteres. */
    private val cortes: IntArray

    /** Cantidades de caracteres con las que la marca empieza justo donde empieza una palabra (sólo las más allá de los finos). */
    private val palabras: IntArray

    /** Cuántos caracteres hay en total antes del cursor (lo que se leyó, como mucho 400 unidades). */
    val total: Int

    init {
        val it = BreakIterator.getCharacterInstance()
        it.setText(texto)
        val limites = ArrayList<Int>()
        var b = it.first()
        while (b != BreakIterator.DONE) { limites += b; b = it.next() }
        if (limites.isEmpty() || limites.last() != texto.length) limites += texto.length
        val n = limites.size - 1
        total = n
        cortes = IntArray(n + 1) { g -> texto.length - limites[n - g] }

        fun blanco(i: Int) = texto.substring(limites[i], limites[i + 1]).isBlank()
        val lista = ArrayList<Int>()
        for (g in Medidas.CARACTERES_FINOS + 1..n) {
            val i = n - g
            if (!blanco(i) && (i == 0 || blanco(i - 1))) lista += g
        }
        palabras = lista.toIntArray()
    }

    /** El «número» de la regla para un dedo corrido [d] pt hacia la izquierda: cuántos pasos finos y, después, cuántas palabras. */
    fun unidad(d: Float): Int {
        val fino = Medidas.CARACTERES_FINOS
        val finoPt = fino * Medidas.PASO_CARACTER
        return if (d < finoPt) (d / Medidas.PASO_CARACTER).toInt() else fino + ((d - finoPt) / Medidas.PASO_PALABRA).toInt()
    }

    /** Cuántos caracteres marca esa unidad: los primeros de a uno y después hasta el principio de la palabra siguiente. */
    fun caracteres(unidad: Int): Int {
        val fino = Medidas.CARACTERES_FINOS
        if (unidad <= fino) return minOf(unidad, total)
        if (palabras.isEmpty()) return total
        return palabras[minOf(unidad - fino, palabras.size) - 1]
    }

    /** Unidades UTF-16 que ocupan esos caracteres: lo que se le pide al campo de texto. */
    fun utf16(caracteres: Int): Int = cortes[caracteres.coerceIn(0, total)]
}
