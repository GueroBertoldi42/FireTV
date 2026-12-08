-- Próximo estreno de cada serie (temporada nueva o siguiente episodio), lo llena la función refresh.
alter table public.items add column if not exists upcoming jsonb;
