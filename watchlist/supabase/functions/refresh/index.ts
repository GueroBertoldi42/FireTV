// Mantenimiento diario del watchlist (y al abrir la webapp):
//  - Actualiza título (en inglés), póster y plataformas en México desde TMDB.
//  - Series vistas: si ya empezó una temporada nueva, la regresa a "Por ver" con el aviso new_season.
// Dos formas de llamarla:
//  - El job diario (pg_cron) manda x-cron-secret → revisa todas las listas.
//  - La webapp manda la sesión del usuario → revisa solo las listas donde es miembro.
// Se despliega sin verificación de JWT de Supabase; la función valida cada caso.
import { createClient } from "npm:@supabase/supabase-js@2";
import { cors, details, json } from "../_shared/tmdb.ts";

function serviceKey() {
  try { const k = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}"); const v = k.default ?? Object.values(k)[0]; if (v) return v as string; } catch { /* sigue */ }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  const db = createClient(Deno.env.get("SUPABASE_URL")!, serviceKey());
  try {
    // ¿Quién llama?
    let lists: string[] | null = null; // null = todas
    const secret = req.headers.get("x-cron-secret");
    if (secret) {
      const { data: ok } = await db.rpc("cron_secret_ok", { s: secret });
      if (!ok) return json({ error: "Secreto no válido" }, 401);
    } else {
      const jwt = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
      const { data: u } = await db.auth.getUser(jwt);
      if (!u?.user) return json({ error: "Inicia sesión" }, 401);
      const { data: m } = await db.from("list_members").select("list_id").eq("user_id", u.user.id);
      lists = (m ?? []).map((x: any) => x.list_id);
      if (!lists.length) return json({ updated: 0, moved: [] });
    }

    let q = db.from("items").select("id, tmdb_id, kind, title, poster, genres, providers, upcoming, status, seen_seasons, new_season");
    if (lists) q = q.in("list_id", lists);
    const { data: items, error } = await q;
    if (error) return json({ error: error.message }, 500);

    let updated = 0;
    const moved: string[] = [];
    // De 5 en 5 para no saturar TMDB.
    for (let i = 0; i < (items ?? []).length; i += 5) {
      await Promise.all(items!.slice(i, i + 5).map(async (it: any) => {
        try {
          const d = await details(it.kind, it.tmdb_id);
          const patch: Record<string, unknown> = {};
          if (d.title && d.title !== it.title) patch.title = d.title;
          if (d.poster && d.poster !== it.poster) patch.poster = d.poster;
          if (JSON.stringify(d.providers) !== JSON.stringify(it.providers)) patch.providers = d.providers;
          if (JSON.stringify(d.genres) !== JSON.stringify(it.genres)) patch.genres = d.genres;
          if (JSON.stringify(d.upcoming) !== JSON.stringify(it.upcoming ?? null)) patch.upcoming = d.upcoming;

          const aired = d.aired_seasons ?? 0;
          if (it.kind === "tv" && aired > 0) {
            if (it.status === "watched") {
              if (it.seen_seasons == null) patch.seen_seasons = aired;          // primera revisión: lo visto es lo que ya salió
              else if (aired > it.seen_seasons) {                                 // salió temporada nueva
                patch.status = "to_watch";
                patch.new_season = aired;
                patch.seen_seasons = aired;
                patch.watched_at = null;
                moved.push(`${d.title} T${aired}`);
              }
            }
          }
          if (Object.keys(patch).length) {
            const { error: e } = await db.from("items").update(patch).eq("id", it.id);
            if (!e) updated++;
          }
        } catch { /* un título que falle no detiene a los demás */ }
      }));
    }
    return json({ checked: items?.length ?? 0, updated, moved });
  } catch (e) {
    return json({ error: e instanceof Error ? e.message : "Error" }, 500);
  }
});
