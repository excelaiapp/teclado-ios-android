package app.teclado.ios

/** Generado desde Keyboard-default.plist (TextInput.framework) y Keyboard-es.plist (TextInput_es.bundle) de iOS 27. No editar a mano. */
object Acentos {
    class Grupo(val direccion: String, val opciones: List<String>)

    val mapa: Map<String, Grupo> = mapOf(
        " " to Grupo("left", listOf("`", "¨", "´")),
        "!" to Grupo("right", listOf("!", "¡")),
        "\"" to Grupo("strictly-left", listOf("\"", "”", "“", "„", "»", "«")),
        "%" to Grupo("right", listOf("%", "‰")),
        "&" to Grupo("right", listOf("&", "§")),
        "'" to Grupo("left", listOf("'", "’", "‘", "`")),
        ",!" to Grupo("right", listOf(";", "¡")),
        "-" to Grupo("right", listOf("-", "–", "—", "•")),
        "." to Grupo("right", listOf(".", "…")),
        ".?" to Grupo("left", listOf(":", "¿")),
        "/" to Grupo("right", listOf("/", "\\")),
        "0" to Grupo("right", listOf("0", "0º", "0ª")),
        "1" to Grupo("right", listOf("1", "1º", "1ª")),
        "2" to Grupo("right", listOf("2", "2º", "2ª")),
        "3" to Grupo("right", listOf("3", "3º", "3ª")),
        "4" to Grupo("right", listOf("4", "4º", "4ª")),
        "5" to Grupo("right", listOf("5", "5º", "5ª")),
        "6" to Grupo("right", listOf("6", "6º", "6ª")),
        "7" to Grupo("right", listOf("7", "7º", "7ª")),
        "8" to Grupo("right", listOf("8", "8º", "8ª")),
        "9" to Grupo("right", listOf("9", "9º", "9ª")),
        "=" to Grupo("strictly-left", listOf("=", "≠", "≈")),
        "?" to Grupo("right", listOf("?", "¿")),
        "A" to Grupo("right", listOf("A", "Á", "À", "Ä", "Â", "Ã", "Å", "Ą", "Æ", "Ā", "ª")),
        "C" to Grupo("right", listOf("C", "Ç", "Ć", "Č")),
        "D" to Grupo("right", listOf("D", "Đ")),
        "E" to Grupo("right", listOf("E", "É", "È", "Ë", "Ê", "Ę", "Ė", "Ē")),
        "I" to Grupo("left", listOf("I", "Í", "Ï", "Ì", "Î", "Į", "Ī")),
        "N" to Grupo("left", listOf("N", "Ñ", "Ń")),
        "O" to Grupo("left", listOf("O", "Ó", "Ò", "Ö", "Ô", "Õ", "Ø", "Œ", "Ō", "º")),
        "S" to Grupo("right", listOf("S", "Š")),
        "U" to Grupo("left", listOf("U", "Ú", "Ü", "Ù", "Û", "Ū")),
        "a" to Grupo("right", listOf("a", "á", "à", "ä", "â", "ã", "å", "ą", "æ", "ā", "ª")),
        "c" to Grupo("right", listOf("c", "ç", "ć", "č")),
        "d" to Grupo("right", listOf("d", "đ")),
        "e" to Grupo("right", listOf("e", "é", "è", "ë", "ê", "ę", "ė", "ē")),
        "i" to Grupo("left", listOf("i", "í", "ï", "ì", "î", "į", "ī")),
        "n" to Grupo("left", listOf("n", "ñ", "ń")),
        "o" to Grupo("left", listOf("o", "ó", "ò", "ö", "ô", "õ", "ø", "œ", "ō", "º")),
        "s" to Grupo("right", listOf("s", "š")),
        "u" to Grupo("left", listOf("u", "ú", "ü", "ù", "û", "ū")),
        "«" to Grupo("left", listOf("«", "\"", "“", "„", "'")),
        "»" to Grupo("left", listOf("»", "\"", "”", "'")),
    )

    fun de(tecla: String): Grupo? = mapa[tecla]
}
