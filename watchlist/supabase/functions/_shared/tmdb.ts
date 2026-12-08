// TMDB (themoviedb.org): búsqueda, ficha y "dónde verlo en México".
// La llave vive como secreto de Supabase (TMDB_TOKEN = "API Read Access Token"), nunca en el teléfono.

const API = "https://api.themoviedb.org/3";
const IMG = "https://image.tmdb.org/t/p/";
export const REGION = "MX";

export type Kind = "movie" | "tv";
export interface Upcoming { season: number; episode: number | null; date: string | null; new_season: boolean }
export interface Provider { id: number; name: string; logo: string | null; url: string | null }
export interface Title {
  tmdb_id: number;
  kind: Kind;
  title: string;
  original_title: string;
  year: number | null;
  poster: string | null;
  backdrop: string | null;
  genres: string[];
  overview: string;
  runtime: number | null;      // minutos (película) o duración típica de episodio (serie)
  seasons: number | null;
  aired_seasons: number | null; // última temporada que ya empezó a transmitirse (sin contar especiales)
  upcoming: Upcoming | null;    // lo próximo que viene: temporada nueva o siguiente episodio
  vote: number | null;
  providers: { link: string | null; flatrate: Provider[] };
}

async function tmdb(path: string, params: Record<string, string> = {}) {
  const token = Deno.env.get("TMDB_TOKEN");
  if (!token) throw new Error("Falta el secreto TMDB_TOKEN");
  const url = new URL(API + path);
  url.searchParams.set("language", "es-MX");
  for (const [k, v] of Object.entries(params)) url.searchParams.set(k, v);
  const r = await fetch(url, { headers: { Authorization: `Bearer ${token}`, accept: "application/json" } });
  if (!r.ok) throw new Error(`TMDB ${r.status}`);
  return await r.json();
}

// Página de búsqueda de cada plataforma (en iPhone abre la app si está instalada).
const SEARCH: Record<number, (q: string) => string> = {
  8: (q) => `https://www.netflix.com/search?q=${q}`,
  337: (q) => `https://www.disneyplus.com/search?q=${q}`,
  119: (q) => `https://www.primevideo.com/search/ref=atv_nb_sug?phrase=${q}`,
  9: (q) => `https://www.primevideo.com/search/ref=atv_nb_sug?phrase=${q}`,
  1899: (q) => `https://play.max.com/search?q=${q}`,
  384: (q) => `https://play.max.com/search?q=${q}`,
  350: (q) => `https://tv.apple.com/search?term=${q}`,
  531: (q) => `https://www.paramountplus.com/search/?q=${q}`,
};

// id "oficial" de cada plataforma por nombre (para links de búsqueda y la app de la tele)
const CANON: Record<string, number> = {
  "netflix": 8, "disney plus": 337, "disney+": 337, "amazon prime video": 119, "prime video": 119,
  "max": 1899, "hbo max": 1899, "apple tv": 350, "apple tv+": 350, "paramount plus": 531, "paramount+": 531,
};

// Nombres cortos para mostrar
const SHORT: Record<string, string> = {
  "disney plus": "Disney+", "amazon prime video": "Prime Video", "paramount plus": "Paramount+",
  "apple tv plus": "Apple TV+", "hbo max": "HBO Max", "mubi amazon channel": "Mubi",
};

// "Netflix Standard with Ads", "Prime Video with Ads", "Apple TV Amazon Channel"… son la misma plataforma.
export function baseName(n: string) {
  return n.replace(/\s+(standard|basic|premium)?\s*with ads$/i, "").replace(/\s+amazon channel$/i, "").trim();
}

function providers(wp: any, title: string) {
  const mx = wp?.results?.[REGION];
  const q = encodeURIComponent(title);
  const raw: any[] = mx?.flatrate ?? [];
  // Una por plataforma: la versión "pura" si está; si solo hay la variante, se queda con el nombre base.
  const byBase = new Map<string, any>();
  for (const p of raw) {
    const b = baseName(p.provider_name);
    const prev = byBase.get(b);
    if (!prev || (prev.provider_name !== b && p.provider_name === b)) byBase.set(b, p);
  }
  const flatrate: Provider[] = [...byBase.entries()].map(([b, p]) => {
    const id = CANON[b.toLowerCase()] ?? p.provider_id; // así la variante sola también tiene link y app en la tele
    return {
      id,
      name: SHORT[b.toLowerCase()] ?? b,
      logo: p.logo_path ? IMG + "w92" + p.logo_path : null,
      url: SEARCH[id]?.(q) ?? SEARCH[p.provider_id]?.(q) ?? mx?.link ?? null,
    };
  });
  return { link: mx?.link ?? null, flatrate };
}

