# APPBOOKS 2.0: de visor a lector de libros

## Cómo compilar e instalar
1. Sube **todo** el contenido de esta carpeta a tu repositorio de GitHub (incluida la carpeta `keystore/`).
2. GitHub Actions compila solo; descarga el artefacto **APPBOOKS-apk** (antes se llamaba LectorPDF-apk).
3. **Solo esta vez:** desinstala la versión anterior antes de instalar. La anterior estaba firmada con una clave temporal distinta en cada compilación; a partir de ahora `keystore/debug.keystore` es fija y las próximas versiones se instalarán encima sin perder datos.

## Qué incluye
### Prioridad 1
| # | Función | Cómo |
|---|---|---|
| 1 | Progreso guardado | `ReaderPrefs` (SharedPreferences + JSON) guarda URI, página y fecha en cada cambio de página. La pantalla inicial muestra la tarjeta «Continuar leyendo · página X de Y». |
| 2 | Zoom | `ZoomableImageView`: `Matrix` + `ScaleGestureDetector` + doble toque (1x ↔ 2,5x, máx. 5x). Al soltar el zoom se vuelve a renderizar la página al tamaño ampliado para que el texto se vea nítido; al volver a 1x se libera. |
| 3 | Modo noche | `ColorMatrixColorFilter` que invierte la página a un gris oscuro suave (no negro puro) + tema oscuro Material 3 en toda la app. |
| 4 | Tocar para pasar página | Borde izquierdo/derecho (28 % de la pantalla) = página anterior/siguiente; centro = mostrar/ocultar barras. |
| 5 | Barra de progreso | `Slider` de Material abajo con «Página X de Y (Z %)» y menú «Ir a página…». |

### Prioridad 2
| # | Función | Cómo |
|---|---|---|
| 6 | Biblioteca | Hasta 30 libros con `takePersistableUriPermission`, portada (primera página guardada como JPEG pequeño), título y % leído. Mantén pulsado un libro para quitarlo. |
| 7 | Pantalla encendida | `FLAG_KEEP_SCREEN_ON` en el lector. |
| 8 | Modo inmersivo | Al leer se ocultan la barra de estado y la de navegación (`WindowInsetsControllerCompat`); desliza desde el borde para verlas. |
| 9 | Orientación | Menú → Orientación: automática / vertical / horizontal (se recuerda). |
| 10 | Marcadores | Icono de marcador en la barra con nota opcional; menú → Marcadores para saltar. SQLite directo (`BookmarkDb`): Room necesitaría KSP para una sola tabla. |

### Prioridad 3
| # | Función | Cómo |
|---|---|---|
| 11 | Brillo | Desliza arriba/abajo en el borde izquierdo (`screenBrightness`). |
| 12 | Scroll vertical continuo | Menú → «Desplazamiento vertical continuo» (`RecyclerView` vertical). |
| 13 | Índice | PdfBox-Android lee el outline del PDF. |
| 14 | Búsqueda | PdfBox-Android extrae el texto; ignora mayúsculas y tildes («accion» encuentra «acción»). |
| 15 | Leer en voz alta | PdfBox + `TextToSpeech`; pasa de página sola al terminar. |

### Además
- Interfaz nueva Material 3 con paleta cálida tipo papel, icono nuevo (adaptativo en `mipmap-anydpi-v26` + PNG para Android 5–7).
- «Abrir con APPBOOKS» desde el gestor de archivos.
- Al girar la pantalla el PDF no se recarga.

## Memoria
- `offscreenPageLimit = 1`, bitmaps reciclados en `onViewRecycled`.
- `PdfRenderer` solo dibuja en ARGB_8888, así que se renderiza en ARGB y se copia a RGB_565 (mitad de memoria). La versión ampliada se queda en ARGB para no duplicar el pico de memoria.
- Límite de 4096 px por lado (las GPU antiguas no dibujan más) y de píxeles totales; `OutOfMemoryError` deja la página en blanco en vez de cerrar la app.

## Dependencias nuevas (`app/build.gradle.kts`)
```kotlin
implementation("com.google.android.material:material:1.12.0")          // minSdk 19
implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")        // minSdk 19
implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
implementation("com.tom-roush:pdfbox-android:2.0.27.0")                 // minSdk 14
```
PdfBox añade unos 5–6 MB al APK.

## Firma release (opcional)
Para un APK release firmado, añade en GitHub (Settings → Secrets → Actions): `APPBOOKS_KEYSTORE_BASE64` (tu .jks en base64), `APPBOOKS_KEYSTORE_PASSWORD`, `APPBOOKS_KEY_ALIAS`, `APPBOOKS_KEY_PASSWORD`. Sin esos secrets el workflow sigue compilando solo el APK de depuración.

## Orden sugerido para probar
1. **Sprint 1 (P1):** abrir un libro, salir y volver (continuar), zoom con pellizco y doble toque, modo noche, tocar bordes, slider e «Ir a página».
2. **Sprint 2 (P2):** biblioteca con varios libros, girar el móvil con cada orientación, marcadores con nota.
3. **Sprint 3 (P3):** brillo, scroll continuo, índice, búsqueda y lectura en voz alta (en un PDF con texto, no escaneado).

## Limitaciones conocidas
- En scroll continuo no hay zoom (usa el modo páginas para ampliar).
- Mientras una página está ampliada, el gesto de brillo se desactiva (el dedo mueve la página).
- PDFs escaneados (solo imagen) no tienen texto: búsqueda y voz no funcionan en ellos.
- La primera búsqueda o lectura en voz alta de un libro tarda unos segundos (PdfBox carga el documento).
