package app.teclado.ios

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * La pantalla de la app: los pasos para activar el teclado, un campo para probarlo y la configuración (autocorrección,
 * sugerencias, mayúscula automática y todo lo demás, cada cosa con su interruptor).
 */
class AjustesActivity : Activity() {

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), dp(32))
            setBackgroundColor(Color.WHITE)
        }
        raiz.addView(TextView(this).apply { text = "Teclado iOS"; textSize = 28f; setTextColor(Color.BLACK) })
        raiz.addView(TextView(this).apply {
            text = "El teclado de iPhone, en este teléfono. Seguí los tres pasos y probalo abajo."
            textSize = 15f; setTextColor(0xFF555555.toInt()); setPadding(0, dp(6), 0, dp(18))
        })

        fun boton(texto: String, accion: () -> Unit) {
            raiz.addView(Button(this).apply {
                text = texto; isAllCaps = false; setOnClickListener { accion() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        boton("1. Activar el teclado") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        boton("2. Elegirlo como teclado") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        boton("3. Permitir el micrófono (dictado)") { pedirMic() }

        raiz.addView(EditText(this).apply {
            hint = "Probalo acá"; textSize = 18f; gravity = Gravity.TOP
            setBackgroundColor(0xFFF2F2F7.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12))
        }, LinearLayout.LayoutParams(-1, dp(140)).apply { topMargin = dp(10) })

        // ── Configuración ───────────────────────────────────────────────
        raiz.addView(TextView(this).apply {
            text = "Configuración"; textSize = 24f; setTextColor(Color.BLACK); setPadding(0, dp(30), 0, dp(4))
        })
        raiz.addView(TextView(this).apply {
            text = "Cada cosa se prende y se apaga acá y el teclado la aplica al instante."
            textSize = 14f; setTextColor(0xFF666666.toInt()); setPadding(0, 0, 0, dp(6))
        })
        for (g in Ajustes.grupos) {
            raiz.addView(TextView(this).apply {
                text = g.titulo.uppercase(); textSize = 12f; setTextColor(0xFF8E8E93.toInt()); setPadding(dp(2), dp(20), 0, dp(6))
            })
            val caja = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0xFFF2F2F7.toInt())
            }
            g.opciones.forEachIndexed { i, o ->
                if (i > 0) caja.addView(View(this).apply { setBackgroundColor(0xFFD9D9DE.toInt()) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(16) })
                caja.addView(filaDeInterruptor(o))
            }
            raiz.addView(caja, LinearLayout.LayoutParams(-1, -2))
        }

        // ── Vidrio: el deslizador de Liquid Glass ────────────────────────
        raiz.addView(TextView(this).apply {
            text = "VIDRIO"; textSize = 12f; setTextColor(0xFF8E8E93.toInt()); setPadding(dp(2), dp(20), 0, dp(6))
        })
        val vidrio = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF2F2F7.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(10))
        }
        vidrio.addView(TextView(this).apply { text = "Transparencia del teclado"; textSize = 16f; setTextColor(Color.BLACK) })
        vidrio.addView(TextView(this).apply {
            text = "Como el ajuste Liquid Glass de iOS 27: de más transparente a más teñido. En el medio está lo que mide el iPhone. " +
                "Este teléfono no desenfoca lo que hay detrás del teclado, así que se ve la app nítida a través del vidrio."
            textSize = 13f; setTextColor(0xFF6C6C70.toInt()); setPadding(0, dp(2), 0, dp(8))
        })
        vidrio.addView(SeekBar(this).apply {
            max = 100
            progress = (Ajustes.leerTinte(this@AjustesActivity) * 100f).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progreso: Int, delUsuario: Boolean) {
                    if (delUsuario) Ajustes.ponerTinte(this@AjustesActivity, progreso / 100f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        })
        val extremos = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        extremos.addView(TextView(this).apply { text = "Más transparente"; textSize = 12f; setTextColor(0xFF6C6C70.toInt()) }, LinearLayout.LayoutParams(0, -2, 1f))
        extremos.addView(TextView(this).apply { text = "Más teñido"; textSize = 12f; setTextColor(0xFF6C6C70.toInt()); gravity = Gravity.END })
        vidrio.addView(extremos, LinearLayout.LayoutParams(-1, -2))
        raiz.addView(vidrio, LinearLayout.LayoutParams(-1, -2))

        // ── Vidrio real: el servicio de accesibilidad que saca la captura de la app de atrás ──
        raiz.addView(TextView(this).apply {
            text = "VIDRIO LÍQUIDO REAL"; textSize = 12f; setTextColor(0xFF8E8E93.toInt()); setPadding(dp(2), dp(20), 0, dp(6))
        })
        val real = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF2F2F7.toInt())
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        estadoVidrio = TextView(this).apply { textSize = 16f; setTextColor(Color.BLACK) }
        real.addView(estadoVidrio)
        real.addView(TextView(this).apply {
            text = "Para que el vidrio deforme lo que hay detrás del teclado hace falta ver esa app, y un teclado no puede por su " +
                "cuenta. El servicio «Teclado iOS: vidrio» saca una captura de la ventana de la app (sin el teclado), la usa para " +
                "dibujar el vidrio y no la guarda ni la manda a ningún lado. Se activa una vez, en Accesibilidad. Si no lo activás, " +
                "el teclado sigue funcionando con el vidrio traslúcido de siempre."
            textSize = 13f; setTextColor(0xFF6C6C70.toInt()); setPadding(0, dp(4), 0, dp(8))
        })
        real.addView(Button(this).apply {
            text = "Abrir Accesibilidad"; isAllCaps = false
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        raiz.addView(real, LinearLayout.LayoutParams(-1, -2))

        raiz.addView(TextView(this).apply {
            text = "PALABRAS"; textSize = 12f; setTextColor(0xFF8E8E93.toInt()); setPadding(dp(2), dp(24), 0, dp(6))
        })
        boton("Borrar las palabras que aprendió") {
            getSharedPreferences(Lenguaje.PREFS, Context.MODE_PRIVATE).edit().remove(Lenguaje.CLAVE).apply()
            Toast.makeText(this, "Listo: el teclado olvidó las palabras aprendidas", Toast.LENGTH_SHORT).show()
        }
        boton("Volver a los ajustes de fábrica") {
            Ajustes.prefs(this).edit().clear().apply()
            recreate()
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            isFillViewport = true
            addView(raiz)
        })

        if (intent.getBooleanExtra(PEDIR_MIC, false)) pedirMic()
    }

    private lateinit var estadoVidrio: TextView

    override fun onResume() {
        super.onResume()
        val activado = VidrioAccesibilidad.instancia != null
        estadoVidrio.text = when {
            android.os.Build.VERSION.SDK_INT < 34 -> "Este Android no puede (hace falta Android 14 o más)."
            activado -> "Servicio activado: el vidrio real está funcionando."
            else -> "Servicio sin activar: se ve el vidrio traslúcido de siempre."
        }
        estadoVidrio.setTextColor(if (activado) 0xFF1E8E3E.toInt() else Color.BLACK)
    }

    /** Una fila: el título y la explicación a la izquierda y el interruptor a la derecha. */
    private fun filaDeInterruptor(o: Ajustes.Opcion): View {
        val fila = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(14), dp(12))
        }
        val textos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textos.addView(TextView(this).apply { text = o.titulo; textSize = 16f; setTextColor(Color.BLACK) })
        if (o.detalle.isNotEmpty()) {
            textos.addView(TextView(this).apply {
                text = o.detalle; textSize = 13f; setTextColor(0xFF6C6C70.toInt()); setPadding(0, dp(2), 0, 0)
            })
        }
        fila.addView(textos, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })

        val sw = Switch(this).apply {
            isChecked = Ajustes.leer(this@AjustesActivity, o.clave)
            val estados = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            trackTintList = ColorStateList(estados, intArrayOf(0xFF34C759.toInt(), 0xFFD1D1D6.toInt()))
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            setOnCheckedChangeListener { _, v -> Ajustes.poner(this@AjustesActivity, o.clave, v) }
        }
        fila.addView(sw)
        fila.setOnClickListener { sw.toggle() }
        return fila
    }

    private fun pedirMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    companion object {
        const val PEDIR_MIC = "pedir_mic"
    }
}
