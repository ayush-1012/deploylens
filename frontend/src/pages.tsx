import { useState, type FormEvent } from 'react';
import { api, type ApiKey, type Doc, type Hit, type Investigation, type Kind, type Repositories, type TeamList, type TimelineRecord, type User } from './api';
import { Problem, Source, State, label, useData, when } from './ui';

/** Runs a form submission with a busy flag and an error message. */
function useSubmit(action: (form: FormData, element: HTMLFormElement) => Promise<unknown>) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const onSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const element = event.currentTarget;
    setBusy(true);
    setError('');
    try { await action(new FormData(element), element); } catch (e) { setError((e as Error).message); }
    setBusy(false);
  };
  return { busy, error, onSubmit };
}

export function Auth({ onSignedIn }: { onSignedIn: (user: User) => void }) {
  const [creating, setCreating] = useState(false);
  const { busy, error, onSubmit } = useSubmit(async (form) => {
    const body = Object.fromEntries(form);
    onSignedIn(await api<User>(creating ? '/api/auth/signup' : '/api/auth/login', 'POST', body));
  });
  return (
    <main className="auth">
      <h1>DeployLens</h1>
      <p className="muted">Find out what changed before it broke.</p>
      <form className="card stack" onSubmit={onSubmit}>
        <h2>{creating ? 'Create your organisation' : 'Sign in'}</h2>
        {creating && <label>Organisation name<input name="organisation" required maxLength={100} autoComplete="organization" /></label>}
        <label>Email<input name="email" type="email" required autoComplete="email" /></label>
        <label>Password{creating && ' (10 characters or more)'}
          <input name="password" type="password" required minLength={creating ? 10 : 1} maxLength={72}
            autoComplete={creating ? 'new-password' : 'current-password'} />
        </label>
        <Problem message={error} />
        <button disabled={busy}>{creating ? 'Create account' : 'Sign in'}</button>
        {!creating && <a href="#/forgot">Forgot your password?</a>}
        <button type="button" className="quiet" onClick={() => setCreating(!creating)}>
          {creating ? 'I already have an account' : 'Create an account'}
        </button>
      </form>
    </main>
  );
}

const KINDS: Kind[] = ['incident', 'deployment', 'pull_request', 'commit', 'workflow_run'];
const BAD = /fail|error|open|firing|cancel/i;

export function Timeline() {
  const [kind, setKind] = useState('');
  const { data, error } = useData(() => api<TimelineRecord[]>(`/api/records${kind && `?kind=${kind}`}`), [kind], 5000);
  return (
    <>
      <div className="head">
        <h1>Timeline</h1>
        <label className="inline">Show
          <select value={kind} onChange={(e) => setKind(e.target.value)}>
            <option value="">Everything</option>
            {KINDS.map((k) => <option key={k} value={k}>{label(k)}s</option>)}
          </select>
        </label>
      </div>
      <State data={data} error={error} empty={<>
        <p>Nothing here yet.</p>
        <p><a href="#/settings">Connect a repository or create an API key</a> to start receiving events.</p>
      </>}>
        {(records) => (
          <ol className="timeline">
            {records.map((r) => (
              <li key={r.id} className={r.kind}>
                <span className="kind">{label(r.kind)}</span>
                <div>
                  <h2><Source url={r.url}>{r.title}</Source></h2>
                  <p className="muted">
                    {r.service}{r.environment && ` · ${r.environment}`} · <time dateTime={r.occurredAt}>{when(r.occurredAt)}</time>
                  </p>
                </div>
                <div className="end">
                  {r.status && <span className={BAD.test(r.status) ? 'status bad' : 'status'}>{r.status}</span>}
                  {r.kind === 'incident' && <a className="button" href={`#/investigate/${r.id}`}>Investigate</a>}
                </div>
              </li>
            ))}
          </ol>
        )}
      </State>
    </>
  );
}

