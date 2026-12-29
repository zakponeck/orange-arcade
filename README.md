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
  TV/tablet/foldable. Créditos en Ajustes: zakponeck
  (vargvikernes05@gmail.com).

## v1.6.6 (pulido)
- **Preferencias restauradas fuera de rango ya no cierran la app:** skin,
  shader, modo/tate/overlay, orientación, aspecto, preset, retardo WiFi,
  sensibilidad analógica y velocidad se acotan a su rango al leerlos y al
  restaurar un respaldo (antes un valor ajeno podía tumbar el menú).
  Lógica pura `ArcadePlus.clampIndex`, probada en JVM dentro de `build.sh`.
- **⚙ Ajustes** trae novedades y 🧪 qué probar; la invitación WiFi dice la
  versión real (v1.6.6).
- Sin cambios de núcleos (MAME 2003-Plus/FBNeo exactos de v1.6.5), ZIP,
  BIOS, estados ni controles. Misma firma: instala encima. **Fuera de
  tiendas** (licencias no comerciales), sin juegos ni BIOS (`neogeo.zip`
  lo importas tú). Compilado no es probado: falta prueba en el realme C75.

## v1.6.5
- Pulido: **puerta única de menús** en biblioteca y juego (doble toque no
  apila aperturas; la siguiente pantalla se encadena tras cerrar y el
  juego no se despausa entre menús) y doble toque no abre dos partidas.
- **Botones que caían en otra opción** corregidos: Macros ya no abre
  Clips, Tate ya no abre Shader, Modo de control (Normal/Analógico) ya
  no abre Editar controles/DIP. Despacho por acción exacta, probado.
- 🧹 **Liberar espacio** en ☰ y Ajustes, con conteo y confirmación:
  borra caché, temporales y copias derivadas de cheat/samples/artwork.
  El ZIP se lee intacto sin descomprimir en una sola copia junto a su
  BIOS/CHD (MAME/FBNeo buscan hermanos por nombre; `neogeo.zip` lo
  importas tú, no viene en la app). Nunca borra juegos, BIOS, estados,
  saves ni carátulas.
- **Presentación honesta** en ☰ del juego → Orientación, aspecto y
  presentación: Original / 480p / 720p / 1080p suave. El núcleo dibuja
  a su resolución nativa arcade; lo suave solo topa el alto al presentar
  (bilineal), no es render nativo.
- Controles por defecto sin solapes en vertical, juego dentro de los
  insets (notch/navegación), tema propio sin flash negro y aviso claro
  si un ZIP no abre (con la BIOS que falta) en vez de pantalla negra.
- ↺ Reiniciar juego sigue arriba del menú ☰, siempre con confirmación;
  ocultar/mostrar botón por botón (☰ nunca) se conserva.
- Misma firma que v1.6.4: instala encima conservando juegos y estados.
  Fuera de tiendas (MAME/FBNeo no comercial), sin juegos ni BIOS.

## v1.6.4
- 👁 **Ocultar/mostrar botón por botón** en ☰ → Editar controles: lista
  con conteo (D-PAD, A/B/X/Y/L/R, COIN, START, ↶, P1/P2, BURST y la
  palanca derecha en doble palanca), «Mostrar todos», fantasma ✕ en
  «Mover botones» (tocarlo lo muestra; mantener pulsado oculta) y el ☰
  siempre visible. Se guarda en el mismo ámbito que posiciones/tamaños
  (perfil solo este juego o global, por orientación) y restaurar
  conserva posición y tamaño exactos. Oculto jugando: no se ve ni
  recibe toques. Restablecer posiciones ya no resucita los ocultos.
- Misma firma que v1.6.3: instala encima conservando juegos y estados.
  Fuera de tiendas (MAME/FBNeo no comercial), sin juegos ni BIOS.

## v1.6.3
- 🎲 **Juego al azar** y 📊 **Estadísticas de biblioteca** en la barra
  lateral (☰): total/jugables, favoritos, tiempo total y más jugado,
  nunca jugados, estados, tamaño de ROMs y cuántos no tienen portada.
  El azar sale de la vista actual (respeta búsqueda/filtro) y nunca
  elige BIOS ni CHD sueltos.
- Botón **✕** junto al buscador: limpia búsqueda y filtro de un toque.
- Misma firma que v1.6.2: instala encima conservando juegos y estados.
  Fuera de tiendas (MAME/FBNeo no comercial), sin juegos ni BIOS.

