package app.teclado.ios

import android.graphics.Path
import android.util.Log
import android.view.View
import java.lang.reflect.Constructor
import java.lang.reflect.Method

/**
 * El desenfoque de lo que hay detrás del teclado, con la API de desenfoque de Samsung (One UI).
 *
 * El desenfoque estándar de Android (`Window.setBackgroundBlurRadius`) viene apagado en los Samsung (el sistema ni lo anuncia:
 * `isCrossWindowBlurEnabled` da false y `ro.surface_flinger.supports_background_blur` no existe). Samsung lo hace por su
 * cuenta con `android.view.SemBlurInfo` y `View.semSetBlurInfo`, que One UI usa en sus paneles y que se ven desde una app común
 * (se vio con una sonda: `SemBlurInfo.Builder(int modo)` con `setRadius`, `setBackgroundColor`, `setBackgroundClipPath`…).
 * Se llama por reflexión porque no está en el SDK.
 *
 * Modos: 0 = ventana (lo que hay detrás de esta ventana), 1 = ventana capturada, 2 = lienzo propio.
 */
object BlurSamsung {

    private var iniciado = false
    private var ok = false
    private lateinit var ctor: Constructor<*>
    private lateinit var mRadio: Method
    private lateinit var mColor: Method
    private lateinit var mForma: Method
    private lateinit var mArmar: Method
    private lateinit var mPoner: Method

    private fun iniciar() {
        if (iniciado) return
        iniciado = true
        ok = runCatching {
            val builder = Class.forName("android.view.SemBlurInfo\$Builder")
            val info = Class.forName("android.view.SemBlurInfo")
            ctor = builder.getDeclaredConstructor(Int::class.javaPrimitiveType)
            mRadio = builder.getDeclaredMethod("setRadius", Int::class.javaPrimitiveType)
            mColor = builder.getDeclaredMethod("setBackgroundColor", Int::class.javaPrimitiveType)
            mForma = builder.getDeclaredMethod("setBackgroundClipPath", Path::class.java)
            mArmar = builder.getDeclaredMethod("build")
            mPoner = View::class.java.getDeclaredMethod("semSetBlurInfo", info)
            true
        }.onFailure { Log.w("BlurSamsung", "esta API no está disponible: $it") }.getOrDefault(false)
    }

    val disponible: Boolean get() { iniciar(); return ok }

    /**
     * Desenfoca lo que hay detrás de [vista], sólo dentro de [forma] (en píxeles de la vista).
     * @param radio cuánto se desenfoca (la unidad de Samsung).
     * @param color tinte que el sistema pone sobre lo desenfocado (0 = ninguno).
     */
    fun aplicar(vista: View, forma: Path, radio: Int, color: Int = 0, modo: Int = 0): Boolean {
        if (!disponible) return false
        return runCatching {
            val b = ctor.newInstance(modo)
            mRadio.invoke(b, radio)
            mColor.invoke(b, color)
            mForma.invoke(b, forma)
            mPoner.invoke(vista, mArmar.invoke(b))
            true
        }.onFailure { Log.w("BlurSamsung", "no se pudo aplicar: $it") }.getOrDefault(false)
    }

    /** Apaga el desenfoque de la vista. */
    fun quitar(vista: View) {
        if (!disponible) return
        runCatching { mPoner.invoke(vista, null as Any?) }
    }
}
