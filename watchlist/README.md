# Para ver · watchlist compartido

Webapp para iPhone (`docs/watchlist/`, publicada en https://guerobertoldi42.github.io/FireTV/watchlist/) y backend en Supabase.

- **Base de datos:** Supabase Postgres con Row Level Security. Solo los miembros de una lista la ven y la editan.
- **Inicio de sesión:** código de 6 dígitos por correo. Sin contraseñas.
- **Catálogo y "dónde verlo" en México:** TMDB, a través de la función `tmdb`.
- **Recomendaciones:** Claude (`claude-opus-5-5`), a través de la función `recommend`.
  - Lee lo que ya vieron y cómo lo calificaron cada uno, y confirma en TMDB que cada sugerencia exista y esté en streaming en México.
  - Tiene activado el *fallback* del lado del servidor (`fallbacks: "default"`): si Claude declina una petición, Anthropic la reintenta con otro modelo en la misma llamada.
- **La tele:** solo lee, con un token propio, a través de la función `tv`.

Sin `config.js` configurado, la webapp corre en **modo demo**, con datos de ejemplo guardados en el teléfono.

## Lo que haces tú (cuentas y llaves)

1. **Supabase.** Crea una cuenta y un proyecto nuevo en https://supabase.com (plan gratis, región East US o la más cercana).
2. **Plantilla del correo.** En Authentication → Email Templates → *Magic Link*, deja el cuerpo así para que llegue el código en vez de un link (los links no funcionan bien con apps instaladas en el iPhone):
   `Tu código para Para ver: {{ .Token }}`
3. **URL del sitio.** En Authentication → URL Configuration, pon como Site URL `https://guerobertoldi42.github.io/FireTV/watchlist/`.
4. **TMDB.** Crea una cuenta en https://www.themoviedb.org → Ajustes → API, y copia el **API Read Access Token**.
5. **Anthropic.** Entra a https://console.anthropic.com → API Keys y crea una llave. Ponle un límite de gasto mensual; cada recomendación cuesta unos centavos.

## Lo que hace el script (en tu Mac)

Primero guarda las llaves en el Llavero de macOS. Las escribes tú y nunca se muestran ni se guardan en archivos:

```bash
"/Users/guero/TV OS/FireTV/watchlist/setup.sh" keys
```

Después despliega. Si no tienes la CLI de Supabase, el script la descarga sola con `npx` (la oficial de npm):

```bash
"/Users/guero/TV OS/FireTV/watchlist/setup.sh" deploy
```

- `deploy` abre el navegador para que inicies sesión en Supabase y te pide la contraseña de la base; ambas cosas las haces tú.
- Luego sube las tablas, los secretos y las tres funciones.
- Al final, copia la **Project URL** y la **anon public key** (Settings → API) en `docs/watchlist/config.js`. Son públicas por diseño.

## Usarla

1. En el iPhone, abre el link en Safari, entra con tu correo y crea la lista "Gueri y Ana Pao".
2. Ve a Ajustes → *Invitar a alguien*. Ana Pao entra con su correo y escribe el código.
3. En Safari, toca compartir → *Agregar a inicio*. Se abre como app.
4. Ve a Ajustes → *Conectar con la tele* para generar el token. Se lo pasas a Claude y lo instala en Inicio por adb.

## Deshacer

- `setup.sh undo` borra las llaves del Llavero.
- El proyecto de Supabase se borra desde su web (Settings → General → Delete project).
- Si vacías `config.js`, la webapp vuelve al modo demo.
- Para revocar la tele, borra su fila en la tabla `tv_tokens`.
