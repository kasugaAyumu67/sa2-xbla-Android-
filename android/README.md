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
| 5b | Preparación de shaders en el teléfono (primer arranque tras instalar) | `Sa2Prepare.kt`, `sa2_android_prepare.h`, `sa2_android_pad.cpp`, `sa2_android_app.cpp` | Hecho; sin compilar ni probar |
| SDK 16 | Caché de pipelines del driver (`VkPipelineCache`) persistida | `android/sdk-patches/0016-*.patch` | Hecho: aplica tras el 0015; sin compilar. Tres funciones añadidas a `device_1_0.inc` |
| SDK 25 | ADPF: sesión de Performance Hint (hilo de juego, de pintado y frames a 60 fps), cargada en tiempo de ejecución desde libandroid.so | `android/sdk-patches/0025-*.patch`, `src/ui/sa2_android_perf_hint.h` | Hecho: aplica tras el 0024 (25/25 sobre el SDK de nx); sin compilar ni probar en el teléfono |
| SDK 26 | Caché del driver: guardado periódico en un hilo propio (cada 10 s tras pipelines nuevos) y motivo de cada carga y cada fallo en el log | `android/sdk-patches/0026-*.patch` | Verificado en el log 2026-12-29 (sa2_1.log): carga y guardado funcionan. Hecho: aplica tras el 0025 (26/26 sobre el SDK de nx); sin compilar ni probar en el teléfono |
| SDK 27 | Estado dinámico extendido (VK_EXT_extended_dynamic_state): cull mode y front face por draw, fuera de la clave del pipeline. Detrás del cvar `vulkan_extended_dynamic_state` (desactivado por defecto; opción en Ajustes) | `android/sdk-patches/0027-*.patch` | Aplica tras el 0026 (27/27 sobre el SDK de nx); sin compilar ni probar en el teléfono |
| SDK 28 | Hilos del host fijados a los núcleos grandes, con la regla de Marathon: `cpu_capacity` (o frecuencia máxima), fijación solo si hay núcleos lentos y quedan al menos 3 rápidos | `android/sdk-patches/0028-*.patch`; prueba en `android/tests/affinity_mask_test.cpp` | Aplica tras el 0027 (28/28 sobre el SDK de nx); compilada en el host, sin probar en el teléfono |
| SDK 29 | Métricas en el log: `[shader-hitch]` por cada creación de pipeline de 8 ms o más; `[perf]` con pipelines creados, el más lento de la ventana y vblanks saltados; límite de 4 vblanks por pasada (como ReXGlue upstream) | `android/sdk-patches/0029-*.patch`; prueba en `android/tests/sa2_0029_metrics_test.cpp` | Aplica tras el 0028 (29/29 sobre el SDK de nx); compilado solo en el host, sin probar en el teléfono |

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

### Preparación de shaders en el teléfono (paso 5b)

Mismo principio que NFSMW Android Evolved (biblioteca de shaders generada en el dispositivo con la copia del usuario)
y que el Switch (pipelines grabados y precalentados al arrancar), con nuestro SDK:

1. Tras instalar, el lanzador arranca el juego en modo preparación. No deja jugar hasta que termina.
2. El juego recorre una ruta fija por menús y un nivel. Es la misma ruta que sa2-nx usa en su entrada guionizada
   (`26:START,31:A,33:LEFT,35:A,40:A,46:RIGHT:0.5,48:A,70:LY-:30`, con comprobación en PC y emulador: archivo, menús,
   mapa y City Escape). La ruta se inyecta por el hook de pad, en el mismo punto que el táctil.
3. Mientras corre, el SDK guarda cada shader y pipeline que crea (`.xsh` y fichero de pipelines) y el driver guarda
   su caché (0016). Una pulsación empieza en la primera lectura de pad a partir de su instante: un juego lento va
   tarde, pero no pierde pulsaciones.
4. Al terminar la ruta, la app se cierra con su apagado normal, que es donde el SDK vacía su caché. `OnShutdown`
   escribe `prepare.done`, y el lanzador marca el juego como preparado (`shaders-ready`, con la fecha de
   `default.xex`, así una reinstalación vuelve a preparar).

