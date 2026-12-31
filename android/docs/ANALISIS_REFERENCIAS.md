# Análisis de los ports de referencia (sa2-xbla-Android)

Qué se revisó y qué se aplicó de cada uno. Los repos de NFSMW, NFS Carbon, Rayman Origins y MojoRecomp se leyeron
en su código y documentación (los zips subidos). Marathon y Unleashed no se subieron: solo se revisaron sus notas
de versión y READMEs públicos, no su código.

## Hallazgo principal: renderizador nativo

Rayman Origins (`docs/NATIVE_RENDERER.md`) y NFS Carbon (`docs/renderizador-nativo.md`) no emulan la GPU de Xbox 360.
Interceptan las llamadas D3D (CreateVertexShader, CreatePixelShader, DrawIndexedVertices...), leen el estado de
registros que el propio D3D guarda y dibujan con Vulkan usando shaders recompilados a SPIR-V de antemano. Rayman
reporta 60 fps en un Adreno 740 con el peor fotograma en 18 ms; la emulación Xenos da 30–55 fps con paradas de
100–620 ms. Carbon mide ~60 fps a 720p en un S25 con el renderizador nativo, frente a 20–30 fps con Xenos.

Esto es lo que más se acerca a lo que buscamos, y no se puede copiar en una sesión: hay que localizar las funciones
de D3D del juego (en SA2 XBLA, el mismo análisis que hizo Carbon), construir la biblioteca de shaders SPIR-V y
depurar pase a pase. Carbon tardó semanas. Queda como trabajo de fondo.

## Mali (NFSMW, `app/src/nfsmw_nativo_*.cpp`)

- Consultas de oclusión: `auto` las desactiva en Mali (`nfsmw_consultas_oclusion`) por crashes reportados en el driver.
  Nuestro SDK tiene `occlusion_query_enable`. Añadido un toggle en Ajustes para probarlo. El SDK por defecto las
  deja activas.
- Barreras de transferencia: Mali puede solapar transferencias seguidas sin barrera (`nfsmw_nativo_barreras_transferencia`).
  Nuestro SDK no tiene equivalente.
- Precisión relajada: Mali y Adreno hacen el doble de operaciones en 16 bits (`nfsmw_spirv_precision.h`). Nuestro SDK
  no marca RelaxedPrecision en el SPIR-V generado. Pendiente, requiere tocar el traductor de shaders.
- Textura BC: en GPUs sin BC, las BC1 se convierten en CPU. Nuestro SDK lo maneja por su cuenta; no lo revisé.
- Presentación: NFSMW midió que su frame tardaba ~38 ms, es decir 2,3 vsync, y eligió un mailbox de tres imágenes
  (`nfsmw_nativo_destinos.cpp`). Nuestro log muestra FIFO con 5 imágenes; el mismo análisis aplica.

## Marathon (notas de versión v0.1.6, v0.2.0, v0.3.8)

- Fijación de hilos a núcleos grandes: con ella, el tiempo de CPU del hilo de juego bajó a la mitad en un Pixel 7 Pro.
  **Aplicado** como parche 0028 (`android/sdk-patches/0028-android-pin-game-threads-big-cores.patch`).
- Pases de render amigables con tiles: los clears se hacen al iniciar el pase, no dentro, y las barreras solo esperan
  a las etapas que usan la textura. −10–15 % de GPU en Mali-G710. Nuestro SDK limpia dentro de pases con
  `vkCmdClearAttachments` (`src/graphics/vulkan/render_target_cache.cpp`, línea ~5446). Pendiente, cambio en el
  render target cache.
- Caché de pipelines en disco cada 30 s y al pasar a segundo plano: **ya cubierto** por el parche 0026.
- Escala de render 50 % o menos en Mali-G57. Nuestro SDK ya está a escala 1; probar `resolution_scale` a 0,5 es
  imposible sin cambiar el reescalado (no lo hay), así que queda como nota.
- Vulkan se revalida al volver del segundo plano (formato, modos de presentación, número de imágenes). Nuestro log
  muestra dos eventos `Presentation ... outdated`; conviene revisar que el swapchain se recree bien.

## Unleashed (notas públicas del port)

- Mali experimental: solo GPUs Valhall o posteriores con driver Vulkan 1.3 (confirmado en Dimensity 8300 Ultra,
  Mali-G615). Bifrost y anteriores no funcionan. Nuestro Immortalis-G925 es Valhall; compatible en teoría.
- En Adreno, el modo de render "Auto (Sysmem)" es el recomendado. No aplica directamente a Mali.

## Carbon (dynamic rendering)

- En Adreno, `vkCmdBeginRendering` hacía que el driver reservara memoria en cada pase, así que lo desactivaron
  (`vulkan_dynamic_rendering=false`). Ya está expuesto en Ajustes; falta probarlo en Mali.

## MojoRecomp

- Perfil por defecto: 720p nativo (1x), VSync desactivado, 30 fps. Métricas de frame pacing (`FramePacingProfiler`).
  No aporta un cambio concreto para nuestro log.

## Aplicado en esta versión

1. Parche 0028: fijación de los hilos del juego a los núcleos de frecuencia máxima alta, leídos de sysfs. Si la
   lectura falla, no cambia nada.
2. Toggle de consultas de oclusión en Ajustes y en el lanzador (por defecto activadas, como antes).

## Revisión de repos clonados (Marathon y Unleashed, código completo)

- Pre-rotación del swapchain (Marathon): nuestro SDK fuerza IDENTITY (`src/ui/vulkan/vulkan_presenter.cpp` ~1828). Implementarla requiere recompilar `guest_output_triangle_strip_rect_vs` (SPIR-V precompilado en `src/graphics/shaders/vulkan_spirv/`) para rotar en la pasada final, y revisar dimensiones del swapchain. No aplicado: sin compilador de shaders ni dispositivo para validarlo.
- Fences (Unleashed, reintentos por VK_TIMEOUT): nuestro SDK espera con UINT64_MAX (`vulkan_submission_tracker.cpp:122`, `vulkan_presenter.cpp:2132`), no hay timeout que reintentar. No aplica.
- Afinidad (Marathon): 0028 reescrito con su regla exacta (cpu_capacity, umbral de 50 %, mínimo 3 núcleos rápidos).

## Estado del plan aprobado

- Métricas de cuellos de botella y shaders en el log: hecho (SDK 29).
- Límite de vblanks como ReXGlue upstream: hecho (SDK 29).
- Pre-rotación con pasada de remapeo: pendiente. `glslangValidator` y `spirv-tools` ya están instalados en el contenedor.
- Revisión de FPCR en el codegen: parcial. nx tiene herramientas de análisis de modo de flush (`tools/flush_mode_flow.py`, `tools/fp_sign_ops.py`); no se confirmó el patrón de Marathon.

## Siguientes pasos por impacto

1. Medir el parche 0028 con el mismo tramo del nivel: tiempo de CPU del hilo de juego y fps.
2. Probar el toggle de oclusión en Mali y comparar draws, fps y si el juego se cuelga.
3. Pases de render amigables con tiles (clears al inicio del pase, barreras finas).
4. Precisión relajada en el SPIR-V generado, para Mali.
5. Renderizador nativo para SA2: trabajo de semanas; se puede empezar por localizar las funciones de D3D del juego.
