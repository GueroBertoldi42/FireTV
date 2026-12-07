// Recomendaciones: toma las respuestas del cuestionario + lo que la pareja ya vio y calificó,
// le pide ideas a Claude y las confirma en TMDB (que existan y estén en una plataforma en México).
// Requiere sesión: lee la lista con el JWT del usuario, así que RLS sigue aplicando.
//
// POST { list_id, answers: { kind, who, genres[], mood, length, platforms[], notes } }
// → { picks: [{ ...Title, why }] }
import Anthropic from "npm:@anthropic-ai/sdk";
import { createClient } from "npm:@supabase/supabase-js@2";
import { cors, json, resolve, type Kind, type Title } from "../_shared/tmdb.ts";

const MODEL = "claude-opus-5-5";

const SCHEMA = {
  type: "object",
  additionalProperties: false,
  required: ["picks"],
  properties: {
    picks: {
      type: "array",
      items: {
        type: "object",
        additionalProperties: false,
        required: ["title", "original_title", "year", "kind", "why"],
        properties: {
          title: { type: "string", description: "Título como se conoce en México" },
          original_title: { type: "string" },
          year: { type: "integer" },
          kind: { type: "string", enum: ["movie", "tv"] },
          why: { type: "string", description: "Una o dos frases, en español, de por qué les va a gustar a ellos" },
        },
      },
    },
  },
};

const SYSTEM = `Eres quien recomienda qué ver a una pareja en México (Gueri y Ana Pao) que comparte una lista.
Recomiendas películas y series reales que hoy se pueden ver por streaming en México (Netflix, Disney+, Prime Video, Max, Apple TV+, Paramount+, ViX, Mubi, etc.).
Usa su historial: las estrellas de cada uno dicen qué les gusta y qué no; si sus calificaciones difieren, busca algo que funcione para quien lo va a ver.
Nunca recomiendes algo que ya está en su lista. Prefiere variedad (no todo del mismo director ni de la misma saga) y mezcla títulos conocidos con joyas menos obvias.
Da 10 opciones ordenadas de mejor a peor ajuste. "why" es para ellos: concreto, sin spoilers, mencionando algo de su historial cuando ayude.`;

// Proyectos nuevos traen "sb_publishable_…" en SUPABASE_PUBLISHABLE_KEYS; los anteriores, SUPABASE_ANON_KEY.
function publicKey() {
  const anon = Deno.env.get("SUPABASE_ANON_KEY");
  if (anon) return anon;
  const k = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
  return (k.default ?? Object.values(k)[0]) as string;
}

type Answers = {
  kind?: "movie" | "tv" | "any";
  who?: "solo" | "pareja" | "amigos";
  genres?: string[];
  mood?: string;
  length?: string;
  platforms?: string[];
  notes?: string;
};

