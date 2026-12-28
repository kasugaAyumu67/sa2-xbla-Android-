# Sonic Adventure 2 en Android: estado

Port de sa2-nx (ReXGlue, SDK con parches de Android) a Android arm64. Lo hace el workflow
`.github/workflows/android-sa2.yml`: codegen, SDK y SDL3, `libmain.so` y el APK.

## Qué hay

| Paso | Qué | Dónde | Estado |
|---|---|---|---|
| 1 | Codegen del juego (`default.xex`) | `codegen/`, `codegen-sa2.yml` | Hecho en sesiones anteriores |
| 2 | `libmain.so` con el SDK de Android | `android/game/CMakeLists.txt` | CMake completo, incluido el módulo de datos; sin compilar |
| 3 | Registro de `Data_DLL` en la entrada de la app | `android/game/src/sa2_android_app.cpp` | Hecho; sin compilar |
| 4 | App: selector de zip, carpeta o paquete STFS (Xbox LIVE), validación, nombre e icono | `android/app/`, `android/game/src/sa2_android_install.cpp` | Importador probado en el host; lector STFS con el del SDK, compilado en sintaxis; sin ejecutar |
| 5 | Touch: 4 layouts de sa2 touch, editable, ultrawide sin estirar | `TouchControls.kt`, `EditorPanel.kt`, `sa2_android_pad.cpp` | Hecho; sin compilar ni probar en el teléfono |
| 6 | Workflow del APK | `android-sa2.yml` (pasos de jniLibs, Gradle, artefacto) | Hecho; primera ejecución pendiente |
| SDK 15 | Persistencia de la caché de shaders en Android | `android/sdk-patches/0015-*.patch` | Hecho: aplica tras el 0014 (`git apply --check`); sin compilar |
| SDK 16 | Caché de pipelines del driver (`VkPipelineCache`) persistida | `android/sdk-patches/0016-*.patch` | Hecho: aplica tras el 0015; sin compilar. Tres funciones añadidas a `device_1_0.inc` |

### Paso 2 y 3: el módulo de datos

`gd/DLL/xbox 360/Data_DLL.xex` (el módulo de etapas) no se puede cargar como biblioteca en Android con el mismo
mecanismo que en PC. Se hace lo que sa2-nx hace en Switch: el módulo se enlaza dentro de `libmain.so` con
`ld.lld -r`, sus símbolos ocultos se vuelven locales (`--localize-hidden`) porque ambos módulos se generan con el mismo
nombre de proyecto, y sus dos puntos de entrada se renombran (`ReXModule_Register_renut_Data_DLL`, ...). La app los
registra con `RegisterStaticModule("renut_Data_DLL", ...)` antes de que el juego los pida.

### Paso 5: táctil

- Layouts: `PadProfiles` con las posiciones medidas en las cuatro imágenes `layout de ...` de sa2 touch.
  Cada control se mueve, cambia de tamaño y de opacidad en modo edición (engranaje). Se guarda por perfil.
- El estado del pad entra en el juego por el hook de `sub_8290BAB8` (el XamInputGetState de la capa de pad del
  juego, el mismo punto que usa sa2-nx en `sa2_controls.cpp`). Se mezcla con el mando físico: los botones se suman
  y el stick izquierdo sustituye al del mando solo cuando el táctil lo mueve.
- Ultrawide: la imagen es 16:9 con `--present_letterbox=true`; las barras negras no se estiran.

### Lector de paquetes STFS (paso 4)

El SDK ya trae un lector de paquetes LIVE/PIRS: `rex::filesystem::StfsContainerDevice`, el mismo que usa el SDK al
instalar contenido descargado en PC y Switch. No hace falta portar nada. La app copia el paquete elegido a la caché
(el SDK no lee URIs `content://`, parche 0012), comprueba el ID de título (`0x58411202`, en la cabecera, offset `0x360`,
big-endian) y lo extrae con `sa2_android_install.cpp`, que repite el bucle de `ExtractEntry`. Después pasa por el mismo
`GameImporter.commit` que el ZIP. El SDK no descifra el STFS: los datos de un paquete XBLA van sin cifrar, igual que
en el extractor de Jim.

### Caché de shaders (paso 5, rendimiento)

Lo que encontré en el SDK y por qué había tirones:

- Al arrancar, `rex_app.cpp` llama a `InitializeShaderStorage(..., blocking = true)` antes de reanudar el hilo del
  juego. Eso reconstruye todos los pipelines guardados (descripciones y microcódigo de los shaders, en `.xsh` y en el
  fichero de pipelines) mientras el juego espera. Si la caché tiene lo que la partida usa, no hay tirón al jugar.
- Pero en Android esa caché nunca se conservaba. Los ficheros se abren con `fopen(..., "a+b")` y se lee la cabecera
  sin posicionarse antes. En bionic, una `a+` empieza a leer al final del fichero (glibc, al principio; man-pages lo
  documenta). La lectura de la cabecera falla, el SDK trunca el fichero a 0 y escribe una cabecera nueva en cada
  arranque. El parche 0015 añade el `Seek` al principio. El mismo problema lo describe GoldenEye Recomp en su versión
  de 2026 ("Android storage never persisted (bionic a+b read bug)").
