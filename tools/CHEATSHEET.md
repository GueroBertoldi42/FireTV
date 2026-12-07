# Fire TV Stick 4K Max (2.ª gen) — Resumen de comandos

Fire OS 8.1.8.6 · IP `192.168.68.110` · carpeta `~/TV OS/tools`

## Control desde el Mac
| Qué | Comando |
|---|---|
| Conectar | `./ft connect` |
| Monitor en vivo (comandos + logcat) | `./ft monitor` |
| Teclas del control | `./ft key home down down ok back` |
| Captura de pantalla | `./ft shot` → `logs/screen.png` |
| Textos en pantalla | `./ft ui` |
| YouTube | `./ft youtube "nombre del video"` o `./ft youtube <URL/ID>` |
| Abrir app | `./ft app com.netflix.ninja` · lista: `./ft apps` |
| Respaldo nuevo | `./ft backup` |

Teclas: `home back up down left right ok menu play pause playpause next prev rew ff volup voldown mute settings search`

## En el control remoto
- **Home**: abre **Inicio** (tu pantalla nueva). Mantener **OK** sobre una app = moverla; ☰ también activa mover; **Atrás** sube.
- Si algo falla: en Home on Fire (mantén ☰ en el inicio de Amazon) cambia el destino de vuelta a LTvLauncher.
- **Mantener Home**: inicio original de Amazon. Volver con **Atrás**.
- **Mantener Menú (☰)**: configuración de Home on Fire.
- **Engranaje**: Configuración del Fire TV.

## Qué se cambió (todo reversible)
- 11 apps de anuncios, rastreo y demos **desactivadas** (no desinstaladas).
- Privacidad: datos de uso del dispositivo, datos de uso de apps y anuncios por intereses **desactivados**.
- DNS privado: `dns.adguard-dns.com`. Animaciones: 0.5.
- Instalados desde GitHub: **LTvLauncher** (`com.leanbitlab.ltvL`) y **Home on Fire** (`io.github.toolicious.homeonfire`, servicio de accesibilidad).
- **Inicio** (`app.firetv.home`): app propia (repo FireTV), con permiso de uso: `adb shell appops set app.firetv.home GET_USAGE_STATS allow`. Home on Fire apunta a ella.
  - Volver a LTv sin desinstalar: en Home on Fire elige LTvLauncher.
  - Quitarla: `adb shell pm uninstall app.firetv.home` (y en Home on Fire elige LTvLauncher).
  - Ciudad del clima: ☰ → Ciudad del clima (o por ADB: `adb shell am start -n app.firetv.home/.MainActivity --es city "Ciudad"`)
  - ☰ en el control: opciones (mover/ocultar apps, ciudad, modo noche 23–6 h, al despertar, salvapantallas, créditos).
  - Continúa viendo con título: `adb shell cmd notification allow_listener app.firetv.home/app.firetv.home.MediaListener`
    (solo lee lo que se reproduce: título, portada, minuto). Quitarlo: `disallow_listener` con lo mismo.
  - Al despertar: Fire OS manda al inicio; Inicio regresa a la app que estaba abierta. Apagarlo: ☰ → Al despertar la tele.
    El salvapantallas de Amazon (animados y sus ajustes) se queda igual: ☰ → Salvapantallas.
  - Calendario de iCloud: se conecta desde la tarjeta Calendario (QR → iPhone). La contraseña de app se guarda cifrada solo en la tele.
    Desconectar: Calendario → Desconectar. Para revocarla del todo: en el iPhone, Contraseñas específicas de app → borrar “Fire TV”.

## Deshacer
- Todo de una vez: `./undo-all.sh`
- Por partes, en `backup/firetv/20261206-080521/`:
  - `packages-undo.sh`: `adb shell pm enable <paquete>`
  - `settings-undo.sh`: animaciones, DNS y privacidad
  - `launcher-undo.sh`: accesibilidad y desinstalación de LTv, Home on Fire e Inicio
- Quitar solo el DNS: `adb shell settings put global private_dns_mode off`
- Apagar solo la redirección del Home: mantener ☰, apagar "Replace Home button".

## Ajustes, instalar y desinstalar (1.2.1)
- Inicio solo puede abrir Red, Aplicaciones, Controles y Mi Fire TV. Pantalla y sonidos, Preferencias, Accesibilidad y Mi cuenta piden un permiso que solo tienen las apps de Amazon (com.amazon.tv.permission.LAUNCHER_SETTINGS).
- Para todos los ajustes: presiona ⌂ dos veces (o mantenlo) → inicio de Amazon → ⚙. Luego ⌂ una vez y vuelves a Inicio.
- ☰ sobre una app → Desinstalar (abre el diálogo del sistema, tú confirmas). ☰ → Instalar apps abre el Appstore; las apps nuevas aparecen solas en Todas las apps.

## Para ver (watchlist, 1.2.2)
- Webapp: https://guerobertoldi42.github.io/FireTV/watchlist/ · backend Supabase (proyecto uzcjqqtgrdbvudxxssxp), guía en FireTV/watchlist/README.md.
- Fila "Para ver" en Inicio, debajo de favoritas; OK abre la app de la plataforma.
- Token de la tele: adb shell am broadcast -n app.firetv.home/.CalImportReceiver -a app.firetv.home.CAL_IMPORT --es wl_token <token>
- Quitarlo: ... --ez wl_clear true   (y borrar la fila en tv_tokens para revocarlo)