function describe(a: Answers) {
  const k = a.kind === "movie" ? "una película" : a.kind === "tv" ? "una serie" : "película o serie";
  const lines = [
    `Buscan: ${k}.`,
    a.who ? `La van a ver: ${a.who === "solo" ? "uno solo" : a.who === "pareja" ? "los dos juntos" : "con amigos"}.` : "",
    a.genres?.length ? `Géneros: ${a.genres.join(", ")}.` : "",
    a.mood ? `Mood: ${a.mood}.` : "",
    a.length ? `Duración: ${a.length}.` : "",
    a.platforms?.length ? `Solo en estas plataformas: ${a.platforms.join(", ")}.` : "",
    a.notes ? `Además: ${a.notes}` : "",
  ];
  return lines.filter(Boolean).join("\n");
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  try {
    const { list_id, answers = {} } = (await req.json()) as { list_id?: string; answers?: Answers };
    if (!list_id) return json({ error: "Falta list_id" }, 400);

    // Cliente con el JWT del usuario: solo ve lo que RLS le permite.
    const db = createClient(Deno.env.get("SUPABASE_URL")!, publicKey(), {
      global: { headers: { Authorization: req.headers.get("Authorization") ?? "" } },
    });
    const [{ data: items, error }, { data: people }] = await Promise.all([
      db.from("items").select("id, tmdb_id, kind, title, year, genres, status, ratings(user_id, stars, note)").eq("list_id", list_id),
      db.from("profiles").select("id, name"),
    ]);
    if (error) return json({ error: error.message }, 403);
    const name = new Map((people ?? []).map((p: any) => [p.id, p.name || "alguien"]));

    const rated = (items ?? []).filter((i: any) => i.status === "watched" || i.ratings?.length);
    const pending = (items ?? []).filter((i: any) => i.status !== "watched");
    const history = rated.length
      ? rated.map((i: any) => {
          const r = (i.ratings ?? []).map((x: any) => `${name.get(x.user_id)} ${x.stars}★${x.note ? ` ("${x.note}")` : ""}`).join(", ");
          return `- ${i.title} (${i.year ?? "?"}, ${i.kind === "tv" ? "serie" : "película"}; ${(i.genres ?? []).join(", ")}): ${r || "vista, sin calificar"}`;
        }).join("\n")
      : "(todavía no han calificado nada)";
    const already = (items ?? []).map((i: any) => `${i.title} (${i.year ?? "?"})`).join("; ") || "(lista vacía)";

    const user = `${describe(answers)}

Lo que ya vieron y cómo lo calificaron (1 a 5 estrellas):
${history}

Ya está en su lista (no lo repitas): ${already}
${pending.length ? `Pendientes por ver: ${pending.length}.` : ""}`;

    const client = new Anthropic(); // ANTHROPIC_API_KEY viene de los secretos de Supabase
    const msg = await client.beta.messages.create({
      model: MODEL,
      max_tokens: 16000,
      betas: ["server-side-fallback-2026-07-01"],
      fallbacks: "default",
      output_config: { effort: "medium", format: { type: "json_schema", schema: SCHEMA } },
      system: SYSTEM,
      messages: [{ role: "user", content: user }],
    } as any);

    if (msg.stop_reason === "refusal") return json({ error: "Claude no pudo recomendar con esas respuestas. Prueba cambiando algo." }, 422);
    if (msg.stop_reason === "max_tokens") return json({ error: "La respuesta salió incompleta, intenta de nuevo." }, 502);
    const text = msg.content.find((b: any) => b.type === "text") as { text: string } | undefined;
    if (!text) return json({ error: "Respuesta vacía" }, 502);
    const ideas: { title: string; original_title: string; year: number; kind: Kind; why: string }[] = JSON.parse(text.text).picks ?? [];

    // Confirmar en TMDB, quitar lo que ya tienen y lo que no está en streaming en México.
    const have = new Set((items ?? []).map((i: any) => `${i.kind}:${i.tmdb_id}`));
    const wanted = (answers.platforms ?? []).map((p) => p.toLowerCase());
    const found = await Promise.all(ideas.map(async (idea) => {
      try {
        const t = (await resolve(idea.original_title || idea.title, idea.kind, idea.year)) ??
          (idea.original_title !== idea.title ? await resolve(idea.title, idea.kind, idea.year) : null);
        return t ? { ...t, why: idea.why } : null;
      } catch { return null; }
    }));
    const seen = new Set<string>();
    const picks = (found.filter(Boolean) as (Title & { why: string })[]).filter((t) => {
      const key = `${t.kind}:${t.tmdb_id}`;
      if (have.has(key) || seen.has(key)) return false;
      seen.add(key);
      if (!t.providers.flatrate.length) return false;
      if (wanted.length && !t.providers.flatrate.some((p) => wanted.some((w) => p.name.toLowerCase().includes(w)))) return false;
      return true;
    }).slice(0, 6);

    return json({ picks });
  } catch (e) {
    if (e instanceof Anthropic.RateLimitError) return json({ error: "Demasiadas peticiones, espera un momento." }, 429);
    if (e instanceof Anthropic.AuthenticationError) return json({ error: "La llave de Anthropic no es válida." }, 500);
    if (e instanceof Anthropic.APIError) return json({ error: `Claude: ${e.message}` }, 502);
    return json({ error: e instanceof Error ? e.message : "Error" }, 500);
  }
});