Límites que conviene saber:
- La ruta es de tiempo fijo y cubre un nivel. Lo que el juego haga fuera de esa ruta sigue creando pipelines en la
  primera vez. La cobertura real hay que medirla en el teléfono (los aciertos y fallos de la caché de pipelines).
- Las duraciones son las de un PC y un emulador. Un teléfono más lento tarda más, no se salta nada.
- Hace falta comprobar que el SDK escribe el `.xsh` y el driver escribe `driver.vkpc` antes de que el proceso muera.

## Diagnóstico con el log

Qué buscar en `logcat` o en `files/sa2/logs` después de cada prueba (las líneas las escribe el SDK):

- `driver pipeline cache ... (N bytes from the file: <motivo>)`: al arrancar. El motivo dice por qué la caché del
  driver se usa o no (`no file yet`, `bad magic`, `made by another driver version`, `hash mismatch`, `file truncated`, `loaded`).
- `driver pipeline cache saved (periodic|shutdown): N bytes, M pipelines made this run, X ms`: cada guardado.
- `driver pipeline cache not saved (<motivo>)`: cada fallo de guardado, con el paso que falló y el error del sistema.
- `Creating graphics pipeline state`: un pipeline creado en el driver. Después de la preparación, en la partida,
  debería aparecer casi nunca. Cada línea es un posible tirón.
- `[perf] 5 s: X fps ... Bottleneck: ...`: fps y el cuello de botella de cada ventana de 5 s.
- `Created ... swapchain ... presentation mode`: modo de presentación elegido (MAILBOX, FIFO, ...).
- `invalid texture bindings per frame`: texturas que no se enlazaron; un valor alto indica fallos de caché de texturas.

La preparación de shaders (cubierta opaca en `GameActivity`) no cambia estas líneas: el SDK sigue escribiéndolas
mientras la cubierta está puesta. Sirven para medir cuántos pipelines faltan después de preparar.

## Lo que falta o no está comprobado

1. **Cobertura del calentamiento (pendiente de medir).** El calentamiento existe (paso 5b), pero cubre una ruta de
   un nivel. Hay que medir en el teléfono qué pipelines faltan después de jugar. Hace falta una pasada de calentamiento tras instalar el
   paquete: arrancar el juego con un modo `--sa2_warmup` que recorra menús y niveles con pulsaciones inyectadas
   (el mismo punto del pad que usa `sa2_android_pad.cpp`) hasta que el SDK haya escrito sus pipelines. Decisión
   pendiente: `async_shader_compilation` (true por defecto en el SDK) evita el bloqueo al encontrar un pipeline
   nuevo, a cambio de unos fotogramas con artefactos. Con `false` el mismo pipeline provoca un tirón. La cobertura
   de la pasada no será total: una zona que nadie recorrió seguirá teniendo su primer uso con tirón o artefactos.
   Esta es la parte que decide si la experiencia cumple «sin tirones».
2. **Guardado del driver (resuelto en el parche 0026, pendiente de comprobar).** El guardado ya no depende de
   apagar: un hilo guarda cada 10 s tras pipelines nuevos. Comprobar en el log que aparecen `driver pipeline cache saved`
   y que el siguiente arranque dice `loaded`. El texto original era: guardado solo al apagar. El parche 0016 guarda al salir del juego (o al reiniciar la caché). Si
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

## Actualizar la app sin desinstalarla (firma fija)

Android solo instala encima de una app firmada con la misma clave. Sin `SA2_KEYSTORE_B64`, el workflow firma con la clave
debug del runner, que es distinta en cada ejecución: por eso hay que desinstalar antes de cada build (y se pierden las
partidas guardadas). Con una clave fija, cada APK se instala sobre el anterior.

Una vez, en tu máquina (guarda el `.jks` fuera del repo):

    keytool -genkeypair -v -keystore sa2-release.jks -alias sa2 -keyalg RSA -keysize 2048 -validity 10000

Después añade en Settings > Secrets and variables > Actions:

