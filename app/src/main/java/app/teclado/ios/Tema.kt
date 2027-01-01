package app.teclado.ios

/**
 * Los colores del teclado, leídos de píxeles del simulador de iOS 27.
 *
 * Claro, medido sobre una app blanca: tarjeta #E2E3E8, tecla #FFFFFF, raya de sugerencias #D3D4D9, retorno apagado #C0C1C5,
 * retorno prendido #007AFF. Sobre una app negra el teclado claro da #C1C3C7 y las teclas #F6F7FA: la tarjeta es de vidrio y
 * se ve lo de atrás (≈ 87 % opaca, 96,5 % las teclas).
 *
 * Oscuro, medido sobre una app clara: tarjeta #353537, tecla #555557, raya #3F3F42. Los demás valores del oscuro salen de
 * la burbuja y de los acentos que se vieron en esa captura, y están marcados «estimado».
 */
class Tema(val oscuro: Boolean, val tinte: Float = 0.5f) {

    /*
      ── LA TRANSPARENCIA ─────────────────────────────────────────────────
      La tarjeta del teclado de iOS es de vidrio: deja ver lo que hay atrás. Medido en el simulador sobre una app blanca y
      sobre una negra: claro, la tarjeta es rgba(222, 223, 228) al 87 % (da #E2E3E8 sobre blanco y #C1C3C7 sobre negro) y las
      teclas son blancas al 96,5 % (#F6F7FA sobre negro). En oscuro, sobre una app clara da #353537 y #555557, que sale de
      rgba(25, 25, 28) al 87 % y rgba(86, 86, 88) al 96,5 %.

      El deslizador va como el de Liquid Glass de iOS 27 y de SYB: de 0 (más transparente) a 1 (más teñido), con lo de fábrica
      (lo medido) en 0,5.

      Un Samsung no deja desenfocar lo de atrás (el desenfoque entre ventanas viene apagado de fábrica), así que se ve la app a
      través del vidrio nítida, no borrosa.
    */
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t.coerceIn(0f, 1f)
    private val alfaTarjeta = if (tinte <= 0.5f) lerp(0.30f, 0.87f, tinte / 0.5f) else lerp(0.87f, 1f, (tinte - 0.5f) / 0.5f)
    private val alfaTecla = if (tinte <= 0.5f) lerp(0.50f, 0.965f, tinte / 0.5f) else lerp(0.965f, 1f, (tinte - 0.5f) / 0.5f)
    private fun rgba(a: Float, r: Int, g: Int, b: Int) = android.graphics.Color.argb((a * 255f).toInt().coerceIn(0, 255), r, g, b)

    val tarjeta = if (oscuro) rgba(alfaTarjeta, 25, 25, 28) else rgba(alfaTarjeta, 222, 223, 228)
    val tecla = if (oscuro) rgba(alfaTecla, 86, 86, 88) else rgba(alfaTecla, 255, 255, 255)
    /** La tecla apretada se vuelve del color de la tarjeta (la burbuja la tapa). */
    val teclaApretada = tarjeta
    val texto = if (oscuro) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    val divisor = if (oscuro) 0xFF3F3F42.toInt() else 0xFFD3D4D9.toInt()
    /** Estimado. */
    val textoSugerencia = if (oscuro) 0xFFEBEBF5.toInt() else 0xFF3C3C43.toInt()
    val retornoPrendido = 0xFF007AFF.toInt()
    val retornoApagado = if (oscuro) 0xFF3F3F41.toInt() else 0xFFC0C1C5.toInt()
    val textoRetornoPrendido = 0xFFFFFFFF.toInt()
    /** «ES» sobre la barra espaciadora: medido #CCCCCC en claro. */
    val idioma = if (oscuro) 0xFF8E8E93.toInt() else 0xFFCCCCCC.toInt()
    val burbuja = if (oscuro) 0xFF555557.toInt() else 0xFFFFFFFF.toInt()
    /** Acentos: en oscuro, gris traslúcido; en claro, blanco. Estimado en claro. */
    val acentosFondo = if (oscuro) 0xF2636366.toInt() else 0xFFFFFFFF.toInt()
    val acentosSeleccion = if (oscuro) 0xFF8E8E93.toInt() else 0xFFD9DAE0.toInt()
    val sombra = 0x33000000
    /** Brillo fino del canto de la tarjeta (el del vidrio líquido de SYB: 0,135 en claro, 0,21 en oscuro). */
    val canto = if (oscuro) 0x36FFFFFF else 0x8AFFFFFF.toInt()
    val dictando = 0xFFFF3B30.toInt()

    /* La regla de «borrar deslizando» (tuit de @heymikesun, 30/12/2026): pista clara, zona barrida rosada, perilla roja. */
    val pista = if (oscuro) 0x59787880 else 0x8CFFFFFF.toInt()
    val barrido = if (oscuro) 0x40FF453A else 0x33FF3B30
    val marca = if (oscuro) 0x80EBEBF5.toInt() else 0x8C8E8E93.toInt()
    val marcaBarrida = if (oscuro) 0xB3FF6961.toInt() else 0xA6E5534A.toInt()
    val perilla = 0xFFE24B43.toInt()
    val numeroRapido = if (oscuro) 0xFF8E8E93.toInt() else 0xFF8A8A8E.toInt()

    /* Panel de emojis: medidos en claro (buscador #EDEEF5, encabezado #A5A6A9, pestaña #707074, círculo #B8BACA). */
    val pildora = if (oscuro) 0xFF444446.toInt() else 0xFFEDEEF5.toInt()
    val encabezado = if (oscuro) 0xFF8E8E93.toInt() else 0xFFA5A6A9.toInt()
    val pestana = if (oscuro) 0xFF8E8E93.toInt() else 0xFF707074.toInt()
    val pestanaSeleccionada = if (oscuro) 0xFF5A5A5E.toInt() else 0xFFB8BACA.toInt()
    val marcador = 0xFF8E8E93.toInt()
}