## v1.6.2
- Cierre seguro al salir: los hilos de juego y audio se paran y se esperan
  antes de descargar el núcleo (antes una carrera podía cerrar la app al salir).
- Burst 4x ya no se queda pegado si abres el menú o sales manteniéndolo.

## v1.6.1

- **COIN/START ya no se pegan**: multitáctil por puntero (antes, pulsados
  como segundo dedo, nunca recibían el soltar) y soltar todas las entradas
  al abrir menú, rotar, cambiar P1/P2, reiniciar o salir de la app.
- **Pausa de verdad**: al abrir el menú del juego (1 jugador) o salir de la
  app, el núcleo y el audio se pausan; antes seguían en segundo plano.
  Ritmo de frames con precisión de nanos y recuperación acotada (sin deriva
  por debajo de 60 fps) y aviso FPS con enfriamiento.
- **Atómico y con topes**: estados, autoguardado, .sav, importación
  ZIP/CHD/.7z/carátulas/samples y restauración de respaldo escriben a
  temporal y renombran al terminar, con topes por archivo/total anti
  ZIP-bomba; un corte o disco lleno ya no destruye el archivo bueno.
  El respaldo ya no restaura el marcador de cuarentena del autoguardado,
  los datos/manifiesto se aplican solo si el ZIP entero se leyó bien y
  WebDAV sube en streaming (sin cargar todo en memoria).
- **Rominfo**: topes de entradas/tamaño, duplicados detectados, tamaños/CRC
  desconocidos sin «-1» y CHD explicado sin decir «ZIP ilegible».
- **Menú lateral** correcto al rotar (ancho y columnas) y sin esconderse a
  mitad de animación; **⬆ Buscar actualización** manual en la barra lateral
  (GitHub Releases, nada se descarga solo).
- Misma firma que v1.6.0: instala encima. Sin página ni tiendas
  (MAME/FBNeo no comercial).

## v1.6.0

- **Compatibilidad por núcleo con historial**: arranques, FPS y fallos de
  autoguardado por juego; recomendación MAME/FBNeo y cuarentena del
  autoguardado que crashea (se renombra, no se borra; estados manuales intactos).
- **Biblioteca**: metadatos (género/año/fabricante/jugadores/orientación/
  control/sistema CPS-1/CPS-2/CPS-3/Neo Geo/PGM/Irem/Psikyo), filtros,
  colecciones/etiquetas, duplicados por contenido, ocultar clones, carpeta
  simple, cuadrícula TV 1/2/3 columnas y navegación con mando.
- **Rominfo y diagnóstico**: entradas/CRC, clon/padre/BIOS, hack probable,
  romset viejo/nuevo, tolerancia hack y vista previa con carátula/estados.
  Importa `.7z` convirtiéndolo a ZIP de set. Sin ROMs/BIOS incluidos.
- **Controles**: presets pelea/twin-stick/trackball/spinner/analógico,
  autofire por botón, vibración al meter moneda, P1/P2 táctil, BURST 4x
  mantenido, macros/combos grabables y mapeo de mando físico.
- **Pantalla**: orientación bloqueable por juego, aspecto original/4:3/
  estirar/entero, Scale2x y scanlines verticales.
- **Clips**: MP4 10/30/60 s con audio AAC si el teléfono lo permite (si no,
  video y aviso), GIF 5 s, captura con marco/filtro y compartir.
- **Cheats/DIP**: buscar, favoritos, recordar activados y aviso honesto por núcleo.
- **Multijugador**: espectador, chat rápido, delay de entrada, diagnóstico
  de red WiFi/VPN/CGNAT y puertos.
- **Rendimiento y respaldo**: perfil por juego con aviso FPS bajo; respaldo
  completo/incremental, verificar ZIP, restaurar un juego y WebDAV incremental.
- Doble atrás para salir. Misma firma que v1.5.1: instala encima.

## v1.5.1

- **↺ Reiniciar juego visible**: arriba del menú en juego (☰), justo tras
  Guardar/Cargar estado — antes estaba enterrado como «🔄 Reiniciar» y
  reiniciaba sin preguntar. Ahora pide confirmación: se conservan los
  estados guardados, los hiscores y la NVRAM/configuración de la placa;
  se pierde el progreso actual no guardado y el rewind. Reinicia el
  núcleo sin salir de la partida y suelta todas las entradas.
