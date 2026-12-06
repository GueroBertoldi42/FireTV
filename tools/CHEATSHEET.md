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
- **Home**: abre LTvLauncher (tu inicio sin anuncios).
- **Mantener Home**: inicio original de Amazon. Volver con **Atrás**.
- **Mantener Menú (☰)**: configuración de Home on Fire.
- **Engranaje**: Configuración del Fire TV.

## Qué se cambió (todo reversible)
- 11 apps de anuncios, rastreo y demos **desactivadas** (no desinstaladas).
- Privacidad: datos de uso del dispositivo, datos de uso de apps y anuncios por intereses **desactivados**.
- DNS privado: `dns.adguard-dns.com`. Animaciones: 0.5.
- Instalados desde GitHub: **LTvLauncher** (`com.leanbitlab.ltvL`) y **Home on Fire** (`io.github.toolicious.homeonfire`, servicio de accesibilidad).

## Deshacer
- Todo de una vez: `./undo-all.sh`
- Por partes, en `backup/firetv/20261206-080521/`:
  - `packages-undo.sh`: `adb shell pm enable <paquete>`
  - `settings-undo.sh`: animaciones, DNS y privacidad
  - `launcher-undo.sh`: accesibilidad y desinstalación de las 2 apps
- Quitar solo el DNS: `adb shell settings put global private_dns_mode off`
- Apagar solo la redirección del Home: mantener ☰, apagar "Replace Home button".