- El SDK no guardaba el `VkPipelineCache` del driver: cada arranque volvía a compilar los pipelines en el driver.
  El parche 0016 lo guarda en `shaders/shareable/<título>.driver.vkpc`, con cabecera (versión del driver y hash del
  contenido), escritura a un `.tmp` y `rename`, y un mutex porque Vulkan exige sincronizar el caché. Se carga antes
  de cualquier creación y se guarda al apagar la caché de shaders. Blue Dragon Recomp hace lo mismo y lo presenta como
  mejora de arranque en la segunda ejecución.

Lo que falta para que la primera partida tampoco tenga tirones: ver «Lo que falta».

### Referencias consultadas

- sa2-nx `docs/1.0.6/porting-guide.md`, sección 6 (shaders): en Switch los contenedores se traducen antes (XenosRecomp
  → HLSL → DXC → SPIR-V) y se empaquetan; se recopilan todos los shaders del juego y se traducen en el dispositivo.
- sa2-nx `docs/1.0.6/renut-renderer.md`: en Switch la lista de pipelines se graba jugando y se precalienta.
- GoldenEye Recomp (Android, ReXGlue): semilla de shaders empaquetada, copiada a la caché en el primer arranque,
  y el bug de `a+b` en bionic (notas de la versión 1.5.0).
- Blue Dragon Recomp (Android, ReXGlue): el usuario elige sus discos/archivos y la app los copia a su almacenamiento;
  caché persistente de pipelines del driver (versión 2).
- Ports de ReXGlue con parches propios para Android: Blue Dragon, GoldenEye (fork del SDK con Linux y Android),
  reNut Android, NFSMW/Carbon, 'Splosion Man (26 parches del SDK). El modelo de este repo (conjunto de parches
  en `sdk-patches/`) es el mismo.
- Jim (`docs/ANDROID-PORT.md`): «precompilación de shaders antes de jugar» sin resolver en Android.

## Lo que falta o no está comprobado

1. **Calentamiento de shaders (no hecho).** Con el parche 0015, la caché persiste entre arranques, pero la primera
   partida sólo se beneficia de lo que ya está guardado. Hace falta una pasada de calentamiento tras instalar el
   paquete: arrancar el juego con un modo `--sa2_warmup` que recorra menús y niveles con pulsaciones inyectadas
   (el mismo punto del pad que usa `sa2_android_pad.cpp`) hasta que el SDK haya escrito sus pipelines. Decisión
   pendiente: `async_shader_compilation` (true por defecto en el SDK) evita el bloqueo al encontrar un pipeline
   nuevo, a cambio de unos fotogramas con artefactos. Con `false` el mismo pipeline provoca un tirón. La cobertura
   de la pasada no será total: una zona que nadie recorrió seguirá teniendo su primer uso con tirón o artefactos.
   Esta es la parte que decide si la experiencia cumple «sin tirones».
2. **Guardado del driver solo al apagar.** El parche 0016 guarda al salir del juego (o al reiniciar la caché). Si
   el proceso muere (Android lo mata con frecuencia), esa sesión se pierde. Mejora: guardar también al pasar a
   segundo plano, pero hay que hacerlo fuera del hilo del juego, o se nota como tirón.
3. **Layout por personaje.** El usuario elige el diseño en el editor. La app no lee qué personaje está activo.
4. **Asignación de botones (supuesta, no probada).** Los botones de acción de cada layout se asignan a A, B, X, Y
   según su posición y su dibujo: saltar=A, disparar=X, boost=Y, planear=A, golpear=X, radar=Y en Knuckles. Hay que
   confirmar cada uno en partida. El icono de Knuckles/Rouge con el globo se tomó como "golpear".
5. **Compilación no comprobada.** Ni el C++ (necesita el SDK de sa2-nx compilado para Android), ni Kotlin (no hay
   compilador de Kotlin ni android.jar aquí), ni el workflow en GitHub. Solo se probó el importador Java en el host
   (`GameImporter.java`: los cuatro caminos de rechazo: tamaño, SHA-1, falta de default.xex y ruta fuera de la carpeta).
   El caso feliz necesita los archivos reales del juego. `sa2_android_install.cpp` compila en sintaxis contra los
   headers del SDK (g++ 13, con los parches 1 a 15 aplicados). `sa2_android_pad.cpp` solo falla por el choque de
   `chrono.h` con libstdc++ 13, que no existe con el NDK (clang y libc++).

## Orden de la primera ejecución

Lo primero que puede fallar, en orden: el codegen de `Data_DLL` (`generated/data_dll` tiene que existir), el enlace
parcial con `ld.lld -r`, la compilación de Kotlin, la extracción STFS (con un paquete real: el log dice qué entrada
falla), y el arranque (los logs de `logcat` con etiquetas `SA2`, `SDL` y `rex`). Después del primer arranque, mira
en `files/sa2/cache/shaders/shareable/` que el `.xsh` crezca: si no crece, el parche 0015 no está aplicado.
