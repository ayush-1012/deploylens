create extension if not exists vector;

create table api_keys (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  name text not null,
  prefix text not null,
  key_hash text not null unique,
  created_at timestamptz not null default now(),
  revoked_at timestamptz
);

create table repositories (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  installation_id bigint not null,
  full_name text not null,
  connected_at timestamptz not null default now()
);
-- A repository delivers its events to exactly one organisation.
create unique index repositories_full_name on repositories (lower(full_name));

-- Everything received is stored first, then processed by the worker.
create table inbound_events (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  delivery_id text not null,
  type text not null,
  payload jsonb not null,
  received_at timestamptz not null default now(),
  processed_at timestamptz,
  unique (org_id, delivery_id)
);
create index inbound_events_pending on inbound_events (received_at) where processed_at is null;

-- One timeline: commits, pull requests, workflow runs, deployments and incidents.
create table records (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  kind text not null check (kind in ('commit', 'pull_request', 'workflow_run', 'deployment', 'incident')),
  source text not null check (source in ('github', 'api')),
  external_id text not null,
  service text not null,
  environment text,
  status text,
  title text not null,
  body text not null default '',
  url text,
  ref text,
  occurred_at timestamptz not null,
  updated_at timestamptz not null,
  unique (org_id, kind, source, external_id)
);
create index records_timeline on records (org_id, occurred_at desc);

create table documents (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  name text not null,
  size_bytes bigint not null,
  s3_key text not null,
  status text not null default 'PENDING' check (status in ('PENDING', 'INDEXED', 'FAILED')),
  created_at timestamptz not null default now()
);

-- The search index: pieces of records and documents with their embeddings.
create table chunks (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  record_id uuid references records on delete cascade,
  document_id uuid references documents on delete cascade,
  ordinal int not null,
  content text not null,
  embedding vector(1024) not null,
  tsv tsvector generated always as (to_tsvector('english', content)) stored,
  check ((record_id is null) <> (document_id is null))
);
create index chunks_tsv on chunks using gin (tsv);
create index chunks_embedding on chunks using hnsw (embedding vector_cosine_ops);
create index chunks_record on chunks (record_id);
create index chunks_document on chunks (document_id);

create table investigations (
  id uuid primary key default gen_random_uuid(),
  org_id uuid not null references organisations on delete cascade,
  question text not null,
  answer jsonb not null,
  input_tokens int not null default 0,
  output_tokens int not null default 0,
  created_at timestamptz not null default now()
);
create index investigations_recent on investigations (org_id, created_at desc);

-- Row-level security: a query sees only rows of the organisation set for its transaction.
do $$
declare t text;
begin
  foreach t in array array['api_keys','repositories','inbound_events','records','documents','chunks','investigations'] loop
    execute format('alter table %I enable row level security', t);
    execute format($p$create policy tenant on %I
      using (org_id = nullif(current_setting('app.org_id', true), '')::uuid)
      with check (org_id = nullif(current_setting('app.org_id', true), '')::uuid)$p$, t);
  end loop;
end $$;

-- The few lookups that must happen before the organisation is known. They run as the owner
-- and return identifiers only.
create function resolve_api_key(hash text) returns uuid
  language sql security definer set search_path = public, pg_temp
  as $$ select org_id from api_keys where key_hash = hash and revoked_at is null $$;

create function resolve_repository(installation bigint, repository text) returns uuid
  language sql security definer set search_path = public, pg_temp
  as $$ select org_id from repositories where installation_id = installation and lower(full_name) = lower(repository) $$;

create function stale_jobs() returns table (type text, org_id uuid, id uuid)
  language sql security definer set search_path = public, pg_temp
  as $$
    select 'event', e.org_id, e.id from inbound_events e
      where e.processed_at is null and e.received_at between now() - interval '1 day' and now() - interval '5 minutes'
    union all
    select 'document', d.org_id, d.id from documents d
      where d.status = 'PENDING' and d.created_at between now() - interval '1 day' and now() - interval '5 minutes'
  $$;

revoke execute on function resolve_api_key(text), resolve_repository(bigint, text), stale_jobs() from public;
grant execute on function resolve_api_key(text), resolve_repository(bigint, text), stale_jobs() to deploylens_app;
