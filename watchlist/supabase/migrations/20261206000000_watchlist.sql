-- Watchlist compartido: listas, miembros, invitaciones, títulos, calificaciones y acceso de la tele.
-- Todo protegido con Row Level Security: solo los miembros de una lista la ven y la editan.

create extension if not exists pgcrypto with schema extensions;

-- Nombre visible de cada persona ("Gueri", "Ana Pao")
create table public.profiles (
  id uuid primary key references auth.users on delete cascade,
  name text not null default ''
);

create table public.lists (
  id uuid primary key default gen_random_uuid(),
  name text not null default 'Para ver',
  created_by uuid not null default auth.uid() references auth.users on delete cascade,
  created_at timestamptz not null default now()
);

create table public.list_members (
  list_id uuid not null references public.lists on delete cascade,
  user_id uuid not null references auth.users on delete cascade,
  joined_at timestamptz not null default now(),
  primary key (list_id, user_id)
);

create table public.list_invites (
  code text primary key default upper(substr(encode(extensions.gen_random_bytes(6), 'hex'), 1, 8)),
  list_id uuid not null references public.lists on delete cascade,
  created_by uuid not null default auth.uid() references auth.users on delete cascade,
  created_at timestamptz not null default now(),
  used_by uuid references auth.users,
  used_at timestamptz
);

create table public.items (
  id uuid primary key default gen_random_uuid(),
  list_id uuid not null references public.lists on delete cascade,
  tmdb_id integer not null,
  kind text not null check (kind in ('movie', 'tv')),
  title text not null,
  year integer,
  poster text,
  genres text[] not null default '{}',
  overview text not null default '',
  providers jsonb not null default '{}'::jsonb,   -- {link, flatrate:[{id,name,logo}]} en México
  status text not null default 'to_watch' check (status in ('to_watch', 'watching', 'watched')),
  added_by uuid not null default auth.uid() references auth.users,
  added_at timestamptz not null default now(),
  watched_at timestamptz,
  unique (list_id, tmdb_id, kind)
);

create table public.ratings (
  item_id uuid not null references public.items on delete cascade,
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  stars smallint not null check (stars between 1 and 5),
  note text not null default '',
  updated_at timestamptz not null default now(),
  primary key (item_id, user_id)
);

-- Tokens de solo lectura para la tele (se guarda el hash, nunca el token)
create table public.tv_tokens (
  token_hash text primary key,
  list_id uuid not null references public.lists on delete cascade,
  created_by uuid not null default auth.uid() references auth.users on delete cascade,
  created_at timestamptz not null default now()
);

-- ---------- quién es miembro ----------
create or replace function public.is_member(l uuid) returns boolean
language sql stable security definer set search_path = public as $$
  select exists (select 1 from list_members where list_id = l and user_id = auth.uid());
$$;

-- quien crea una lista queda como miembro
create or replace function public.add_creator() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into list_members (list_id, user_id) values (new.id, new.created_by) on conflict do nothing;
  return new;
end $$;
create trigger lists_add_creator after insert on public.lists for each row execute function public.add_creator();

-- perfil automático al registrarse (nombre = parte del correo antes de la @)
create or replace function public.new_profile() returns trigger
language plpgsql security definer set search_path = public as $$
begin
  insert into profiles (id, name) values (new.id, split_part(coalesce(new.email, ''), '@', 1)) on conflict do nothing;
  return new;
end $$;
create trigger auth_new_profile after insert on auth.users for each row execute function public.new_profile();

-- unirse con un código de invitación (un solo uso)
create or replace function public.join_list(invite text) returns uuid
language plpgsql security definer set search_path = public as $$
declare l uuid;
begin
  if auth.uid() is null then raise exception 'Inicia sesión primero'; end if;
  update list_invites set used_by = auth.uid(), used_at = now()
    where code = upper(trim(invite)) and used_by is null
    returning list_id into l;
  if l is null then raise exception 'Código inválido o ya usado'; end if;
  insert into list_members (list_id, user_id) values (l, auth.uid()) on conflict do nothing;
  return l;
end $$;

-- crear un token para la tele (solo miembros); devuelve el token una sola vez
create or replace function public.create_tv_token(l uuid) returns text
language plpgsql security definer set search_path = public as $$
declare t text := encode(extensions.gen_random_bytes(24), 'hex');
begin
  if not is_member(l) then raise exception 'No eres miembro de esta lista'; end if;
  insert into tv_tokens (token_hash, list_id) values (encode(extensions.digest(t, 'sha256'), 'hex'), l);
  return t;
end $$;

-- ---------- Row Level Security ----------
alter table public.profiles enable row level security;
alter table public.lists enable row level security;
alter table public.list_members enable row level security;
alter table public.list_invites enable row level security;
alter table public.items enable row level security;
alter table public.ratings enable row level security;
alter table public.tv_tokens enable row level security;

-- perfiles: el propio y los de quienes comparten lista contigo
create policy profiles_read on public.profiles for select using (
  id = auth.uid() or exists (
    select 1 from list_members a join list_members b on a.list_id = b.list_id
    where a.user_id = auth.uid() and b.user_id = profiles.id));
create policy profiles_update on public.profiles for update using (id = auth.uid()) with check (id = auth.uid());

create policy lists_read on public.lists for select using (is_member(id));
create policy lists_insert on public.lists for insert with check (created_by = auth.uid());
create policy lists_update on public.lists for update using (is_member(id));

create policy members_read on public.list_members for select using (is_member(list_id));
create policy members_leave on public.list_members for delete using (user_id = auth.uid());

create policy invites_read on public.list_invites for select using (is_member(list_id));
create policy invites_insert on public.list_invites for insert with check (is_member(list_id) and created_by = auth.uid());

create policy items_read on public.items for select using (is_member(list_id));
create policy items_insert on public.items for insert with check (is_member(list_id) and added_by = auth.uid());
create policy items_update on public.items for update using (is_member(list_id)) with check (is_member(list_id));
create policy items_delete on public.items for delete using (is_member(list_id));

create policy ratings_read on public.ratings for select using (
  exists (select 1 from items i where i.id = item_id and is_member(i.list_id)));
create policy ratings_write on public.ratings for insert with check (
  user_id = auth.uid() and exists (select 1 from items i where i.id = item_id and is_member(i.list_id)));
create policy ratings_update on public.ratings for update using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy ratings_delete on public.ratings for delete using (user_id = auth.uid());

create policy tv_tokens_read on public.tv_tokens for select using (is_member(list_id));
create policy tv_tokens_delete on public.tv_tokens for delete using (is_member(list_id));

-- cambios en vivo para la webapp (si uno agrega algo, al otro le aparece)
alter publication supabase_realtime add table public.items, public.ratings;
