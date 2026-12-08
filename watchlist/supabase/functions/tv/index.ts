// Solo lectura para la tele: con el token de la tele (header x-tv-token) devuelve lo que está "por ver".
// Se despliega sin verificación de JWT: el token de la tele es la única llave y solo permite leer una lista.
import { createClient } from "npm:@supabase/supabase-js@2";
import { cors, json } from "../_shared/tmdb.ts";

// plataforma (id de TMDB) → app del Fire TV
const APPS: Record<number, string> = {
  8: "com.netflix.ninja",
  337: "com.disney.disneyplus",
  119: "com.amazon.firebat",
  9: "com.amazon.firebat",
  1899: "com.hbo.hbonow",
  384: "com.hbo.hbonow",
  350: "com.apple.atve.amazon.appletv",
  531: "com.cbs.ca",
  457: "com.univision.prendetv",
};

// Proyectos nuevos traen llaves "sb_secret_…" en SUPABASE_SECRET_KEYS; los anteriores, SUPABASE_SERVICE_ROLE_KEY.
function serviceKey() {
  try { const k = JSON.parse(Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}"); const v = k.default ?? Object.values(k)[0]; if (v) return v as string; } catch { /* sigue */ }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
}

// Viendo primero, luego temporadas nuevas, luego lo demás (cada grupo, lo más reciente primero).
const rank = (i: any) => (i.status === "watching" ? 0 : i.new_season ? 1 : 2);

async function sha256(t: string) {
  const d = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(t));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  const token = req.headers.get("x-tv-token") ?? "";
  if (token.length < 32) return json({ error: "Falta el token de la tele" }, 401);
  const db = createClient(Deno.env.get("SUPABASE_URL")!, serviceKey());
  const { data: tok, error: e1 } = await db.from("tv_tokens").select("list_id").eq("token_hash", await sha256(token)).maybeSingle();
  if (e1) return json({ error: "Base: " + e1.message }, 500);
  if (!tok) return json({ error: "Token no válido" }, 401);
  const { data: list } = await db.from("lists").select("name").eq("id", tok.list_id).single();
  const { data: items, error } = await db.from("items")
    .select("id, tmdb_id, kind, title, year, poster, genres, providers, status, new_season, added_at")
    .eq("list_id", tok.list_id).in("status", ["watching", "to_watch"])
    .order("status", { ascending: false }).order("added_at", { ascending: false }).limit(30);
  if (error) return json({ error: error.message }, 500);
  return json({
    list: list?.name ?? "Para ver",
    items: (items ?? []).sort((a: any, b: any) => rank(a) - rank(b)).map((i: any) => {
      const p = (i.providers?.flatrate ?? []).find((x: any) => APPS[x.id]);
      return { ...i, app: p ? APPS[p.id] : null, platform: p?.name ?? i.providers?.flatrate?.[0]?.name ?? null };
    }),
  });
});
