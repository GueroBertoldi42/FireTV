-- Nuevas temporadas: si una serie que ya vieron estrena temporada, regresa sola a "Por ver".
-- Una función (refresh) corre cada día: actualiza títulos/plataformas desde TMDB y revisa temporadas.

alter table public.items
  add column if not exists seen_seasons smallint,   -- temporadas que ya vieron (se fija al revisar una serie vista)
  add column if not exists new_season smallint;     -- número de la temporada nueva que la regresó a "Por ver"

-- Al marcarla otra vez como vista, se quita el aviso de temporada nueva.
create or replace function public.clear_new_season() returns trigger
language plpgsql as $$
begin
  if new.status = 'watched' and old.status is distinct from 'watched' then new.new_season := null; end if;
  return new;
end $$;
drop trigger if exists items_clear_new_season on public.items;
create trigger items_clear_new_season before update of status on public.items
  for each row execute function public.clear_new_season();

-- La función diaria escribe con el rol de servicio.
grant update on public.items to service_role;
grant select on public.list_members to service_role;

-- Secreto del job diario: se genera aquí dentro, nunca está en el repo.
create extension if not exists pg_cron;
create extension if not exists pg_net with schema extensions;
do $$ begin
  if not exists (select 1 from vault.secrets where name = 'watchlist_cron') then
    perform vault.create_secret(encode(extensions.gen_random_bytes(24), 'hex'), 'watchlist_cron', 'Llave del job diario del watchlist');
  end if;
end $$;

-- La función refresh pregunta si el secreto que recibió es el correcto (solo el rol de servicio puede preguntar).
create or replace function public.cron_secret_ok(s text) returns boolean
language sql stable security definer set search_path = public, vault as $$
  select exists (select 1 from vault.decrypted_secrets where name = 'watchlist_cron' and decrypted_secret = s);
$$;
revoke execute on function public.cron_secret_ok(text) from public, anon, authenticated;
grant execute on function public.cron_secret_ok(text) to service_role;

-- Todos los días a las 8:00 de Ciudad de México (14:00 UTC).
select cron.unschedule('watchlist-refresh') where exists (select 1 from cron.job where jobname = 'watchlist-refresh');
select cron.schedule('watchlist-refresh', '0 14 * * *', $job$
  select net.http_post(
    url := 'https://uzcjqqtgrdbvudxxssxp.supabase.co/functions/v1/refresh',
    headers := jsonb_build_object('Content-Type', 'application/json',
      'x-cron-secret', (select decrypted_secret from vault.decrypted_secrets where name = 'watchlist_cron')),
    body := '{}'::jsonb,
    timeout_milliseconds := 120000);
$job$);
