# codegen

Manifiesto y configuración del codegen de Sonic Adventure 2 (XBLA 58411202, default.xex 0.0.0.3).

- Origen: sa2-nx (ChanseyIsTheBest/sa2-nx), commit `56ecc20d263709ff5472b9e8a61becf4d4a0e7cf`:
  `app/renut_manifest.toml`, `app/renut_config.toml`, `app/overrides.toml`, `app/overrides_data_dll.toml`,
  `app/config/` (solo los archivos que incluyen estos manifiestos). Las rutas del manifiesto cambiaron a este repo.
- El codegen (`rexglue`) sale del SDK vendorizado de sa2-nx, no del release 0.10.0 oficial: las claves
  `cr_as_local`, `elide_lr_stores`, etc. solo existen allí. CI lo compila en `codegen-sa2.yml`.
- Los archivos del juego (`assets/`) y el código generado (`generated/`) no se suben: están en `.gitignore`.
- Licencia: sa2-nx es GPL-3.0; estas configuraciones se copian con esa licencia.

Ejecutar (desde esta carpeta, con los archivos del juego en `assets/`):

    <rexglue> codegen renut_manifest.toml

## Segundo módulo (Data_DLL)

El manifiesto genera también `generated/data_dll/` (el módulo de etapas). En Android se enlaza dentro de `libmain.so`
(`android/game/CMakeLists.txt`); la CMake falla si esa carpeta no existe. Ver `android/README.md`.
