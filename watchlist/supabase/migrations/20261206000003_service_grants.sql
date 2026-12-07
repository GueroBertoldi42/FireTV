-- La función de la tele lee con el rol de servicio; en proyectos nuevos tampoco tiene permisos automáticos.
grant usage on schema public to service_role;
grant select on public.tv_tokens, public.lists, public.items to service_role;