export function Investigate({ incidentId }: { incidentId?: string }) {
  const incidents = useData(() => api<TimelineRecord[]>('/api/records?kind=incident'));
  const history = useData(() => api<Investigation[]>('/api/investigations'));
  const [chosen, setChosen] = useState(incidentId ?? '');
  const [shown, setShown] = useState<Investigation>();
  const { busy, error, onSubmit } = useSubmit(async (form) => {
    setShown(await api<Investigation>('/api/investigations', 'POST',
      { question: form.get('question'), incidentId: chosen || null }));
    history.reload();
  });
  return (
    <>
      <h1>Investigate</h1>
      <form className="card stack" onSubmit={onSubmit}>
        <label>Incident
          <select value={chosen} onChange={(e) => setChosen(e.target.value)}>
            <option value="">No specific incident</option>
            {incidents.data?.map((i) => <option key={i.id} value={i.id}>{i.service}: {i.title}</option>)}
          </select>
        </label>
        <label>Question
          <textarea name="question" required maxLength={1000} rows={2} defaultValue="What changed that could have caused this?" />
        </label>
        <Problem message={error || incidents.error} />
        <button disabled={busy}>{busy ? 'Gathering evidence…' : 'Investigate'}</button>
      </form>
      <div aria-live="polite">{shown && <Result item={shown} />}</div>
      {history.data && history.data.length > 0 && (
        <section>
          <h2>Earlier investigations</h2>
          <ul className="list">
            {history.data.map((h) => (
              <li key={h.id}>
                <button className="link" onClick={() => setShown(h)}>{h.question}</button>
                <span className="muted">{when(h.createdAt)}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
    </>
  );
}

function Result({ item }: { item: Investigation }) {
  const { claims, evidence, sufficient } = item.answer;
  const open = (n: number) => {
    const target = document.getElementById(`evidence-${n}`) as HTMLDetailsElement | null;
    if (target) { target.open = true; target.scrollIntoView({ block: 'center' }); target.querySelector('summary')?.focus(); }
  };
  return (
    <section className="result">
      <h2>{item.question}</h2>
      {sufficient ? (
        <ul className="claims">
          {claims.map((c, i) => (
            <li key={i}>
              {c.text}{' '}
              {c.citations.map((n) => (
                <button key={n} className="cite" onClick={() => open(n)} aria-label={`Show evidence ${n}`}>{n}</button>
              ))}
            </li>
          ))}
        </ul>
      ) : (
        <p className="empty">Not enough evidence to answer this. Upload runbooks or connect the service's repository, then ask again.</p>
      )}
      {evidence.length > 0 && <h2>Evidence</h2>}
      {evidence.map((e) => (
        <details key={e.number} id={`evidence-${e.number}`} className="card">
          <summary><span className="cite">{e.number}</span> {e.title} <span className="muted">{label(e.type)} · {when(e.occurredAt)}</span></summary>
          <pre>{e.excerpt}</pre>
          {e.url && <Source url={e.url}>Open source</Source>}
        </details>
      ))}
    </section>
  );
}

export function Search() {
  const [hits, setHits] = useState<Hit[]>();
  const { busy, error, onSubmit } = useSubmit(async (form) =>
    setHits(await api<Hit[]>(`/api/search?q=${encodeURIComponent(String(form.get('q')))}`)));
  return (
    <>
      <h1>Search</h1>
      <form className="row" onSubmit={onSubmit}>
        <input name="q" type="search" required maxLength={500} aria-label="Search records and documents"
          placeholder="payment timeouts" />
        <button disabled={busy}>Search</button>
      </form>
      <Problem message={error} />
      <div aria-live="polite">
        {hits?.length === 0 && <p className="empty">No matches.</p>}
        {hits?.map((h) => (
          <article key={h.sourceId} className="card">
            <h2><Source url={h.url}>{h.title}</Source></h2>
            <p className="muted">{label(h.sourceType)} · {when(h.occurredAt)}</p>
            <pre>{h.content.slice(0, 400)}</pre>
          </article>
        ))}
      </div>
    </>
  );
}

export function Documents() {
  const { data, error, reload } = useData(() => api<Doc[]>('/api/documents'), [], 4000);
  const upload = useSubmit(async (form, element) => {
    await api('/api/documents', 'POST', form);
    element.reset();
    reload();
  });
  const remove = async (d: Doc) => {
    if (confirm(`Delete ${d.name}? This cannot be undone.`)) {
      await api(`/api/documents/${d.id}`, 'DELETE');
      reload();
    }
  };
  return (
    <>
      <h1>Documents</h1>
      <form className="card stack" onSubmit={upload.onSubmit}>
        <label>Runbook, postmortem or config (text, up to 380 KB)
          <input name="file" type="file" required accept=".md,.markdown,.txt,.log,.json,.yaml,.yml" />
        </label>
        <Problem message={upload.error} />
        <button disabled={upload.busy}>{upload.busy ? 'Uploading…' : 'Upload'}</button>
      </form>
      <State data={data} error={error} empty={<p>No documents yet. Upload a runbook to give investigations context.</p>}>
        {(docs) => (
          <ul className="list">
            {docs.map((d) => (
              <li key={d.id}>
                <span>{d.name}</span>
                <span className={d.status === 'FAILED' ? 'status bad' : 'status'}>{d.status.toLowerCase()}</span>
                <span className="muted">{when(d.createdAt)}</span>
                <button className="danger" onClick={() => remove(d)}>Delete</button>
              </li>
            ))}
          </ul>
        )}
      </State>
    </>
  );
}

export function Settings({ user, onDeleted }: { user: User; onDeleted: () => void }) {
  const owner = user.role === 'OWNER';
  const repos = useData(() => api<Repositories>('/api/repositories'), [], 5000);
  const keys = useData(() => api<ApiKey[]>('/api/keys'));
  const [secret, setSecret] = useState('');
  const newKey = useSubmit(async (form, element) => {
    setSecret((await api<{ key: string }>('/api/keys', 'POST', { name: form.get('name') })).key);
    element.reset();
    keys.reload();
  });
  const connect = useSubmit(async () => { location.href = (await api<{ url: string }>('/api/github/connect')).url; });
  const destroy = useSubmit(async (form) => {
    if (!confirm('Delete this organisation and all of its data? This cannot be undone.')) return;
    await api('/api/organisation', 'DELETE', { password: form.get('password') });
    onDeleted();
  });
  const disconnect = async (id: string) => { await api(`/api/repositories/${id}`, 'DELETE'); repos.reload(); };
  const revoke = async (id: string) => {
    if (confirm('Revoke this key? Tools using it will stop working.')) { await api(`/api/keys/${id}`, 'DELETE'); keys.reload(); }
  };

  return (
    <>
      <h1>Settings</h1>
      <Team user={user} />

      <section>
        <h2>GitHub repositories</h2>
        <State data={repos.data?.repositories} error={repos.error} empty={<p>No repository connected.</p>}>
          {(list) => (
            <ul className="list">
              {list.map((r) => (
                <li key={r.id}><span>{r.fullName}</span>
                  {owner && <button className="danger" onClick={() => disconnect(r.id)}>Disconnect</button>}
                </li>
              ))}
            </ul>
          )}
        </State>
        {repos.data && !repos.data.githubConfigured && <p className="muted">The GitHub App is not configured on this server yet.</p>}
        <p className="muted">Only repositories you administer, and that no other organisation has connected, are added.</p>
        {owner && repos.data?.githubConfigured && (
          <form onSubmit={connect.onSubmit}><button disabled={connect.busy}>Connect GitHub</button><Problem message={connect.error} /></form>
        )}
      </section>

      <section>
        <h2>API keys</h2>
        <p className="muted">For deployment and alerting tools to post events.</p>
        {secret && (
          <div className="card" role="status">
            <p><strong>Copy this key now.</strong> It is not shown again.</p>
            <pre>{secret}</pre>
            <pre>{`curl -X POST ${location.origin}/api/v1/events \\
  -H 'Authorization: Bearer ${secret}' -H 'Content-Type: application/json' \\
  -d '{"type":"incident","externalId":"INC-1","service":"checkout","status":"open",
       "title":"Checkout errors","occurredAt":"${new Date().toISOString()}"}'`}</pre>
          </div>
        )}
        <State data={keys.data} error={keys.error} empty={<p>No keys yet.</p>}>
          {(list) => (
            <ul className="list">
              {list.map((k) => (
                <li key={k.id}><span>{k.name} <code>{k.prefix}…</code></span>
                  {k.revokedAt ? <span className="status bad">revoked</span>
                    : owner && <button className="danger" onClick={() => revoke(k.id)}>Revoke</button>}
                </li>
              ))}
            </ul>
          )}
        </State>
        {owner && (
          <form className="row" onSubmit={newKey.onSubmit}>
            <input name="name" required maxLength={100} aria-label="New key name" placeholder="Key name, such as ci" />
            <button disabled={newKey.busy}>Create key</button>
          </form>
        )}
        <Problem message={newKey.error} />
      </section>

      {owner && (
        <section>
          <h2>Delete organisation</h2>
          <p className="muted">Removes all events, documents, search data and investigations.</p>
          <form className="row" onSubmit={destroy.onSubmit}>
            <input name="password" type="password" required aria-label="Your password" placeholder="Your password" autoComplete="current-password" />
            <button className="danger" disabled={destroy.busy}>Delete everything</button>
          </form>
          <Problem message={destroy.error} />
        </section>
      )}
    </>
  );
}

/** The pages behind emailed links, and asking for one. They work signed in or out. */
export function EmailLink({ page, token, onSignedIn }: { page: string; token: string; onSignedIn: (user: User) => void }) {
  const [done, setDone] = useState('');
  const { busy, error, onSubmit } = useSubmit(async (form) => {
    if (page === 'forgot') {
      await api('/api/auth/forgot', 'POST', { email: form.get('email') });
      setDone('If that address has an account, a reset link is on its way.');
    } else if (page === 'reset') {
      await api('/api/auth/reset', 'POST', { token, password: form.get('password') });
      setDone('Password changed. You can sign in now.');
    } else if (page === 'verify') {
      await api('/api/auth/verify', 'POST', { token });
      setDone('Email verified.');
    } else {
      onSignedIn(await api<User>('/api/auth/invite', 'POST', { token, password: form.get('password') }));
      location.hash = '#/timeline';
    }
  });
  const title = { forgot: 'Reset your password', reset: 'Choose a new password', verify: 'Verify your email', invite: 'Join your team' }[page];
  return (
    <main className="auth">
      <h1>DeployLens</h1>
      <form className="card stack" onSubmit={onSubmit}>
        <h2>{title}</h2>
        {done ? <p role="status">{done}</p> : <>
          {page === 'forgot' && <label>Email<input name="email" type="email" required autoComplete="email" /></label>}
          {(page === 'reset' || page === 'invite') && (
            <label>Password (10 characters or more)
              <input name="password" type="password" required minLength={10} maxLength={72} autoComplete="new-password" />
            </label>
          )}
          <Problem message={error} />
          <button disabled={busy}>{page === 'forgot' ? 'Send link' : page === 'verify' ? 'Verify' : 'Continue'}</button>
        </>}
        <a href="#/timeline">Back</a>
      </form>
    </main>
  );
}

function Team({ user }: { user: User }) {
  const owner = user.role === 'OWNER';
  const team = useData(() => api<TeamList>('/api/team'));
  const [failure, setFailure] = useState('');
  const act = (work: Promise<unknown>) =>
    work.then(() => { setFailure(''); team.reload(); }, (e: Error) => setFailure(e.message));
  const invite = useSubmit(async (form, element) => {
    await api('/api/team/invites', 'POST', { email: form.get('email'), role: form.get('role') });
    element.reset();
    team.reload();
  });
  return (
    <section>
      <h2>Team</h2>
      <Problem message={failure || team.error} />
      <ul className="list">
        {team.data?.members.map((m) => (
          <li key={m.userId}><span>{m.email}</span><span className="status">{m.role.toLowerCase()}</span>
            {owner && m.userId !== user.userId && (<>
              <button className="quiet" onClick={() => act(api(`/api/team/members/${m.userId}`, 'PUT', { role: m.role === 'OWNER' ? 'MEMBER' : 'OWNER' }))}>
                Make {m.role === 'OWNER' ? 'member' : 'owner'}
              </button>
              <button className="danger" onClick={() => confirm(`Remove ${m.email}?`) && act(api(`/api/team/members/${m.userId}`, 'DELETE'))}>Remove</button>
            </>)}
          </li>
        ))}
        {team.data?.invites.map((i) => (
          <li key={i.id}><span>{i.email}</span><span className="status">invited</span>
            <button className="danger" onClick={() => act(api(`/api/team/invites/${i.id}`, 'DELETE'))}>Withdraw</button>
          </li>
        ))}
      </ul>
      {owner && (
        <form className="row" onSubmit={invite.onSubmit}>
          <input name="email" type="email" required aria-label="Email to invite" placeholder="colleague@company.com" />
          <select name="role" aria-label="Role"><option value="MEMBER">member</option><option value="OWNER">owner</option></select>
          <button disabled={invite.busy}>Invite</button>
        </form>
      )}
      <Problem message={invite.error} />
    </section>
  );
}