- **Multijugador**: solo el anfitrión puede reiniciar (al hacerlo, todos
  se resincronizan con el juego reiniciado); el invitado ve el aviso y
  puede resincronizar, sin desincronizar la sala.
- Conserva todo lo de v1.5.0.

## v1.5.0

- **↻ Autoguardado y Continuar**: al salir o pausar guarda el estado solo y
  al abrir el juego continúa donde lo dejaste; en la barra lateral,
  «↻ Continuar: <juego>». Se apaga en el menú del juego; no se usa en
  multijugador.
- **🎮 Perfiles de controles por juego**: global o solo para ese juego
  (menú del juego y mantén pulsado en biblioteca); al activarlo parte de
  tus posiciones globales.
- **🧩 BIOS y sets que faltan** (barra lateral): qué BIOS/padre y ZIP de
  CHD faltan y para qué juegos, samples/artwork importados o no, y tocar
  una línea importa ahí mismo. Sin ROMs/BIOS incluidos ni descargados.
- **🧠 FBNeo incluido de verdad** en arm64-v8a y armeabi-v7a (núcleo
  libretro oficial, licencia no comercial en el APK); se elige por juego
  en ☰ → Núcleo. En x86/x86_64 no entra por tamaño y se usa MAME, sin
  ofrecerlo. Las librerías van comprimidas en el APK y se extraen al
  instalar, así el APK baja de tamaño pese a traer dos núcleos.
- **📺 Filtros nuevos**: curvatura CRT (pantalla curva), fósforo verde
  monocromo y neón (color vivo + brillo), además de CRT/LCD/scanlines/
  píxel perfecto. **Marcos**: neón doble y carbono con tornillos, además
  de neón/madera/carbono y artwork importado.
- **🏅 RA local**: progreso por juego estilo RetroAchievements pero local
  y no oficial (sin cuenta ni servidor), con barra, hitos y compartir
  como texto. Barra lateral y menú de cada juego.
- **👥 Salas con nombre y contraseña**: al crear sala puedes ponerle
  nombre (visible al buscar cercanas) y contraseña 🔒; quien entra la
  escribe. La contraseña viaja como hash, nunca en claro, y no va en la
  invitación. Protocolo 3: todos con la misma versión.
- **Pulido**: arranque y biblioteca fluidos (escaneo en segundo plano y
  cachés), todos los blancos táctiles ≥48dp, insets en barra lateral,
  diálogos propios, versión mostrada siempre al día y sin opciones
  muertas. Tests JVM de lógica/respaldos/salas en CI y archivos grandes
  divididos (SyncRespaldo, Seguro, Respaldo) sin cambiar comportamiento.
- Conserva v1.4.1 (Android 7) y v1.4.0 (multijugador 2-4P).

## v1.3.1

- **Diseño compacto premium**: la biblioteca va arriba (barra superior
  pequeña solo con ☰ y título, buscador a todo el ancho) y **todo el
  menú** —importar ROMs/ZIP, carpeta, Todos/Favoritos, sync, multi WiFi,
  torneos, hiscores, logros, cabina, ajustes, créditos— vive en una
  **barra lateral deslizable** (☰ o deslizar desde el borde izquierdo).
  Al abrirse **empuja y encoge la biblioteca sin tapar las portadas**;
  se cierra con ✕, ☰, deslizando a la izquierda, con atrás o al elegir
  una opción.
- Botones pequeños y neutros, **sin cuadros naranjas**: superficies
  oscuras con borde fino y el naranja solo como acento en texto.
  Tarjetas de juego compactas con ▶ Jugar pequeño; carátulas generadas
  oscuras. Menús del juego también compactos y neutros.
- **El ROM/ZIP importado se ve tras importar**: la importación corre en
  segundo plano, se limpia búsqueda/filtro, el archivo queda resaltado
  «✓ recién importado» y la lista se desplaza hasta él (también al
  escanear carpeta y con BIOS/padre). Aviso de BIOS faltante intacto.
- Conserva todas las funciones de v1.3.

## v1.3

- **Aviso de BIOS faltante**: si un juego necesita `neogeo.zip` (Metal Slug,
  KOF, Samurai Shodown…), `pgm.zip` u otro set padre y no está importado, la
  app avisa antes de jugar y ofrece importarlo. La BIOS no se incluye ni se
  descarga. Los sets BIOS se marcan 🧩 en la biblioteca.
