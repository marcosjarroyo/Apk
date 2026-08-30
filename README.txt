GUIDED VIEW READER — proyecto Android (Kotlin + Jetpack Compose)
==================================================================

QUÉ ES ESTO
-----------
Puerto a app Android nativa del demo web (guided-view-demo.html), al día con
TODO lo que esa demo tiene ahora mismo -- incluidas las dos rondas de
correcciones más recientes (escaneos torcidos, splash disperso, el botón de
"reescanear todo", y la lupa funcionando en modo página completa Y en modo
viñeta). No incluye "componentes conectados" ni el detector de páginas de
texto -- esos se probaron en la demo web y se revirtieron a pedido tuyo, así
que este port sigue esa misma decisión, no una versión distinta.

ESTADO HONESTO — LEÉ ESTO ANTES QUE NADA
-----------------------------------------
No tengo Android Studio ni el SDK de Android en mi entorno, así que NO pude
compilar el proyecto completo de punta a punta acá.

Lo que sí compilé y corrí de verdad, esta vez con DOS tests (no uno):
  - PanelDetector.kt (el algoritmo completo, con deskew) es Kotlin puro, sin
    nada de Android -- lo compilé con kotlinc y lo corrí contra:
      1. una página sintética de 4 viñetas con fondo oscuro full-bleed
         (test/DetectorTest.kt)
      2. la MISMA página, pero rotada 3 grados antes de analizarla, para
         validar específicamente la corrección de escaneos torcidos
         (test/DeskewTest.kt)
    Los dos pasan. Podés repetirlos vos mismo:
      kotlinc app/src/main/java/com/guidedview/reader/detection/PanelDetector.kt \
        test/DetectorTest.kt -include-runtime -d test.jar && java -jar test.jar
      kotlinc app/src/main/java/com/guidedview/reader/detection/PanelDetector.kt \
        test/DeskewTest.kt -include-runtime -d test2.jar && java -jar test2.jar

Lo que escribí con cuidado pero NO pude compilar (necesita el SDK de
Android + Jetpack Compose, sin acceso a Google Maven en mi entorno):
  - ComicLoader.kt, ReaderViewModel.kt, ReaderScreen.kt, MainActivity.kt,
    las clases de Room.
  - Hice un chequeo manual de balance de llaves en TODOS los archivos .kt
    del proyecto (todas cierran bien), pero eso no reemplaza al compilador
    real de Android Studio para errores de tipos/imports.

Traducción práctica: al abrirlo en Android Studio y sincronizar, es
esperable que aparezcan algunos errores chicos de compilación. Si te
trabás en alguno, pegame el error exacto.

CÓMO COMPILAR
--------------
1. Instalá Android Studio (developer.android.com).
2. Abrí la carpeta raíz del proyecto (la que tiene settings.gradle.kts).
3. Aceptá el sync de Gradle (necesita internet la primera vez).
4. Build → Build Bundle(s)/APK(s) → Build APK(s). Sale en
   app/build/outputs/apk/debug/app-debug.apk.

No incluí gradle-wrapper.jar (binario, necesita servidores de Gradle a los
que mi entorno no tiene acceso) — Android Studio lo genera solo al
sincronizar.

QUÉ SOPORTA
------------
  - CBZ: completo (java.util.zip, sin librerías extra).
  - PDF: completo (PdfRenderer, viene con Android).
  - CBR: SÍ, PERO SOLO RAR4 Y ANTERIORES. Junrar no tiene soporte de RAR5 en
    absoluto -- confirmado en su documentación oficial, no es parcial. Si
    un CBR falla, la app te lo dice explícito y sugiere convertir a CBZ.

