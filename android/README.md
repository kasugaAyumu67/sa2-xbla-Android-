# Sonic Adventure 2 en Android: estado

Port de sa2-nx (ReXGlue, SDK con parches de Android) a Android arm64. Lo hace el workflow
`.github/workflows/android-sa2.yml`: codegen, SDK y SDL3, `libmain.so` y el APK.

## Qué hay

| Paso | Qué | Dónde | Estado |
|---|---|---|---|
| 1 | Codegen del juego (`default.xex`) | `codegen/`, `codegen-sa2.yml` | Hecho en sesiones anteriores |
| 2 | `libmain.so` con el SDK de Android | `android/game/CMakeLists.txt` | CMake completo, incluido el módulo de datos; sin compilar |
| 3 | Registro de `Data_DLL` en la entrada de la app | `android/game/src/sa2_android_app.cpp` | Hecho; sin compilar |
| 4 | App: selector de zip o carpeta, validación, nombre e icono | `android/app/` | Importador probado en el host; UI sin compilar |
| 5 | Touch: 4 layouts de sa2 touch, editable, ultrawide sin estirar | `TouchControls.kt`, `EditorPanel.kt`, `sa2_android_pad.cpp` | Hecho; sin compilar ni probar en el teléfono |
| 6 | Workflow del APK | `android-sa2.yml` (pasos de jniLibs, Gradle, artefacto) | Hecho; primera ejecución pendiente |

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

## Lo que falta o no está comprobado

1. **Precompilación de shaders (sin resolver).** Lo pediste sin tirones y no está hecho. El port de Jim tampoco
   lo resolvió en Android (`docs/ANDROID-PORT.md`, pendiente 2). Lo que hay que decidir: si el SDK de Vulkan ofrece
   una caché de pipelines que se pueda construir en bloque antes de jugar (el SDK tiene
   `InitializeShaderStorage(..., blocking)` en el backend D3D12, hay que mirar el equivalente Vulkan), o si hace
   falta una pasada de calentamiento al importar el paquete, como la de Jim en PC. Hasta entonces, el primer
   encuentro con cada shader provocará un tirón.
2. **Lector de paquete STFS (no portado).** La app rechaza el archivo LIVE crudo con un mensaje claro y pide el ZIP
   o la carpeta extraída. El lector de sa2-nx es solo de PC.
3. **Layout por personaje.** El usuario elige el diseño en el editor. La app no lee qué personaje está activo.
4. **Asignación de botones (supuesta, no probada).** Los botones de acción de cada layout se asignan a A, B, X, Y
   según su posición y su dibujo: saltar=A, disparar=X, boost=Y, planear=A, golpear=X, radar=Y en Knuckles. Hay que
   confirmar cada uno en partida. El icono de Knuckles/Rouge con el globo se tomó como "golpear".
5. **Compilación no comprobada.** Ni el C++ (necesita el SDK de sa2-nx compilado para Android), ni Kotlin (no hay
   compilador de Kotlin ni android.jar aquí), ni el workflow en GitHub. Solo se probó el importador Java en el host
   (`GameImporter.java`: los cuatro caminos de rechazo: tamaño, SHA-1, falta de default.xex y ruta fuera de la carpeta).
   El caso feliz necesita los archivos reales del juego.

## Orden de la primera ejecución

Lo primero que puede fallar, en orden: el codegen de `Data_DLL` (`generated/data_dll` tiene que existir), el enlace
parcial con `ld.lld -r`, la compilación de Kotlin, y el arranque (los logs de `logcat` con etiquetas `SA2`, `SDL`
y `rex`).
