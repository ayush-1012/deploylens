-- Vector search reads many neighbours and then row-level security filters them; this keeps own rows findable.
create index chunks_org on chunks (org_id);

-- Re-queue only work whose message is probably lost, and only a few times.
alter table inbound_events add column queued_at timestamptz default now(), add column requeues int not null default 0;
alter table documents add column queued_at timestamptz default now(), add column requeues int not null default 0;

drop function stale_jobs();
create function stale_jobs() returns table (type text, org_id uuid, id uuid)
  language sql security definer set search_path = public, pg_temp
  as $$
    with events as (
      update inbound_events e set queued_at = now(), requeues = e.requeues + 1
      where e.processed_at is null and e.requeues < 3 and e.received_at < now() - interval '5 minutes'
        and (e.queued_at is null or e.queued_at < now() - interval '2 hours')
      returning e.org_id, e.id
    ), docs as (
      update documents d set queued_at = now(), requeues = d.requeues + 1
      where d.status <> 'INDEXED' and d.requeues < 3 and d.created_at < now() - interval '5 minutes'
        and (d.queued_at is null or d.queued_at < now() - interval '2 hours')
      returning d.org_id, d.id
    )
    select 'event', events.org_id, events.id from events
    union all
    select 'document', docs.org_id, docs.id from docs
  $$;
revoke execute on function stale_jobs() from public;
grant execute on function stale_jobs() to deploylens_app;

-- Embedding calls cost money, so each organisation has a daily allowance.
create table usage (
  org_id uuid not null references organisations on delete cascade,
  day date not null,
  embeddings int not null,
  primary key (org_id, day)
);
alter table usage enable row level security;
create policy tenant on usage
  using (org_id = nullif(current_setting('app.org_id', true), '')::uuid)
  with check (org_id = nullif(current_setting('app.org_id', true), '')::uuid);