// Título en inglés: el original si la obra es en inglés; si no, la traducción en-US de TMDB.
function englishTitle(j: any, fallback: string): string {
  if (j.original_language === "en") return j.original_title ?? j.original_name ?? fallback;
  const tr = j.translations?.translations ?? [];
  const en = tr.find((t: any) => t.iso_639_1 === "en" && t.iso_3166_1 === "US") ?? tr.find((t: any) => t.iso_639_1 === "en");
  const t = en?.data?.title || en?.data?.name;
  return t || j.original_title || j.original_name || fallback;
}

// Próximo estreno: el siguiente episodio con fecha, o una temporada futura anunciada en la lista de temporadas.
function upcoming(j: any): Upcoming | null {
  const aired = Math.max(0, j.last_episode_to_air?.season_number ?? 0);
  const ne = j.next_episode_to_air;
  if (ne?.air_date && ne.season_number > 0) {
    return { season: ne.season_number, episode: ne.episode_number ?? null, date: ne.air_date, new_season: ne.season_number > aired };
  }
  const today = new Date().toISOString().slice(0, 10);
  const next = (j.seasons ?? [])
    .filter((x: any) => x.season_number > aired && (!x.air_date || x.air_date >= today))
    .sort((a: any, b: any) => a.season_number - b.season_number)[0];
  if (next && (next.air_date || j.status === "Returning Series" || j.in_production)) {
    return { season: next.season_number, episode: 1, date: next.air_date ?? null, new_season: true };
  }
  return null;
}

function year(d?: string) { return d && d.length >= 4 ? Number(d.slice(0, 4)) : null; }

export async function search(q: string) {
  const j = await tmdb("/search/multi", { query: q, region: REGION, include_adult: "false", language: "en-US" });
  return (j.results ?? [])
    .filter((r: any) => r.media_type === "movie" || r.media_type === "tv")
    .slice(0, 12)
    .map((r: any) => ({
      tmdb_id: r.id,
      kind: r.media_type as Kind,
      title: r.title ?? r.name,
      year: year(r.release_date ?? r.first_air_date),
      poster: r.poster_path ? IMG + "w342" + r.poster_path : null,
      overview: r.overview ?? "",
    }));
}

export async function details(kind: Kind, id: number): Promise<Title> {
  const j = await tmdb(`/${kind}/${id}`, { append_to_response: "watch/providers,translations" });
  const title = englishTitle(j, j.title ?? j.name);
  return {
    tmdb_id: j.id,
    kind,
    title,
    original_title: j.original_title ?? j.original_name ?? title,
    year: year(j.release_date ?? j.first_air_date),
    poster: j.poster_path ? IMG + "w342" + j.poster_path : null,
    backdrop: j.backdrop_path ? IMG + "w780" + j.backdrop_path : null,
    genres: (j.genres ?? []).map((g: any) => g.name),
    overview: j.overview ?? "",
    runtime: kind === "movie" ? j.runtime ?? null : (j.episode_run_time?.[0] ?? null),
    seasons: kind === "tv" ? j.number_of_seasons ?? null : null,
    aired_seasons: kind === "tv" ? Math.max(0, j.last_episode_to_air?.season_number ?? 0) || null : null,
    upcoming: kind === "tv" ? upcoming(j) : null,
    vote: j.vote_average ?? null,
    providers: providers(j["watch/providers"], title),
  };
}

/** Busca un título recomendado por nombre y año; devuelve la ficha completa o null. */
export async function resolve(name: string, kind: Kind, yr: number | null): Promise<Title | null> {
  const params: Record<string, string> = { query: name, include_adult: "false" };
  if (yr) params[kind === "movie" ? "year" : "first_air_date_year"] = String(yr);
  let j = await tmdb(`/search/${kind}`, params);
  if (!j.results?.length && yr) j = await tmdb(`/search/${kind}`, { query: name, include_adult: "false" });
  const hit = j.results?.[0];
  return hit ? await details(kind, hit.id) : null;
}

export const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-tv-token",
  "Access-Control-Allow-Methods": "POST, GET, OPTIONS",
};

export function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
}
