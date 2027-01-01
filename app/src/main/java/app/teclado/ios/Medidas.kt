package app.teclado.ios

/**
 * Medidas del teclado de iPhone (iOS 27, iPhone 17e, 390 x 844 pt), todas en puntos y relativas a la tarjeta
 * (y = 0 es el borde de arriba de la tarjeta). Salen de medir el teclado real en el simulador, a 3x:
 * capturas nativas de 1170 x 2532 px y posiciones de cada tecla leídas de la accesibilidad.
 *
 * La pantalla del S25 Ultra mide 384 dp de ancho contra los 390 pt del iPhone, así que la vista escala todo por
 * ancho / 390 y el teclado queda del mismo tamaño relativo.
 */
object Medidas {
    const val ANCHO = 390f

    /** Donde terminan las teclas de la fila de abajo (en el iPhone seguía una franja de 71 pt con el globo y el micrófono; acá se sacó). */
    const val FIN_FILA_4 = 257.7f

    /**
     * Cuánto queda desde el borde de abajo de la última fila hasta el borde de abajo de la pantalla, contando la barra de
     * navegación. Samsung dibuja ahí una barra con sus botones de «cambiar teclado» y «bajar teclado»: en el S25 Ultra empieza
     * unos 31 pt sobre el borde y con 34 quedaba pegada a las teclas. El margen es del tamaño de esa barra (46 pt); bajarlo
     * acerca las teclas a la barra, subirlo las aleja.
     */
    const val ABAJO_MINIMO = 46f
    const val RADIO_SUPERIOR = 27f
    const val RADIO_INFERIOR = 43f

    /** Margen izquierdo y derecho de la primera tecla. */
    const val MARGEN = 6.67f
    const val SEP_H = 6f
    const val SEP_V = 11f

    /** La barra de sugerencias ocupa de 0 a 44,15; la fila 1 de teclas empieza en 52,7. */
    const val ALTO_BARRA = 44.15f
    const val TOPE_FILA_1 = 52.7f
    const val PASO_FILA = 54f
    const val ALTO_TECLA = 43f
    const val RADIO_TECLA = 8.5f

    /** Ancho de una tecla de letra: 10 por fila entre los márgenes, con 6 pt entre una y otra. */
    const val ANCHO_LETRA = (ANCHO - 2 * MARGEN - 9 * SEP_H) / 10f

    /** Shift y borrar de la fila 3, y el espacio que los separa de las letras. */
    const val ANCHO_ESPECIAL = 43.67f
    const val HUECO_ESPECIAL = 13.67f

    /** Fila de abajo: 123, emoji, espacio, retorno. */
    const val ANCHO_123 = 42f
    const val ANCHO_EMOJI = 42f
    const val ANCHO_RETORNO = 89.67f
    /** La coma y el punto a los costados de la barra espaciadora (si se prenden en la configuración). */
    const val ANCHO_PUNTUACION = 36f

    /** Las dos rayas que parten la barra de sugerencias en tres. */
    const val DIVISOR_1 = 130.2f
    const val DIVISOR_2 = 259.8f
    const val DIVISOR_CENTRO_Y = 26.4f
    const val DIVISOR_ALTO = 23f

    /* ── tipografía (SF Pro, regular) ─────────────────────────────────── */

    /** Medido: una «H» de 15,33 pt de alto = 0,705 em → 21,75 pt. */
    const val TAMANO_LETRA = 22f
    /** Línea base de las letras, bajo el borde de arriba de la tecla (medido: 27,67 pt). */
    const val BASE_LETRA = 27.67f
    /** «123»: 13,33 pt de alto de cifra = 0,716 em → 18,6 pt; la línea base queda a 27 pt. */
    const val TAMANO_MODO = 18f
    const val BASE_MODO = 27f
    const val TAMANO_SUGERENCIA = 17f
    const val TAMANO_BURBUJA = 36f

    /* ── íconos: tamaño visible medido, en pt ─────────────────────────── */
    const val ICONO_SHIFT_W = 20f
    const val ICONO_SHIFT_H = 17.3f
    const val ICONO_BORRAR_W = 20.3f
    const val ICONO_BORRAR_H = 17f
    /** El micrófono ya no tiene lugar propio: aparece en la tecla de retorno mientras se dicta. */
    const val ICONO_MIC_W = 12f
    const val ICONO_MIC_H = 18f
    const val ICONO_EMOJI = 19f

    /* ── los números rápidos de la fila de arriba ─────────────────────── */
    const val TAMANO_NUMERO = 8.5f
    /**
     * Línea base del número chico, bajo el borde de arriba de la tecla. Una mayúscula llega hasta 12,3 pt (la «H» mide 15,33 y su
     * base está en 27,67): con la base del número en 9,6 pt quedan 2,7 pt de aire y no se tocan, ni siquiera con la «W» o la «Q».
     */
    const val BASE_NUMERO = 9.6f
    const val MARGEN_NUMERO = 5f

    /* ── la regla de «borrar deslizando» ──────────────────────────────── */
    /** Cuánto hay que arrastrar a la izquierda para que aparezca la regla. */
    const val UMBRAL_REGLA = 12f
    /** Hasta los primeros 14 caracteres cada 8,5 pt es un carácter; después, cada 16 pt es una palabra más. */
    const val PASO_CARACTER = 8.5f
    const val CARACTERES_FINOS = 14
    const val PASO_PALABRA = 16f
    /** Separación de las marcas de la regla. */
    const val PASO_MARCA = 11f

    /* ── burbuja y acentos ────────────────────────────────────────────── */
    const val BURBUJA_ANCHO = 56f
    const val BURBUJA_ALTO = 62.3f
    const val BURBUJA_RADIO = 13f
    /** Cuánto sube la burbuja sobre la tecla: la base queda 5 pt arriba del borde de la tecla. */
    const val BURBUJA_SEPARACION = 5f
    const val ACENTO_CELDA = 33f
    const val ACENTO_RELLENO = 6f

    /** Radio de las esquinas de abajo si el teléfono no dice el de su pantalla (el del iPhone 17e es 43). */
    const val RADIO_PANTALLA_POR_DEFECTO = 42f

    /** Con el buscador de emojis abierto el aire de arriba crece: ahí flota el campo de búsqueda (40 pt + márgenes). */
    const val AIRE_BUSQUEDA = 62f
    const val PASO_RESULTADO = 44f
    const val TAM_RESULTADO = 30f

    /** Aire transparente sobre la tarjeta, para que la burbuja de la fila 1 pueda salir de ella. */
    const val AIRE_ARRIBA = 24f
}