- `SA2_KEYSTORE_B64`: `base64 -w0 sa2-release.jks`
- `SA2_KEYSTORE_PASSWORD`: la contraseña del almacén
- `SA2_KEY_ALIAS`: `sa2`
- `SA2_KEY_PASSWORD`: la contraseña de la clave

Importante: si el teléfono tiene instalado un APK firmado con la clave anterior (la de debug), la primera instalación
con la clave nueva requiere desinstalar una vez. Después ya se actualiza sin perder nada. No guardes el `.jks` ni sus
contraseñas en el repo; si se pierde la clave, hay que volver a desinstalar.

## Vibración del teléfono

El juego manda su vibración al SDK (`InputSystem::SetState`, parche `sdk-patches/0019-android-phone-rumble.patch`); el
SDK la pasa a `sa2_android_phone_rumble` (`game/src/sa2_android_pad.cpp`), que la entrega a `NativeBridge.onPhoneRumble`
(Kotlin) y ahí se usa el motor del teléfono. El juego manda la vibración en cada cuadro, así que cada llamada es un
pulso corto de 60 ms. Se apaga en el panel de edición ("Vibración: no").

## Ocultar el táctil con mando

Al usar un mando físico (botón o stick), los controles táctiles se ocultan (`GameActivity`) y el pad deja de enviar
entrada; al tocar la pantalla vuelven. Se apaga en el panel de edición ("Ocultar táctil con mando: no"). Las opciones
se guardan en `AppSettings` (SharedPreferences `sa2_settings`).

Sin probar en el teléfono todavía: la compilación de Kotlin y del parche 0019 no se ha ejecutado en el runner.

## Rendimiento (medido en el Poco, log de la sesión del 28-dic)

Los fps salen de las marcas `early acquisition: N of M frames` del presentador (cada 600 frames), con su hora:

- El juego va a unos 60 fps: los tramos de 600 frames dan 58 a 60, con dos bajadas (52 fps, y 17 fps durante 34 s).
- El presentador no espera al refresco: `implicit vsync no`, modo MAILBOX. Ese es el orden de prioridad del SDK en
  Android (IMMEDIATE, luego MAILBOX, luego FIFO_RELAXED, luego FIFO), por eso el vsync no existía en la app.
- El ritmo de 60 viene del vblank que emula el SDK (`SetInterruptCallback`), no del presentador.
- El aviso `Texture fetch constant ... has "invalid" type` salía 2.274 veces en 4 minutos (80 % del log). Parte de los tramos lentos
  coincide con esa inundación (no todos: el de 52 fps no tiene avisos). El parche `sdk-patches/0020-android-invalid-fetch-log-once.patch` lo deja en 1, 2, 4, 8...
  ocurrencias. La causa de fondo (el juego liga fetch constants vacías en casi cada draw) sigue sin resolver.
- Fallan al abrirse 24 paquetes del juego (`gd\prs\*.pak`, `forMovie.pak`, ...), con 0xC000000F. Lo más probable es que
  falten en el `game/` del teléfono; hay que comprobarlo con la carpeta extraída.

Ajustes nuevos: vsync (on por defecto: FIFO, sin tearing; off: MAILBOX/IMMEDIATE). Se aplica al reiniciar el juego.

Para 100-120 fps hay que desacoplar la lógica del juego del vblank de 60 Hz. Hoy la velocidad de SA2 sigue a su frame
rate (lo dice la documentación de sa2-nx): subir los fps sin más aceleraría el juego. Antes de eso: fijar 60 estables
(ADPF y el overlay de fps, como hacen Blue Dragon Recomp y Liberty Recompiled), y luego medir qué tanto de cada cuadro
es CPU y cuánto GPU.

## Launcher: ajustes, contador de fps y resumen de rendimiento

Los ajustes ya no están en el panel de edición, sino en el launcher (que ahora se puede desplazar):

- **Sincronizar con la pantalla (vsync)**: activado por defecto (FIFO, sin tearing). Desactivado, el presentador usa
  MAILBOX o IMMEDIATE. Se aplica al reiniciar el juego: el SDK lee esas cvars al crear el swapchain.
- **Mostrar contador de fps en el juego**: fps y tiempo de cuadro, arriba a la derecha. Los cuenta el parche
  `sdk-patches/0021-android-presented-frames.patch` (frames que el presentador pone en pantalla).