TODO LO QUE HACE (paridad completa con la demo web actual)
--------------------------------------------------------------
  - Página completa primero, después viñeta por viñeta.
  - Detección de viñetas por gutters:
      * nearest-neighbor downscale (no bilinear -- preserva gutters finos)
      * gradiente local en vez de color de fondo global (full-bleed a color)
      * piso de densidad de contenido en ambos lados de cada corte (cajas
        de texto / persianas)
      * CORRECCIÓN DE ESCANEOS TORCIDOS: prueba ±1..±4 grados sobre una
        copia chica y barata, se queda con el ángulo que da el gutter más
        limpio, y corrige antes de analizar en serio.
      * ARREGLO DE SPLASH DISPERSO: si la densidad de contenido es muy
        baja, no recorta ajustado al único detalle brillante -- se queda
        con la página completa.
      * filtro de fragmentos finos (slivers).
      * SANEAMIENTO DE CAJAS: si una viñeta sale con medidas sin sentido
        (por un caso límite de la corrección de escaneo torcido que no
        terminé de diagnosticar del todo en la demo web), se reemplaza por
        la página completa en vez de mostrar algo roto.
  - LTR/RTL, slider de sensibilidad con reanálisis en caliente.
  - "Página = 1 panel" y "Re-detectar" (corrección manual mínima).
  - "REESCANEAR TODO EL LIBRO": borra el análisis guardado (memoria +
    corrección manual) y vuelve a analizar el libro entero desde la
    página 1, con la sensibilidad/orden actuales.
  - Zoom manual (pellizcar) + botón de restaurar encuadre.
  - Swipe horizontal para pasar de página, además de toques a los costados.
  - LUPA: mantener presionado para ver una zona ampliada -- funciona en
    modo página completa Y en modo viñeta (mismo arreglo que se hizo en la
    demo web). El mapeo de qué píxeles exactos del original muestra usa el
    tamaño real en pantalla de la imagen (Modifier.onGloballyPositioned),
    no una aproximación -- esto estaba marcado como hueco pendiente en la
    versión anterior de este proyecto y ya quedó resuelto.
  - Modo inmersivo (⤢): oculta la barra superior/inferior propias Y la
    barra de estado/navegación de Android, con botón de salida (⤡) siempre
    visible.
  - Biblioteca (▤): grilla de miniaturas de todas las páginas, tocás una y
    vas directo ahí.
  - Debug (▦): la página actual con los recuadros de cada viñeta detectada
    dibujados encima.
  - Botón "＋" para abrir otro archivo sin cerrar la app.
  - Continuar leyendo: retoma solo el último cómic en la página exacta
    donde quedaste, vía Room -- guardando el permiso persistente del Uri
    (no hace falta duplicar el archivo, a diferencia del demo web que
    necesitaba copiar los bytes enteros a IndexedDB).
  - Tema blanco y negro puro, sin spinner animado -- pensado para e-ink.
  - Memoria para libros grandes (~200MB): tope de 2400px por página
    decodificada + máximo 6 páginas en memoria a la vez con desalojo LRU.

QUÉ NO ESTÁ (por decisión explícita, no por olvido)
------------------------------------------------------
  - "Componentes conectados" (Leptonica-style) como método alternativo de
    detección -- se probó en la demo web, dio resultados peores en páginas
    reales (fusionaba viñetas por colas de globos de diálogo cruzando
    gutters, entre otros problemas), y se descartó. No está en este port
    porque no está en la versión de la demo web de la que este port parte.
  - Detección de "página de texto" (para no fragmentar recaps/créditos) --
    también descartada en el mismo revert.

LÍMITE ARQUITECTÓNICO QUE NO CAMBIÓ AL PASAR A NATIVO
--------------------------------------------------------
El detector sigue siendo geométrico (por gutters), y esa técnica solo
puede producir una partición de la página -- nunca viñetas que se tocan,
se superponen, o una adentro de otra, ni bordes diagonales/formas
irregulares (eso lo maneja mejor "componentes conectados", que
deliberadamente no está acá). Para esos casos hace falta un modelo de
segmentación entrenado (SAM, YOLO-seg, MAGI estilo) integrado vía ONNX
Runtime o TensorFlow Lite -- sigue siendo el próximo paso grande si lo
querés seguir.

ESTRUCTURA DE ARCHIVOS
------------------------
  app/src/main/java/com/guidedview/reader/
    detection/PanelDetector.kt      — el algoritmo completo (compilado y
                                       probado dos veces acá: grilla normal
                                       y grilla rotada)
    model/ComicPage.kt              — clases de datos
    data/ComicLoader.kt             — lee CBZ/CBR/PDF, decodifica bitmaps
    data/db/RecentComicEntity.kt    — fila de Room: último archivo + posición
    data/db/RecentComicDao.kt       — consultas de Room
    data/db/AppDatabase.kt          — base de datos Room
    viewmodel/ReaderViewModel.kt    — estado, caché LRU, miniaturas, posición,
                                       reescanear todo
    ui/ReaderScreen.kt              — TODA la interfaz: lector, lupa (con
                                       mapeo de coordenadas real), modo
                                       inmersivo, biblioteca, debug, ajustes
    ui/theme/Theme.kt               — tema blanco/negro
    MainActivity.kt                 — punto de entrada

  test/DetectorTest.kt — grilla 2x2 normal (compilado y corrido acá).
  test/DeskewTest.kt   — la misma grilla rotada 3° (compilado y corrido acá).
