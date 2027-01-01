package teclado.lenguaje

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Modelo de lenguaje en español para un teclado: completar, corregir, validar y sugerir la
 * siguiente palabra. Kotlin puro (solo java.io / stdlib), sin Android.
 *
 * Datos: palabras-es.tsv (columnas: palabra, logp10, region, cat_hex, meta_hex), que sale del
 * lexicón Unigrams-es + Delta-es_ES/MX de Apple (ver LEEME.md). logp10 = log10(probabilidad).
 *
 * Memoria: todo vive en arreglos primitivos (sin un String por palabra). Con las 1,13 M de
 * entradas son ~45 MB; con umbralLogP = -7.0 (368 mil entradas) son ~15 MB.
 *
 * Búsqueda: las entradas se ordenan por su "clave plegada" (minúsculas, sin acentos, 1 byte por
 * letra, ñ aparte). Completar = búsqueda binaria de rango por prefijo. Corregir = recorrido de un
 * "trie virtual" sobre ese arreglo ordenado con distancia de edición ponderada (teclas vecinas de
 * QWERTY, confusiones b/v, c/s/z, g/j, h muda, letras repetidas, transposición).
 */
class ModeloLenguaje private constructor(
    private val total: Int,
    private val claves: ByteArray,
    private val claveOff: IntArray,
    private val visibles: ByteArray,
    private val visOff: IntArray,
    private val logp: ShortArray,
    private val banderas: ByteArray,
    private val orden: IntArray
) {
    /** Cantidad de palabras cargadas. */
    val tamano: Int get() = total

    private var bigramas: Map<String, List<String>> = emptyMap()
    private val frecuentes: IntArray by lazy { calcularFrecuentes(400) }

    // ------------------------------------------------------------------ API pública

    /** ¿Es una palabra del léxico? Distingue acentos (tambien = false, también = true); ignora mayúsculas. */
    fun esPalabra(palabra: String): Boolean {
        if (palabra.isEmpty()) return false
        val minus = palabra.lowercase()
        val clave = plegar(minus)
        var i = limiteInferior(clave)
        while (i < total) {
            val e = orden[i]
            if (compararPrefijo(e, clave) != 0 || claveOff[e + 1] - claveOff[e] != clave.size) break
            if (visible(e).lowercase() == minus) return true
            i++
        }
        return false
    }

    /** log10 de la probabilidad unigrama de la palabra (la forma más probable), o null si no existe. */
    fun logProb(palabra: String): Double? {
        val minus = palabra.lowercase()
        val clave = plegar(minus)
        var i = limiteInferior(clave)
        var mejor: Double? = null
        while (i < total) {
            val e = orden[i]
            if (compararPrefijo(e, clave) != 0 || claveOff[e + 1] - claveOff[e] != clave.size) break
            if (visible(e).lowercase() == minus) {
                val v = logp[e] / 1000.0
                if (mejor == null || v > mejor) mejor = v
            }
            i++
        }
        return mejor
    }

    /**
     * Candidatos de autocompletado para un prefijo, ordenados por probabilidad. Ignora acentos y
     * mayúsculas al buscar (tambi -> también). No devuelve palabras ofensivas.
     */
    fun completar(prefijo: String, n: Int = 5): List<String> {
        if (n <= 0) return emptyList()
        if (prefijo.isEmpty()) return frecuentes.take(n).map { adaptar(visible(it), "") }
        val clave = plegar(prefijo.lowercase())
        val lo = limiteInferior(clave)
        val hi = limiteSuperiorPrefijo(clave, lo)
        val top = Seleccion(n * 3)
        for (i in lo until hi) {
            val e = orden[i]
            val f = banderas[e].toInt()
            if (f and OFENSIVA != 0) continue
            var puntaje = logp[e] / 1000.0
            if (f and SENSIBLE != 0) puntaje -= 0.3
            top.agregar(e, puntaje)
        }
        return resultadosUnicos(top, prefijo, n)
    }

    /**
     * Correcciones para una palabra escrita (la mejor primero). Incluye la propia palabra si es
     * válida y no hay algo claramente mejor. Maneja acentos faltantes, teclas vecinas, letras
     * repetidas, h muda, b/v, c/s/z, g/j, transposiciones y abreviaturas tipo "tbn" -> también.
     */
    fun corregir(palabra: String, n: Int = 5): List<String> {
        if (n <= 0 || palabra.isBlank()) return emptyList()
        val original = palabra.trim()
        val tipeada = plegar(original.lowercase())
        if (tipeada.isEmpty()) return emptyList()
        val minusOrig = original.lowercase()
        val top = Seleccion(48)

        val m = tipeada.size
        val maxCosto = when {
            m <= 1 -> 0.5
            m == 2 -> 1.05
            m == 3 -> 1.3
            m <= 5 -> 1.75
            m <= 7 -> 2.05
            else -> 2.45
        }
        val busq = Busqueda(tipeada, maxCosto)
        busq.recorrer(0, total, 0)
        for (k in 0 until busq.cantidad) {
            val e = busq.ids[k]
            val costo = busq.costos[k]
            val f = banderas[e].toInt()
            var puntaje = logp[e] / 1000.0 - PESO_COSTO * costo
            if (costo == 0.0 && visible(e).lowercase() != minusOrig) puntaje -= 0.1 // acento distinto
            top.agregar(e, puntaje)
        }

        // Abreviaturas sin vocales ("tbn", "tmb", "dsp"): expandir por subsecuencia.
        if (m in 2..5 && tipeada.none { esVocal(it) }) {
            for ((e, puntaje) in expandirAbreviatura(tipeada, 12)) top.agregar(e, puntaje)
        }
        return resultadosUnicos(top, original, n)
    }

    /**
     * Distribución de la próxima letra dada la palabra en curso [prefijo] (sin las palabras
     * anteriores), calculada exactamente sobre el léxico: P(c | prefijo) = masa de las palabras que
     * empiezan con prefijo+c / masa de las que empiezan con prefijo. ' ' = la palabra termina ahí.
     * Es lo mismo que hacen los cursores del lexicón de Apple (LXCursorPrefixProbability) y sirve
     * para agrandar de forma invisible el área de la tecla más probable. Ignora acentos y
     * mayúsculas (las teclas son las mismas). Devuelve un mapa vacío si ninguna palabra empieza con
     * el prefijo (palabra mal escrita): en ese caso usar [ModeloCaracteres.siguiente].
     * La suma de los valores es 1. Tarda ~1 ms para prefijos de 1+ letras y ~15 ms para el vacío.
     */
    fun siguienteLetra(prefijo: String): Map<Char, Float> {
        val clave = plegar(prefijo.lowercase())
        val lo = limiteInferior(clave)
        val hi = limiteSuperiorPrefijo(clave, lo)
        if (lo >= hi) return emptyMap()
        val d = clave.size
        val masa = DoubleArray(128)
        var total = 0.0
        for (pasada in 0..1) {                       // 1ª pasada: palabras no raras; 2ª (si no hubo): todas
            for (i in lo until hi) {
                val e = orden[i]
                if (pasada == 0 && logp[e] < UMBRAL_CORRECCION) continue
                val w = POTENCIAS[(-logp[e]).coerceIn(0, POTENCIAS.size - 1)]
                val c = if (claveOff[e + 1] - claveOff[e] == d) ' '.code else claves[claveOff[e] + d].toInt()
                if (c == BYTE_OTRO.toInt()) continue
                masa[c] += w
                total += w
            }
            if (total > 0.0) break
        }
        if (total <= 0.0) return emptyMap()
        val res = LinkedHashMap<Char, Float>()
        val ordenado = (0 until 128).filter { masa[it] > 0.0 }.sortedByDescending { masa[it] }
        for (c in ordenado) res[if (c == BYTE_NIE.toInt()) 'ñ' else c.toChar()] = (masa[c] / total).toFloat()
        return res
    }

    /**
     * Palabras que suelen seguir a [previa]. Solo hay datos de frases nombradas (Phrases-es), no
     * un bigrama real: si no hay pares para [previa], devuelve las palabras más frecuentes.
     */
    fun siguientePalabra(previa: String, n: Int = 5): List<String> {
        if (n <= 0) return emptyList()
        val ultima = previa.trim().substringAfterLast(' ').lowercase()
        val lista = ArrayList<String>(n)
        bigramas[ultima]?.let { for (w in it) { if (lista.size >= n) break; lista.add(w) } }
        if (lista.size < n) {
            for (e in frecuentes) {
                if (lista.size >= n) break
                val w = visible(e)
                if (w.lowercase() != ultima && w !in lista) lista.add(w)
            }
        }
        return lista
    }

    /**
     * Carga frases-es.tsv (columnas previa, siguiente, peso, region) para [siguientePalabra].
     * Las líneas que empiezan con # se ignoran.
     */
    fun cargarFrases(entrada: InputStream) {
        val mapa = HashMap<String, MutableList<Pair<String, Long>>>()
        BufferedReader(InputStreamReader(entrada, StandardCharsets.UTF_8)).useLines { lineas ->
            for (linea in lineas) {
                if (linea.isEmpty() || linea[0] == '#') continue
                val c = linea.split('\t')
                if (c.size < 3) continue
                val peso = c[2].toLongOrNull() ?: continue
                mapa.getOrPut(c[0].lowercase()) { ArrayList() }.add(c[1] to peso)
            }
        }
        val res = HashMap<String, List<String>>(mapa.size * 2)
        for ((k, v) in mapa) res[k] = v.sortedByDescending { it.second }.map { it.first }.distinct()
        bigramas = res
    }

    // ------------------------------------------------------------------ internos

    private fun visible(e: Int): String =
        String(visibles, visOff[e], visOff[e + 1] - visOff[e], StandardCharsets.UTF_8)

    private fun adaptar(candidata: String, original: String): String {
        if (original.isEmpty()) return candidata
        val letras = original.filter { it.isLetter() }
        if (letras.length > 1 && letras.all { it.isUpperCase() }) return candidata.uppercase()
        if (original[0].isUpperCase() && candidata.isNotEmpty() && candidata[0].isLowerCase())
            return candidata.replaceFirstChar { it.uppercaseChar() }
        return candidata
    }

    private fun resultadosUnicos(top: Seleccion, original: String, n: Int): List<String> {
        val vistos = HashSet<String>()
        val res = ArrayList<String>(n)
        for (e in top.ordenados()) {
            val w = adaptar(visible(e), original)
            if (vistos.add(w.lowercase())) {
                res.add(w)
                if (res.size >= n) break
            }
        }
        return res
    }

    private fun calcularFrecuentes(cuantos: Int): IntArray {
        val top = Seleccion(cuantos)
        for (e in 0 until total) {
            val f = banderas[e].toInt()
            if (f and (OFENSIVA or PROPIO or SENSIBLE) != 0) continue
            if (claveOff[e + 1] - claveOff[e] < 2) continue
            top.agregar(e, logp[e] / 1000.0)
        }
        return top.ordenados().toIntArray()
    }

    /** Posición ordenada de la primera entrada cuya clave es >= [clave]. */
    private fun limiteInferior(clave: ByteArray): Int {
        var lo = 0
        var hi = total
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compararClave(orden[mid], clave) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Fin (exclusivo) del rango de entradas cuya clave empieza con [prefijo]; [desde] = límite inferior. */
    private fun limiteSuperiorPrefijo(prefijo: ByteArray, desde: Int): Int {
        var lo = desde
        var hi = total
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compararPrefijo(orden[mid], prefijo) <= 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Compara la clave completa de la entrada [e] con [clave]. */
    private fun compararClave(e: Int, clave: ByteArray): Int {
        var i = claveOff[e]
        val fin = claveOff[e + 1]
        var j = 0
        while (i < fin && j < clave.size) {
            val d = claves[i] - clave[j]
            if (d != 0) return d
            i++; j++
        }
        return (fin - i) - (clave.size - j)
    }

    /** Compara los primeros bytes de la clave de [e] con [prefijo]: 0 si la clave empieza con él. */
    private fun compararPrefijo(e: Int, prefijo: ByteArray): Int {
        var i = claveOff[e]
        val fin = claveOff[e + 1]
        var j = 0
        while (j < prefijo.size) {
            if (i >= fin) return -1
            val d = claves[i] - prefijo[j]
            if (d != 0) return d
            i++; j++
        }
        return 0
    }

    /** Palabras con la misma primera y última letra que contienen las letras escritas en orden. */
    private fun expandirAbreviatura(t: ByteArray, cuantos: Int): List<Pair<Int, Double>> {
        val pref = byteArrayOf(t[0])
        val lo = limiteInferior(pref)
        val hi = limiteSuperiorPrefijo(pref, lo)
        val top = Seleccion(cuantos)
        for (i in lo until hi) {
            val e = orden[i]
            val f = banderas[e].toInt()
            if (f and (OFENSIVA or PROPIO) != 0) continue
            val ini = claveOff[e]
            val largo = claveOff[e + 1] - ini
            if (largo <= t.size || largo > t.size + 6) continue
            if (claves[ini + largo - 1] != t[t.size - 1]) continue
            var k = 1
            for (p in 1 until largo) if (k < t.size && claves[ini + p] == t[k]) k++
            if (k != t.size) continue
            top.agregar(e, logp[e] / 1000.0 - 0.5)
        }
        return top.ordenados().map { it to (logp[it] / 1000.0 - 0.5) }
    }

    /** Lista acotada de los mejores (id, puntaje); sin duplicar ids. */
    private class Seleccion(private val cap: Int) {
        private val ids = IntArray(cap)
        private val ptj = DoubleArray(cap)
        private var cant = 0

        fun agregar(id: Int, puntaje: Double) {
            for (k in 0 until cant) {
                if (ids[k] == id) {
                    if (puntaje > ptj[k]) { ptj[k] = puntaje; subir(k) }
                    return
                }
            }
            if (cant == cap) {
                if (puntaje <= ptj[cap - 1]) return
                cant--
            }
            var k = cant
            while (k > 0 && ptj[k - 1] < puntaje) { ids[k] = ids[k - 1]; ptj[k] = ptj[k - 1]; k-- }
            ids[k] = id; ptj[k] = puntaje
            cant++
        }

        private fun subir(desde: Int) {
            var k = desde
            while (k > 0 && ptj[k - 1] < ptj[k]) {
                val ti = ids[k]; ids[k] = ids[k - 1]; ids[k - 1] = ti
                val tp = ptj[k]; ptj[k] = ptj[k - 1]; ptj[k - 1] = tp
                k--
            }
        }

        fun ordenados(): List<Int> = (0 until cant).map { ids[it] }
    }

    /** Recorrido DFS del arreglo ordenado con filas de programación dinámica (Damerau ponderado). */
    private inner class Busqueda(val t: ByteArray, val maxCosto: Double) {
        val m = t.size
        private val maxProf = minOf(m + 9, 34)
        private val filas = Array(maxProf + 2) { DoubleArray(m + 1) }
        private val camino = ByteArray(maxProf + 2)
        var ids = IntArray(256)
        var costos = DoubleArray(256)
        var cantidad = 0
        private var visitados = 0

        init {
            for (j in 1..m) filas[0][j] = filas[0][j - 1] + costoBorrar(t[j - 1], if (j > 1) t[j - 2] else 0, j == 1)
        }

        private fun guardar(e: Int, costo: Double) {
            if (cantidad == ids.size) { ids = ids.copyOf(cantidad * 2); costos = costos.copyOf(cantidad * 2) }
            ids[cantidad] = e; costos[cantidad] = costo; cantidad++
        }

        /** Entradas de orden[lo, hi) comparten sus primeros [d] bytes (= camino[0, d)). */
        fun recorrer(lo: Int, hi: Int, d: Int) {
            var i = lo
            // entradas cuya clave termina exactamente aquí
            while (i < hi && claveOff[orden[i] + 1] - claveOff[orden[i]] == d) {
                val e = orden[i]
                val costo = filas[d][m]
                if (costo <= maxCosto) {
                    val lp = logp[e]
                    val f = banderas[e].toInt()
                    val rara = lp < UMBRAL_CORRECCION
                    val ofensiva = f and OFENSIVA != 0
                    if (costo == 0.0 || (!rara && !ofensiva)) guardar(e, costo)
                }
                i++
            }
            if (d >= maxProf) return
            while (i < hi) {
                val c = claves[claveOff[orden[i]] + d]
                var j = i + 1
                // límite superior del bloque con el mismo byte en la posición d (búsqueda binaria)
                var a = j
                var b = hi
                while (a < b) {
                    val mid = (a + b) ushr 1
                    val e2 = orden[mid]
                    if (claves[claveOff[e2] + d] <= c) a = mid + 1 else b = mid
                }
                j = a
                if (++visitados <= MAX_NODOS) {
                    camino[d] = c
                    if (calcularFila(d, c) <= maxCosto) recorrer(i, j, d + 1)
                }
                i = j
            }
        }

        /** Calcula filas[d + 1] al agregar el byte [c]; devuelve el mínimo de la fila. */
        private fun calcularFila(d: Int, c: Byte): Double {
            val p = filas[d]
            val q = filas[d + 1]
            val previo: Byte = if (d > 0) camino[d - 1] else 0
            val ins = costoInsertar(c, previo, d == 0)
            q[0] = p[0] + ins
            var mn = q[0]
            for (j in 1..m) {
                val tj = t[j - 1]
                var mejor = p[j] + ins
                val v2 = q[j - 1] + costoBorrar(tj, if (j > 1) t[j - 2] else 0, j == 1)
                if (v2 < mejor) mejor = v2
                val v3 = p[j - 1] + costoSustituir(tj, c, d == 0)
                if (v3 < mejor) mejor = v3
                if (d >= 1 && j >= 2 && t[j - 1] == camino[d - 1] && t[j - 2] == c && t[j - 1] != c) {
                    val v4 = filas[d - 1][j - 2] + COSTO_TRANSPOSICION
                    if (v4 < mejor) mejor = v4
                }
                q[j] = mejor
                if (mejor < mn) mn = mejor
            }
            return mn
        }
    }

    // ------------------------------------------------------------------ carga

    companion object {
        private const val PROPIO = 1
        private const val META_80 = 2 // bit 0x80 de meta: significado no determinado (ver LEEME); hoy no se usa para rankear
        private const val OFENSIVA = 4
        private const val SENSIBLE = 8
        private const val SOLO_ES = 16
        private const val SOLO_MX = 32

        private const val PESO_COSTO = 1.3
        private const val UMBRAL_CORRECCION = -6900 // logp10 * 1000: no se sugieren palabras más raras que 10^-6,9
        private const val COSTO_TRANSPOSICION = 0.55
        private const val MAX_NODOS = 600_000

        /** POTENCIAS[k] = 10^(-k/1000): probabilidad lineal a partir de logp10*1000 (negativo). */
        private val POTENCIAS = DoubleArray(9001) { Math.pow(10.0, -it / 1000.0) }

        private const val BYTE_NIE: Byte = 0x7B // ñ
        private const val BYTE_OTRO: Byte = 0x7C

        /**
         * Carga palabras-es.tsv.
         * @param umbralLogP descarta palabras con logp10 menor (más raras). -99 = todas (1,13 M).
         * @param incluirSoloEspana false descarta palabras que solo existen en el Delta de España.
         */
        @JvmStatic
        @JvmOverloads
        fun cargar(
            palabras: InputStream,
            umbralLogP: Double = -99.0,
            incluirSoloEspana: Boolean = true
        ): ModeloLenguaje {
            val claves = BufferBytes(8 shl 20)
            val vis = BufferBytes(8 shl 20)
            var claveOff = IntArray(1 shl 16)
            var visOff = IntArray(1 shl 16)
            var logp = ShortArray(1 shl 16)
            var banderas = ByteArray(1 shl 16)
            var n = 0
            val tmp = ByteArray(256)

            BufferedReader(InputStreamReader(palabras, StandardCharsets.UTF_8), 1 shl 16).use { lector ->
                while (true) {
                    val linea = lector.readLine() ?: break
                    if (linea.isEmpty() || linea[0] == '#') continue
                    val t1 = linea.indexOf('\t')
                    if (t1 <= 0) continue
                    val t2 = linea.indexOf('\t', t1 + 1)
                    val t3 = if (t2 > 0) linea.indexOf('\t', t2 + 1) else -1
                    val t4 = if (t3 > 0) linea.indexOf('\t', t3 + 1) else -1
                    val lp = linea.substring(t1 + 1, if (t2 > 0) t2 else linea.length).toDoubleOrNull() ?: continue
                    if (lp < umbralLogP) continue
                    val region = if (t3 > 0) linea.substring(t2 + 1, t3) else "*"
                    if (!incluirSoloEspana && region == "ES") continue
                    val cat = if (t4 > 0) linea.substring(t3 + 1, t4).toIntOrNull(16) ?: 0 else 0
                    val meta = if (t4 > 0) linea.substring(t4 + 1).toLongOrNull(16)?.toInt() ?: 0 else 0
                    val palabra = linea.substring(0, t1)

                    if (n + 1 >= claveOff.size) {
                        val nuevo = claveOff.size * 2
                        claveOff = claveOff.copyOf(nuevo); visOff = visOff.copyOf(nuevo)
                        logp = logp.copyOf(nuevo); banderas = banderas.copyOf(nuevo)
                    }
                    claveOff[n] = claves.tam
                    visOff[n] = vis.tam
                    // clave plegada (1 byte por carácter)
                    var largo = 0
                    val bytesClave = if (palabra.length <= tmp.size) tmp else ByteArray(palabra.length)
                    for (ch in palabra) bytesClave[largo++] = plegarCaracter(ch.lowercaseChar())
                    claves.anadir(bytesClave, largo)
                    val bv = palabra.toByteArray(StandardCharsets.UTF_8)
                    vis.anadir(bv, bv.size)

                    logp[n] = Math.round(lp * 1000.0).toShort()
                    var f = 0
                    if (meta and 1 != 0) f = f or PROPIO
                    if (meta and 0x80 != 0) f = f or META_80
                    if (meta and 0x3800000 != 0) f = f or OFENSIVA
                    if (cat != 0) f = f or SENSIBLE
                    if (region == "ES") f = f or SOLO_ES
                    if (region == "MX") f = f or SOLO_MX
                    banderas[n] = f.toByte()
                    n++
                }
            }
            claveOff[n] = claves.tam
            visOff[n] = vis.tam
            val cOff = claveOff.copyOf(n + 1)
            val vOff = visOff.copyOf(n + 1)
            val kb = claves.recortar()
            val vb = vis.recortar()
            val lg = logp.copyOf(n)
            val bd = banderas.copyOf(n)
            val orden = ordenarPorClave(n, kb, cOff)
            return ModeloLenguaje(n, kb, cOff, vb, vOff, lg, bd, orden)
        }

        /** Ordenamiento por mezcla (estable) de ids por clave; estable => a igual clave queda primero la más probable. */
        private fun ordenarPorClave(n: Int, claves: ByteArray, off: IntArray): IntArray {
            var a = IntArray(n) { it }
            var b = IntArray(n)
            fun cmp(x: Int, y: Int): Int {
                var i = off[x]
                var j = off[y]
                val ei = off[x + 1]
                val ej = off[y + 1]
                while (i < ei && j < ej) {
                    val d = claves[i] - claves[j]
                    if (d != 0) return d
                    i++; j++
                }
                return (ei - i) - (ej - j)
            }
            // ordenar bloques de 8 con inserción
            val bloque = 8
            var s = 0
            while (s < n) {
                val e = minOf(s + bloque, n)
                for (i in s + 1 until e) {
                    val v = a[i]
                    var k = i - 1
                    while (k >= s && cmp(a[k], v) > 0) { a[k + 1] = a[k]; k-- }
                    a[k + 1] = v
                }
                s = e
            }
            var ancho = bloque
            while (ancho < n) {
                var ini = 0
                while (ini < n) {
                    val medio = minOf(ini + ancho, n)
                    val fin = minOf(ini + 2 * ancho, n)
                    var i = ini
                    var j = medio
                    var k = ini
                    while (i < medio && j < fin) b[k++] = if (cmp(a[j], a[i]) < 0) a[j++] else a[i++]
                    while (i < medio) b[k++] = a[i++]
                    while (j < fin) b[k++] = a[j++]
                    ini = fin
                }
                val t = a; a = b; b = t
                ancho *= 2
            }
            return a
        }

        // ---- clave plegada y costos de edición

        internal fun plegarCaracter(ch: Char): Byte = when (ch) {
            in 'a'..'z' -> ch.code.toByte()
            'ñ' -> BYTE_NIE
            'á', 'à', 'â', 'ä', 'ã', 'å', 'ā' -> 'a'.code.toByte()
            'é', 'è', 'ê', 'ë', 'ē' -> 'e'.code.toByte()
            'í', 'ì', 'î', 'ï' -> 'i'.code.toByte()
            'ó', 'ò', 'ô', 'ö', 'õ', 'ō' -> 'o'.code.toByte()
            'ú', 'ù', 'û', 'ü' -> 'u'.code.toByte()
            'ç' -> 'c'.code.toByte()
            else -> if (ch.code in 0x21..0x7A) ch.code.toByte() else BYTE_OTRO
        }

        internal fun plegar(s: String): ByteArray {
            val r = ByteArray(s.length)
            for (i in s.indices) r[i] = plegarCaracter(s[i])
            return r
        }

        private fun esVocal(b: Byte): Boolean =
            b == 'a'.code.toByte() || b == 'e'.code.toByte() || b == 'i'.code.toByte() ||
                b == 'o'.code.toByte() || b == 'u'.code.toByte()

        private const val H: Byte = 'h'.code.toByte()

        private fun costoInsertar(c: Byte, previo: Byte, inicio: Boolean): Double = when {
            c == H -> 0.35
            c == previo -> 0.3
            inicio -> 1.4
            else -> 1.0
        }

        private fun costoBorrar(tj: Byte, previoTipeado: Byte, inicio: Boolean): Double = when {
            tj == H -> 0.35
            tj == previoTipeado -> 0.3
            inicio -> 1.4
            else -> 1.0
        }

        private fun costoSustituir(a: Byte, b: Byte, inicio: Boolean): Double {
            if (a == b) return 0.0
            val base = when {
                sonVecinas(a, b) -> 0.45
                sonFoneticas(a, b) -> 0.35
                a == 'n'.code.toByte() && b == BYTE_NIE -> 0.3
                a == BYTE_NIE && b == 'n'.code.toByte() -> 0.5
                else -> 1.0
            }
            return if (inicio && base >= 0.45) base + 0.4 else base
        }

        // Teclado QWERTY (la ñ a la derecha de la l)
        private val FILAS = arrayOf("qwertyuiop", "asdfghjkl{", "zxcvbnm")
        private val POS = IntArray(128) { -1 }

        init {
            for (r in FILAS.indices) for (c in FILAS[r].indices) POS[FILAS[r][c].code] = r * 16 + c
        }

        private fun sonVecinas(a: Byte, b: Byte): Boolean {
            val pa = POS.getOrElse(a.toInt()) { -1 }
            val pb = POS.getOrElse(b.toInt()) { -1 }
            if (pa < 0 || pb < 0) return false
            val ra = pa shr 4; val ca = pa and 15
            val rb = pb shr 4; val cb = pb and 15
            val dr = rb - ra
            val dc = cb - ca
            return when (dr) {
                0 -> dc == 1 || dc == -1
                -1 -> dc == 0 || dc == 1      // fila de arriba: misma columna y la de la derecha
                1 -> dc == 0 || dc == -1      // fila de abajo: misma columna y la de la izquierda
                else -> false
            }
        }

        private val FONETICAS = arrayOf("bv", "cs", "cz", "sz", "ck", "cq", "kq", "gj", "iy", "ll", "xs")

        private fun sonFoneticas(a: Byte, b: Byte): Boolean {
            val x = a.toInt().toChar()
            val y = b.toInt().toChar()
            for (p in FONETICAS) if ((p[0] == x && p[1] == y) || (p[0] == y && p[1] == x)) return true
            return false
        }
    }

    /** Buffer de bytes con crecimiento 1,5x. */
    private class BufferBytes(capInicial: Int) {
        var datos = ByteArray(capInicial)
        var tam = 0
        fun anadir(src: ByteArray, largo: Int) {
            if (tam + largo > datos.size) datos = datos.copyOf(maxOf(datos.size * 3 / 2, tam + largo))
            System.arraycopy(src, 0, datos, tam, largo)
            tam += largo
        }
        fun recortar(): ByteArray = if (tam == datos.size) datos else datos.copyOf(tam)
    }
}
