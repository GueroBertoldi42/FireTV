# FireTV · Inicio

Pantalla de inicio minimalista para Fire TV, inspirada en Apple TV. El fondo cambia según la hora (amanecer y atardecer reales) y el clima.

- `docs/`: el diseño (`index.html`) y las fotos. Se publica en GitHub Pages y **la app del Fire TV lo carga desde ahí**, así que cada `git push` actualiza el TV solo (la app recarga cada hora o al reiniciarla).
- `docs/maqueta.html`: la maqueta con simulador de hora y clima.
- `android/`: la app "Inicio" (una WebView que carga Pages y, sin internet, usa la copia incluida). `android/build.sh` la compila sin Gradle.
- `tools/ft`: control del Fire TV por ADB (teclas, capturas, abrir apps, YouTube, monitor). `tools/CHEATSHEET.md` tiene los comandos y cómo deshacer todo.

## Actualizar
Cambia el diseño → `git push`. Solo hace falta recompilar la app si cambias `android/`:
```bash
android/build.sh 1.0.1 && tools/ft sh true && adb install -r android/build/Inicio-1.0.1.apk
```
La llave de firma vive fuera del repo (`../tools/firetv-release.jks` + `.pass`). Respáldala: sin ella no se puede actualizar la app instalada.

## Ciudad del clima
Por defecto se adivina por la zona horaria. Para fijarla:
```bash
adb shell am start -n app.firetv.home/.MainActivity --es city "Monterrey"
```

Fotos: Wikimedia Commons, créditos en pantalla (abajo de "Todas las apps").
