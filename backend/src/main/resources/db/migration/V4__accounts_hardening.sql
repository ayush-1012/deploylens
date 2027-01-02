alter table users add column email_verified_at timestamptz;
update users set email_verified_at = created_at; -- accounts that already exist are trusted

-- Single-use links sent by email. Only a hash of each token is stored.
create table email_tokens (
  token_hash text primary key,
  user_id uuid not null references users on delete cascade,
  purpose text not null check (purpose in ('VERIFY', 'RESET')),
  expires_at timestamptz not null
);
create index email_tokens_user on email_tokens (user_id);

create table invites (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  email text not null,
  role text not null check (role in ('OWNER', 'MEMBER')),
  token_hash text not null unique,
  expires_at timestamptz not null,
  unique (org_id, email)
);
alter table invites enable row level security;
create policy tenant on invites
  using (org_id = nullif(current_setting('app.org_id', true), '')::uuid)
  with check (org_id = nullif(current_setting('app.org_id', true), '')::uuid);

-- The invited person has no organisation yet.
create function resolve_invite(hash text) returns uuid
  language sql security definer set search_path = public, pg_temp
  as $$ select org_id from invites where token_hash = hash and expires_at > now() $$;
revoke execute on function resolve_invite(text) from public;
grant execute on function resolve_invite(text) to deploylens_app;
