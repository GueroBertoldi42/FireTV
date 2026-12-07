// Conexión pública a Supabase. La "anon key" es pública por diseño: lo que protege los datos es
// Row Level Security en la base. Las llaves secretas (TMDB, Anthropic) viven solo en Supabase.
// Mientras url esté vacío, la webapp corre en modo demo (datos de ejemplo guardados en este teléfono).
window.WATCHLIST_CONFIG = {
  url: "https://uzcjqqtgrdbvudxxssxp.supabase.co",
  anonKey: "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InV6Y2pxcXRncmRidnVkeHhzc3hwIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTY2MDUwOTcsImV4cCI6MjExMjE4MTA5N30.4aQM0vz7wkvz1OB3a3f9grow2k6t5L_bD0D8oo8U0vo",
};
