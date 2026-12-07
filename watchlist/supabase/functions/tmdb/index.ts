// Búsqueda y fichas de TMDB para la webapp. Requiere sesión (Supabase verifica el JWT).
// POST {action:"search", q}  ·  POST {action:"details", kind, id}
import { cors, details, json, search } from "../_shared/tmdb.ts";

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  try {
    const b = await req.json();
    if (b.action === "search") {
      const q = String(b.q ?? "").trim();
      return json({ results: q.length < 2 ? [] : await search(q) });
    }
    if (b.action === "details" && (b.kind === "movie" || b.kind === "tv") && Number(b.id) > 0) {
      return json(await details(b.kind, Number(b.id)));
    }
    return json({ error: "Petición no válida" }, 400);
  } catch (e) {
    return json({ error: e instanceof Error ? e.message : "Error" }, 500);
  }
});
