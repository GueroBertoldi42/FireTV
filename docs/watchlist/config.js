// Conexión pública a Supabase. La "anon key" es pública por diseño: lo que protege los datos es
// Row Level Security en la base. Las llaves secretas (TMDB, Anthropic) viven solo en Supabase.
// Mientras url esté vacío, la webapp corre en modo demo (datos de ejemplo guardados en este teléfono).
window.WATCHLIST_CONFIG = {
  url: "",
  anonKey: "",
};
