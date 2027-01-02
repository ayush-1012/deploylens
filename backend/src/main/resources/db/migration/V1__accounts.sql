-- The application connects as this role. It owns nothing, so row-level security applies to it.
do $$ begin
  if not exists (select from pg_roles where rolname = 'deploylens_app') then
    create role deploylens_app login password '${app_password}';
  end if;
end $$;
grant usage on schema public to deploylens_app;
alter default privileges in schema public grant select, insert, update, delete on tables to deploylens_app;

create table organisations (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  created_at timestamptz not null default now()
);

create table users (
  id uuid primary key default gen_random_uuid(),
  email text not null,
  password_hash text not null,
  created_at timestamptz not null default now()
);
create unique index users_email on users (lower(email));

create table memberships (
  org_id uuid not null references organisations on delete cascade,
  user_id uuid not null references users on delete cascade,
  role text not null check (role in ('OWNER', 'MEMBER')),
  primary key (org_id, user_id)
);
create index memberships_user on memberships (user_id);

-- Spring Session's standard schema: server-side sessions survive restarts and work across instances.
create table spring_session (
  primary_id char(36) not null primary key,
  session_id char(36) not null,
  creation_time bigint not null,
  last_access_time bigint not null,
  max_inactive_interval int not null,
  expiry_time bigint not null,
  principal_name varchar(320)
);
create unique index spring_session_ix1 on spring_session (session_id);
create index spring_session_ix2 on spring_session (expiry_time);
create index spring_session_ix3 on spring_session (principal_name);

create table spring_session_attributes (
  session_primary_id char(36) not null references spring_session on delete cascade,
  attribute_name varchar(200) not null,
  attribute_bytes bytea not null,
  primary key (session_primary_id, attribute_name)
);
