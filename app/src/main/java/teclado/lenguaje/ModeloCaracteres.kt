package teclado.lenguaje

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Probabilidad de la próxima letra dado lo escrito (modelo de caracteres), Kotlin puro.
 *
 * ############################  ES UN REEMPLAZO  ############################
 * Esto NO es el modelo de caracteres de Apple: char.lm/chlm.dat no se pudo decodificar (ver
 * LEEME.md, sección "chlm.dat"). Es un n-grama de caracteres (orden 3 por defecto) entrenado con
 * las palabras de Unigrams-es + Delta ponderadas por su probabilidad (herramientas/entrenar_caracteres.py),
 * con interpolación Witten-Bell hacia órdenes menores. Cuando se decodifique chlm.dat solo hay que
 * cambiar la carga: la API [siguiente] se mantiene.
 * ##########################################################################
 *
 * Alfabeto de salida: a-z, ñ y ' ' (espacio = fin de palabra). Se ignoran mayúsculas y acentos
 * (las teclas del teclado son las mismas): "Tambi" y "tambí" dan el mismo resultado.
 *
 * Archivo: modelo-caracteres-es-orden3.tsv ("contexto<TAB>caracter<TAB>cuenta"; '^' = inicio de palabra).
 */
class ModeloCaracteres private constructor(
    /** Orden del n-grama: se usan hasta orden-1 caracteres de contexto. */
    val orden: Int,
    private val tablas: Map<String, Seguidores>,
    private val alfabeto: CharArray
) {
    private class Seguidores(val chars: CharArray, val cuentas: DoubleArray) {
        val total: Double = cuentas.sum()
        val distintos: Int get() = chars.size
        fun cuenta(c: Char): Double {
            for (i in chars.indices) if (chars[i] == c) return cuentas[i]
            return 0.0
        }
    }

    /**
     * Probabilidad de cada próximo carácter dado el texto escrito antes ([previo], puede incluir
     * palabras anteriores; solo cuenta la palabra en curso). La suma de los valores es 1.
     * Si [previo] está vacío o termina en espacio/signo, es la distribución de la primera letra.
     */
    fun siguiente(previo: String): Map<Char, Float> {
        val ctx = contexto(previo)
        // cadena de contextos de más largo a más corto: "^ho" -> "ho" -> "o" -> ""
        val cadena = ArrayList<String>(orden + 1)
        var h = ctx
        while (true) {
            cadena.add(h)
            if (h.isEmpty()) break
            h = h.substring(1)
        }
        val n = alfabeto.size
        val p = DoubleArray(n) { 1.0 / n }
        for (idx in cadena.indices.reversed()) {
            val s = tablas[cadena[idx]] ?: continue
            val denom = s.total + s.distintos
            for (i in 0 until n) p[i] = (s.cuenta(alfabeto[i]) + s.distintos * p[i]) / denom
        }
        val suma = p.sum()
        val res = LinkedHashMap<Char, Float>(n * 2)
        for (i in 0 until n) res[alfabeto[i]] = (p[i] / suma).toFloat()
        return res
    }

    /** Probabilidad de que el próximo carácter sea [c] (' ' = fin de palabra). 0 si no está en el alfabeto. */
    fun probabilidad(previo: String, c: Char): Float = siguiente(previo)[plegarLetra(c.lowercaseChar()) ?: c] ?: 0f

    /** Las [n] letras más probables, de mayor a menor. */
    fun mejores(previo: String, n: Int = 5): List<Pair<Char, Float>> =
        siguiente(previo).entries.sortedByDescending { it.value }.take(n).map { it.key to it.value }

    private fun contexto(previo: String): String {
        val letras = StringBuilder()
        var i = previo.length - 1
        while (i >= 0 && letras.length < orden - 1) {
            val l = plegarLetra(previo[i].lowercaseChar()) ?: break
            letras.append(l)
            i--
        }
        letras.reverse()
        // Si hay menos letras que el contexto máximo, se llegó al inicio de la palabra: marcador '^'.
        return if (letras.length < orden - 1) "^$letras" else letras.toString()
    }

    companion object {
        private const val ALFA = "abcdefghijklmnopqrstuvwxyzñ"

        /** Letra sin acento (a-z, ñ) o null si no es una letra del alfabeto. */
        internal fun plegarLetra(ch: Char): Char? = when (ch) {
            in 'a'..'z', 'ñ' -> ch
            'á', 'à', 'â', 'ä', 'ã', 'å', 'ā' -> 'a'
            'é', 'è', 'ê', 'ë', 'ē' -> 'e'
            'í', 'ì', 'î', 'ï' -> 'i'
            'ó', 'ò', 'ô', 'ö', 'õ', 'ō' -> 'o'
            'ú', 'ù', 'û', 'ü' -> 'u'
            'ç' -> 'c'
            else -> null
        }

        /**
         * Carga modelo-caracteres-es-orden3.tsv.
         * @param muestraEfectiva las cuentas del archivo (prob*1e9) se reescalan para que el total del
         * contexto vacío valga esto; así el suavizado Witten-Bell deja algo de masa a lo no visto.
         */
        @JvmStatic
        @JvmOverloads
        fun cargar(entrada: InputStream, muestraEfectiva: Double = 200_000.0): ModeloCaracteres {
            var orden = 3
            val acum = HashMap<String, MutableList<Pair<Char, Double>>>()
            BufferedReader(InputStreamReader(entrada, StandardCharsets.UTF_8)).useLines { lineas ->
                for (linea in lineas) {
                    if (linea.isEmpty()) continue
                    if (linea[0] == '#') {
                        if (linea.startsWith("#orden\t")) orden = linea.substring(7).trim().toInt()
                        continue
                    }
                    val c = linea.split('\t')
                    if (c.size < 3 || c[1].length != 1) continue
                    val cuenta = c[2].trim().toDoubleOrNull() ?: continue
                    acum.getOrPut(c[0]) { ArrayList() }.add(c[1][0] to cuenta)
                }
            }
            val raiz = acum[""]?.sumOf { it.second } ?: 1.0
            val escala = muestraEfectiva / raiz
            val tablas = HashMap<String, Seguidores>(acum.size * 2)
            for ((k, v) in acum) tablas[k] = Seguidores(CharArray(v.size) { v[it].first }, DoubleArray(v.size) { v[it].second * escala })
            val alfabeto = (ALFA + " ").toCharArray()
            return ModeloCaracteres(orden, tablas, alfabeto)
        }
    }
}
