package app.teclado.ios

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import java.util.Locale

/**
 * El micrófono de abajo a la derecha: dictado por voz. Usa el reconocedor de voz de Android; sin permiso de micrófono abre
 * los ajustes de la app para darlo una vez (un teclado no puede pedir permisos desde su propia ventana).
 */
class Dictado(
    private val ctx: Context,
    /** El texto que se va reconociendo; `fin` es true cuando ya es definitivo. */
    private val alTexto: (texto: String, fin: Boolean) -> Unit,
    private val alEstado: (escuchando: Boolean) -> Unit,
) {
    private var reconocedor: SpeechRecognizer? = null
    var escuchando = false
        private set

    fun alternar(idioma: String) {
        if (escuchando) parar() else empezar(idioma)
    }

    private fun empezar(idioma: String) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ctx.startActivity(
                Intent(ctx, AjustesActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(AjustesActivity.PEDIR_MIC, true),
            )
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            Toast.makeText(ctx, "Este teléfono no tiene reconocimiento de voz", Toast.LENGTH_SHORT).show()
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        reconocedor = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { liberar() }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { alTexto(it, false) }
            }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { alTexto(it, true) }
                liberar()
            }
        })
        val tag = when (idioma) { "es" -> "es-AR"; "en" -> "en-US"; else -> Locale.getDefault().toLanguageTag() }
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName),
        )
        escuchando = true
        alEstado(true)
    }

    /** Corta de escuchar; el resultado final llega después por `onResults`, que es el que libera. */
    fun parar() {
        reconocedor?.stopListening()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (escuchando) liberar() }, 4000L)
    }

    private fun liberar() {
        reconocedor?.destroy()
        reconocedor = null
        if (escuchando) { escuchando = false; alEstado(false) }
    }
}
