-- Los proyectos nuevos de Supabase ya no dan permisos automáticos a las tablas nuevas.
-- Damos acceso a usuarios con sesión; Row Level Security sigue decidiendo qué fila ve cada quien.
-- Los anónimos (sin sesión) no reciben nada.
grant usage on schema public to authenticated;
grant select, update on public.profiles to authenticated;
grant select, insert, update on public.lists to authenticated;
grant select, delete on public.list_members to authenticated;
grant select, insert on public.list_invites to authenticated;
grant select, insert, update, delete on public.items to authenticated;
grant select, insert, update, delete on public.ratings to authenticated;
grant select, delete on public.tv_tokens to authenticated;
grant execute on function public.is_member(uuid), public.join_list(text), public.create_tv_token(uuid) to authenticated;
revoke execute on function public.join_list(text), public.create_tv_token(uuid) from anon, public;
