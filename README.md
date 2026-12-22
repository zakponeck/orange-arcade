# 🍊 Orange Arcade

Emulador arcade para Android de **zakponeck**
(vargvikernes05@gmail.com), con el núcleo libre **MAME 2003-Plus**
(libretro, licencia MAME no comercial: app gratis, no se vende).

## Qué hace

- Biblioteca con búsqueda, favoritos, carátulas (propias o generadas),
  tiempo jugado y estados por juego.
- Importa tus ZIP de ROMs tal cual (el nombre del ZIP es el set,
  ej. `mslug.zip`), escanea carpeta/SD; BIOS y sets padre
  (`neogeo.zip`, etc.) se importan igual y quedan junto a los juegos.
- Controles redondos translúcidos movibles y redimensionables
  (arrastrar y pellizcar), COIN + START + 6 botones, d-pad en cruz
  con diagonales, mando y teclado.
- 10 estados con miniatura, rewind ~30 s, velocidad 0.5x-4x, captura,
  filtros y sonido.
- Cheats: importa tu `cheat.dat` de MAME y actívalos en el menú del
  juego; hiscores automáticos.
- Sync por respaldo ZIP y WebDAV (estados, saves, carátulas).
- APK universal arm64-v8a / armeabi-v7a / x86_64 / x86, Android 7+,
  TV/tablet/foldable. Créditos en Ajustes: zakponeck.

Multijugador: todavía no (primero lo importante); vendrá después.

## Compilar

`./build.sh` con JDK 17, SDK 35 y NDK r26, o GitHub Actions
(`.github/workflows/build.yml`): compila, firma con los secretos
`ORANGE_KEYSTORE_BASE64` / `ORANGE_KEYSTORE_PASSWORD` y publica el APK
en GitHub Releases al etiquetar `v*`.

Sin juegos, ROMs ni BIOS incluidos. Licencias en `docs/LICENCIAS.md`.
