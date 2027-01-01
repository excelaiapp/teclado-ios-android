package app.teclado.ios

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.ColorSpace
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executor

/**
 * El servicio que le da al teclado una captura de la app que tiene detrás, para el vidrio real ([VidrioReal]).
 *
 * Un teclado vive en su propia ventana y Android no le deja leer los píxeles de otra. La única vía que no pide grabar toda la
 * pantalla es `takeScreenshotOfWindow` (Android 14) de un servicio de accesibilidad, que saca la captura de UNA ventana, la de la
 * app, sin el teclado encima. Se activa a mano una vez (Ajustes → Accesibilidad → Teclado iOS: vidrio). No lee textos ni toca
 * nada: [onAccessibilityEvent] está vacío.
 */
class VidrioAccesibilidad : AccessibilityService() {

    /** Una captura: el búfer de la ventana, su espacio de color y dónde está esa ventana en la pantalla. */
    class Captura(val buffer: HardwareBuffer, val espacio: ColorSpace?, val izq: Int, val arr: Int)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instancia = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instancia === this) instancia = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instancia === this) instancia = null
        super.onDestroy()
    }

    /**
     * No lee nada del evento: sólo sirve de aviso de que lo de atrás se movió o cambió (la app se desplazó, apareció algo), para que
     * el vidrio saque otra captura y siga lo que pasa detrás del teclado.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        VidrioReal.hayCambioAtras()
    }

    override fun onInterrupt() {}

    /**
     * Saca la captura de la ventana de la app que está en primer plano (la que tiene el campo de texto), sin el teclado.
     * [alTerminar] se llama en [ejecutor] con la captura o con null si no se pudo (ventana protegida, sin permiso, error).
     */
    fun capturarApp(ejecutor: Executor, alTerminar: (Captura?) -> Unit) {
        if (Build.VERSION.SDK_INT < 34) { ejecutor.execute { alTerminar(null) }; return }
        val apps = runCatching { windows }.getOrNull().orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val ventana = apps.firstOrNull { it.isFocused } ?: apps.firstOrNull { it.isActive } ?: apps.firstOrNull()
        if (ventana == null) {
            Log.w("VidrioAccesibilidad", "no hay ventana de app: ${runCatching { windows.map { it.type } }.getOrNull()}")
            ejecutor.execute { alTerminar(null) }
            return
        }
        val r = Rect()
        ventana.getBoundsInScreen(r)
        runCatching {
            takeScreenshotOfWindow(ventana.id, ejecutor, object : TakeScreenshotCallback {
                override fun onSuccess(res: ScreenshotResult) {
                    alTerminar(Captura(res.hardwareBuffer, res.colorSpace, r.left, r.top))
                }

                override fun onFailure(errorCode: Int) {
                    Log.w("VidrioAccesibilidad", "no se pudo capturar la ventana (código $errorCode)")
                    alTerminar(null)
                }
            })
        }.onFailure {
            Log.w("VidrioAccesibilidad", "takeScreenshotOfWindow falló: $it")
            ejecutor.execute { alTerminar(null) }
        }
    }

    companion object {
        /** El servicio, mientras esté activado; el teclado le pide las capturas. */
        @Volatile var instancia: VidrioAccesibilidad? = null
    }
}