- **Vibración del teléfono** y **ocultar los controles táctiles al usar un mando**.
- **Rendimiento**: al parar el juego se guarda la media de fps de la sesión, el peor medio segundo y los frames. El
  launcher lo muestra como "Última sesión".

El contador se muestrea cada medio segundo, también cuando está oculto, para que el resumen siempre exista.

## Vibración: diagnóstico

Sin el permiso `android.permission.VIBRATE` el teléfono no vibra y el error se perdía. Ya está en el manifest. Para
comprobar que llega cada pulso, busca en el log del juego (`sa2.log`) y en logcat (etiqueta `SA2`):

- `[sa2] phone rumble, 5 s: N calls from the game, M with a motor on, strongest X of 65535`: lo que manda el juego.
  Si N es 0, el juego no llama a `XamInputSetState` y el problema está antes del teléfono.
- `vibración, 5 s: ... fallos del teléfono K`: lo que el teléfono hizo con esas llamadas. K > 0 es un error de Android
  (el texto del error sale en logcat).
- La línea del arranque: ajuste, vibrador, motor, control de amplitud y permiso.

El launcher relee el resumen al volver a él (`onResume`): tras una sesión, "Última sesión" muestra los datos nuevos sin
reiniciar la app.

## Vibración: cómo se manda ahora

El juego no manda la vibración en cada cuadro, sino cuando un motor cambia (encender, apagar o cambiar de intensidad).
Por eso el teléfono ya no vibra un pulso corto: mientras el juego tiene el motor encendido, `NativeBridge` mantiene la
onda repetida, y la para cuando el juego lo apaga (`motor apagado tras N ms` en logcat dice cuánto duró).

## Rendimiento: la línea [perf]

Cada 5 segundos, el presentador escribe en `sa2.log` una línea como esta:

    [perf] 5 s: 14.3 fps (70.00 ms per frame). Busy: presenting 45% (waits for the display), draws 52%, textures 21%, pipelines 3%, game code 55%. Draws per frame 310, invalid texture bindings per frame 22.0. Bottleneck: command processor (draws, textures, pipelines).

- **fps y ms por frame**: el ritmo real que ve el jugador.
- **Busy**: qué parte del tiempo de reloj estuvo ocupada cada zona. Son porcentajes del tiempo de la ventana, y pueden
  sumar más de 100 % porque el procesador de comandos y el hilo del juego corren en paralelo.
  - *presenting*: presentar el frame, incluida la espera del vsync (no es trabajo: esperar a la pantalla cuenta aquí).
  - *draws*: el procesador de comandos dibujando, sin contar texturas ni pipelines.
  - *textures*: ligar las texturas de cada draw (`BindingInfoFromFetchConstant`).
  - *pipelines*: crear pipelines nuevos (`EnsurePipelineCreated`).
  - *game code*: el hilo del juego fuera de presentar (el código del juego, PowerPC).
- **Draws per frame** y **invalid texture bindings per frame**: el trabajo por frame, para leer los porcentajes.
- **Bottleneck**: se decide así. Con 58 fps o más: ninguno. Por debajo: si el procesador de comandos ocupa más tiempo que
  el hilo del juego, el cuello es el procesador de comandos; si no, es el código del juego.

Lo que no mide: el tiempo de los demás comandos del procesador (copias, resoluciones) queda dentro de "draws" solo si
pasa por `IssueDraw`. Si "busy" suma bajo y el fps también, el resto está fuera de lo medido.

## Rendimiento: diagnóstico de la caída (sa2_1_.log)

Con el build anterior el log muestra dos fases. A 60 fps el hilo del juego ocupa unos 16 ms por frame (código del juego
casi al 100 % de su presupuesto). En la caída, los fps bajan a 12–25 mientras el presentador está bloqueado dentro de
`PaintAndPresent` el 60–70 % del tiempo, y el número de draws por frame sube de ~30 a 1000–1900. Eso no es el código del
juego: el hilo de pintado espera a la GPU o al lock de la cola.