- **Verificar ROMset** (mantén pulsado un juego): integridad ZIP/CRC real,
  archivos y tamaño, BIOS/padre conocido faltante. No es la auditoría
  completa de MAME.
- **CHD**: importa `.chd` junto al ZIP del juego (se marca 💿; no se abre solo).
- **Samples/artwork**: importa ZIP con `sample`/`artwork` en el nombre; van a
  `system/samples` y `system/artwork` y se copian donde el núcleo los busca.
  El artwork PNG/ZIP se puede usar como overlay/bezel.
- **Lightgun** (toca la pantalla: mira + disparo), **volante** (arrastra o
  inclina; A/B pedales), **Tate** 90°/270° y **overlays** neón/madera/carbono/
  artwork, guardados por juego en ☰.
- **DIP switches y servicio**: dificultad/vidas/monedas por juego como
  opciones del núcleo (MAME 2003-Plus no expone todos los DIP de cada placa)
  y botón de servicio/test.
- **4 jugadores local** con mandos Bluetooth/USB (P1-P4; táctil = P1).
- **MP4**: graba 10 s H.264 sin audio en videos de la app.
- **Logros locales** y **sync ampliado** (samples/artwork/cheat, hiscores,
  torneos, logros, DIP, modos, núcleo, favoritos y cheats en el respaldo).
- **Multijugador WiFi/VPN 2-4P (v1.4.0)**: salas cercanas sin teclear código,
  invitación compartible/copiable, el anfitrión reparte P2-P4 y reenvía las
  entradas de cada invitado a los demás, lista de jugadores con ping en la
  píldora y en ☰ → Jugadores y conexión, reconexión automática conservando
  el puesto y resync al volver. Rollback propio: entradas con frame,
  predicción y re-simulación local (no es GGPO ni hay servidor central).
  Misma WiFi o misma VPN; internet directo exige UDP 47777 + TCP 47779
  reenviados y CGNAT puede bloquearlo. Mismo ZIP y misma versión en todos.
- **FBNeo** incluido en arm64/ARM como segundo núcleo por juego (v1.5.0);
  en x86/x86_64 se usa MAME. Licencia FBNeo no comercial.

## v1.2.1

- Pulido: biblioteca con reciclado de filas y caché de carátulas (scroll más
  fluido), búsqueda con debounce sin re-escanear disco, conteo de estados
  cacheado y refresco al volver de un juego sin perder el scroll.
- Todos los controles táctiles ≥48dp (COIN/START, L/R, ☰ y rewind incluidos,
  también al encogerlos en el editor), textos completos en botones y menús.
- Insets de notch/barra de navegación en biblioteca y juego; rotación
  recoloca los controles en la zona segura. Degradado de cabina cacheado.

## v1.2

- **Multijugador WiFi 2 jugadores** (misma red, sin servidor): crear sala con
  código de 6 dígitos o unirse por IP. Ambos necesitan el mismo ZIP y la misma
  versión; anfitrión = P1, invitado = P2. Entradas por UDP (~30/s) y foto de
  estado del anfitrión por TCP al entrar, cada 20 s y al pedir resync. No es
  rollback tipo GGPO: si se separan, verás un salto al resincronizar.
- **Carátulas online solo al pedirlas** (libretro-thumbnails MAME, por juego o
  faltantes); nada se descarga solo. Si el set no aparece, título exacto o manual.
- **Hiscores locales**: tabla por juego (registrar/borrar/exportar CSV), importar
  y exportar el hiscore del núcleo (.hi/.nv); entran en el respaldo ZIP/WebDAV.
- **Torneos locales**: bracket de eliminación simple (2-16, byes), puntajes por
  partido, tabla de posiciones, exportar resultado.
- **Skins de cabina** (6) y **shaders** CRT / LCD / scanlines / píxel perfecto,
  con marquesina y marco neón. Menús propios, sin diálogos de Android.

## Compilar

`./build.sh` con JDK 17, SDK 35 y NDK r26 (`FBNEO=1` descarga FBNeo de
libretro; `REUSE_LIBS=1` reutiliza libmame/liborange ya compiladas),
o GitHub Actions
(`.github/workflows/build.yml`): compila, firma con los secretos
`ORANGE_KEYSTORE_BASE64` / `ORANGE_KEYSTORE_PASSWORD` y publica el APK
en GitHub Releases al etiquetar `v*`.

Sin juegos, ROMs ni BIOS incluidos. Licencias en `docs/LICENCIAS.md`.
