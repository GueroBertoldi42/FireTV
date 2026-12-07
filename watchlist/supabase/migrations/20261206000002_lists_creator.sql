-- Al crear una lista, la app pide la fila de vuelta antes de que el trigger agregue al creador como miembro.
-- Quien la creó siempre puede leerla.
drop policy lists_read on public.lists;
create policy lists_read on public.lists for select using (is_member(id) or created_by = auth.uid());