Para saber qué llamada espera, la app activa `present_painted_profile` (argumento `--present_painted_profile=true`). El
SDK escribe cada 600 frames la línea `[presenter] PaintAndPresent breakdown` con el tiempo medio y el peor caso de cada
paso: espera al envío anterior, reset del pool, adquisición, mailbox, descriptores, pipeline, grabado, lock de la cola,
`vkQueueSubmit`, `vkQueuePresentKHR`. Con esa línea, el cuello queda identificado por nombre.

## Cómo leer el log para encontrar el cuello de botella

Cada 5 segundos, `[perf]` dice el ritmo y el tiempo ocupado de cada parte. Los pasos, en orden:

1. **Command processor waiting for the game**: el procesador de comandos espera sin trabajo a que el juego le mande
   comandos. Si pasa del 50 %, el límite es el código del juego (la emulación de la CPU). Ahí están los cambios de
   código que cuentan (menos trabajo por frame en el juego, o más rápido el código emulado).
2. **Presenting**: el hilo de pintado está bloqueado dentro de `PaintAndPresent` (espera a la GPU o al lock de la cola).
   Si pasa del 35 %, mira el desglose `[presenter] PaintAndPresent breakdown` (cada 600 frames): la columna con el mayor
   tiempo medio y peor caso es la llamada que espera.
3. **Command processor executing**: si el procesador está casi siempre ocupado y no hay presentación bloqueada, el coste
   está en los comandos: dibujos, texturas (`textures`) y pipelines. Mira los números por frame (`Draws per frame`,
   `invalid texture bindings per frame`) para ver qué lo dispara.

El veredicto de la línea aplica esos mismos criterios, en ese orden, y solo cuando el fps está por debajo de 58.

## Pruebas descartadas

- **`gpu_allow_invalid_fetch_constants=true` por defecto en Android (log 2026-12-29 23:57):** las texturas inválidas bajaron
  de 120-144 a 3 por frame, pero el nivel pasó de 27-39 fps a unos 10 fps y los draws por frame de ~400 a ~1500. Con la
  opción en falso el motor descarta esos draws como fallos de binding; con la opción en verdadero se ejecutan. Por eso se
  revirtió el default. Queda como cvar para pruebas A/B en el mismo punto del nivel.

## Estado dinámico extendido (SDK 27)

Activar en Ajustes → "Estado dinámico extendido". Qué esperar al probarlo:
- El log debe mostrar el arranque sin errores de Vulkan. Un error de validación sobre `CULL_MODE` o `FRONT_FACE` indica
  que el driver no acepta el estado dinámico; en ese caso desactivar la opción.
- Comparar fps en el mismo punto del nivel con la opción activada y desactivada.
- Cuántos pipelines se crean en la partida (`Creating graphics pipeline state`) debe bajar, porque cull y front face ya no
  forman parte de la clave del pipeline.

Análisis de los ports de referencia: `android/docs/ANALISIS_REFERENCIAS.md`.

## Cómo leer el log de rendimiento (SDK 29)

- `[perf] 5 s: X fps ... Bottleneck: ...`: una línea cada 5 s. Campos nuevos: `Pipelines created N (slowest X ms)`
  (pipelines creados en la ventana y el más lento) y `vblanks skipped N` (vblanks descartados por el límite de 4).
- `Bottleneck: pipeline creation (shaders compiled during play...)`: el cuello de botella es crear shaders en la partida.
  Aparece cuando los pipelines consumen 15 % o más del tiempo de la ventana.
- `[shader-hitch] pipeline creation took X ms (priority P)`: una creación de 8 ms o más. Cada línea es un tirón probable.
  Prioridad 3 = render target visible 0, 2 = otro RT visible, 1 = solo profundidad, 0 = RT sin usar.
- `vblanks skipped` alto con fps estables: el juego se atrasó y se descartaron frames de catch-up, no es un problema.
- `vblanks skipped` alto con fps bajos: el juego tarda más de un intervalo por frame; el cuello de botella es el juego.

Pendiente: pre-rotación del swapchain (requiere pasada de remapeo; ver `docs/ANALISIS_REFERENCIAS.md`).

