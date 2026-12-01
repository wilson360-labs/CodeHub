-- ═══════════════════════════════════════════════════════════════
--  CodeHub — Perfiles directos permanentes (sin correo)
--  Ejecutar una vez en Supabase si `exec_sql` no está disponible.
--  El backend también la crea automáticamente al arrancar.
-- ═══════════════════════════════════════════════════════════════

create table if not exists public.direct_accounts (
  id text primary key,
  secret_hash text not null,
  name text not null default 'Usuario CodeHub',
  platform text,
  created_at timestamptz default now(),
  last_seen_at timestamptz default now(),
  revoked boolean not null default false
);

alter table public.direct_accounts add column if not exists platform text;
alter table public.direct_accounts add column if not exists revoked boolean not null default false;

create index if not exists direct_accounts_last_seen_idx
  on public.direct_accounts (last_seen_at desc);

-- Notas:
-- · `id` es el ID público permanente (CH-XXXX-XXXX-XXXX).
-- · `secret_hash` es SHA-256 de la clave privada de recuperación.
-- · Los datos del perfil siguen en public.user_data con user_id = id.
-- · Nunca guardar la clave en claro ni devolverla desde el backend.
