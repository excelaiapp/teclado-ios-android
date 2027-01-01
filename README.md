# Teclado iOS para Android

El teclado del iPhone hecho en Kotlin como teclado de Android (`InputMethodService`): misma tipografía, emojis, distribución,
tiempos y modelo táctil, con sugerencias, autocorrección y vidrio líquido con refracción. Sin AndroidX: solo `android.*` y la
librería estándar de Kotlin.

## Descargar

**[Bajar la APK](https://github.com/excelaiapp/teclado-ios-android/releases/latest/download/teclado-ios.apk)** (48 MB).
También está en esta misma carpeta como [`teclado-ios.apk`](teclado-ios.apk).

1. Abrila en el teléfono y aceptá «instalar apps de fuentes desconocidas» si te lo pide.
2. Abrí la app **Teclado iOS** y tocá los tres botones, en orden:
   1. «Activar el teclado» abre la lista de teclados del teléfono; prendé «Teclado iOS».
   2. «Elegirlo como teclado» abre el selector de teclado del sistema.
   3. «Permitir el micrófono (dictado)» pide el permiso para dictar con Enter.

Requisitos: Android 8 (API 26) o más. Probado en un Galaxy S25 Ultra con One UI.

La APK es una compilación *debug*. Si ya tenés instalada otra compilación firmada con otra clave, desinstalala antes.

## Qué trae

- **Teclado como el de iOS:** letras, números y símbolos, mayúsculas con doble toque para fijar, modo claro y oscuro, burbuja de la tecla,
  acentos al mantener apretada una letra, cursor con la barra espaciadora, punto con doble espacio.
- **Toque inteligente:** agranda sin que se note la tecla de la letra más probable.
- **Sugerencias y autocorrección** en español e inglés.
- **Emojis** con panel por categorías, recientes, tonos de piel y buscador.
- **Atajos:** mantener Enter dicta por voz; mantener el botón de emoji cambia de idioma.
- **Borrar deslizando:** mantené apretado borrar y deslizá a la izquierda. La tercera fila pasa a ser una regla, el texto que se va a
  borrar queda marcado y se borra al soltar. Si volvés a la derecha, la marca se achica.
- **Números rápidos** sobre `q w e r t y u i o p` (mantené apretada la letra y soltá para escribir el número).
- **Coma y punto** a los costados de la barra espaciadora.
- **Vidrio líquido:** tarjeta translúcida con desenfoque (API de Samsung, `SemBlurInfo`) o, si se activa, vidrio real con refracción.

Cada función tiene su interruptor en la pantalla de ajustes de la app.

## Vidrio real (opcional)

Un teclado no puede ver la app que tiene detrás. Para deformar el fondo como el vidrio de iOS, el teclado usa una captura de la ventana
de atrás que le da un servicio de accesibilidad incluido (`VidrioAccesibilidad`, `takeScreenshotOfWindow`).

- Necesita **Android 14 o más**.
- Se activa **a mano**, una sola vez: Ajustes → Accesibilidad → «Teclado iOS: vidrio». La app tiene un botón que abre esa pantalla.
- El código solo usa el servicio para pedir la captura de la ventana: no lee el texto ni los elementos de la pantalla. Android exige
  declarar el permiso de leer ventanas para poder ubicar la de la app, por eso el sistema lo muestra como permiso amplio.
- Sin el servicio, el teclado usa el vidrio traslúcido con desenfoque de siempre.
- Se puede apagar con el interruptor «Vidrio líquido real».

## Compilar

Es un proyecto de Gradle en esta misma carpeta. Hace falta un JDK 17 o más y el Android SDK (plataforma 36):

```bash
export JAVA_HOME=/ruta/al/jdk
export ANDROID_HOME=$HOME/Library/Android/sdk   # o la ruta de tu SDK
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell ime enable app.teclado.ios/.TecladoService
adb shell ime set app.teclado.ios/.TecladoService
```

Kotlin 2.0.21, Android Gradle Plugin 8.13.0, Gradle 8.14.3.

## Carpetas

- `app/src/main/java/app/teclado/ios/`: el código.
- `app/src/main/assets/`: fuente, emojis, íconos y léxico.
- `app/src/main/res/`: manifiesto de accesibilidad y textos.

Archivos principales:

- `TecladoService.kt`: el servicio del teclado, el texto, las sugerencias y la autocorrección.
- `TecladoView.kt`: dibujo, toques, burbujas, regla de borrado.
- `Teclas.kt`, `Medidas.kt`, `Tema.kt`: distribución, medidas en «pt» de iOS (390 de ancho) y colores.
- `ModeloTactil.kt`, `Lenguaje.kt`, `Acentos.kt`: modelo táctil, léxico y acentos.
- `PanelEmoji.kt`, `Dictado.kt`, `Ajustes.kt`, `AjustesActivity.kt`: emojis, voz y pantalla de ajustes.
- `VidrioSyb.kt`, `VidrioReal.kt`, `VidrioAccesibilidad.kt`, `BlurSamsung.kt`: el vidrio.

## Límites conocidos

- Los colores del modo oscuro son una estimación.
- Los emojis van en orden Unicode, no en el orden de iOS.
- El desenfoque con `SemBlurInfo` solo funciona en teléfonos Samsung.
- Si la app de atrás no ocupa toda la pantalla, el vidrio real rellena lo que falta con blanco o negro.
- Android limita la captura de pantalla a unas 3 por segundo, así que el vidrio real sigue al fondo a ese ritmo.

## Licencia

Proyecto personal, sin licencia: todos los derechos reservados. La fuente, los emojis y el léxico incluidos pertenecen a sus autores.
