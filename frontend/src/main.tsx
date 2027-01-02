import { StrictMode, useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { api, type User } from './api';
import { Auth, Documents, EmailLink, Investigate, Search, Settings, Timeline } from './pages';
import './styles.css';

const PAGES = { timeline: 'Timeline', investigate: 'Investigate', search: 'Search', documents: 'Documents', settings: 'Settings' };
type Page = keyof typeof PAGES;

function useRoute() {
  const read = () => {
    const [page, param] = location.hash.replace(/^#\/?/, '').split('/');
    return { page: (page in PAGES ? page : 'timeline') as Page, param, raw: page };
  };
  const [route, setRoute] = useState(read);
  useEffect(() => {
    const change = () => setRoute(read());
    addEventListener('hashchange', change);
    return () => removeEventListener('hashchange', change);
  }, []);
  return route;
}

function Unverified() {
  const [note, setNote] = useState('Verify your email address using the link we sent you.');
  const resend = () => api('/api/auth/resend', 'POST').then(() => setNote('Sent again.'), (e: Error) => setNote(e.message));
  return <p className="problem" role="status">{note} <button className="link" onClick={resend}>Send again</button></p>;
}

function App() {
  const [user, setUser] = useState<User | null>();
  const { page, param, raw } = useRoute();
  useEffect(() => { api<User>('/api/me').then(setUser, () => setUser(null)); }, []);
  useEffect(() => { document.title = user ? `${PAGES[page]} · DeployLens` : 'DeployLens'; }, [page, user]);

  if (user === undefined) return <p className="muted center" role="status">Loading…</p>;
  if (['forgot', 'reset', 'verify', 'invite'].includes(raw)) {
    return <EmailLink key={raw} page={raw} token={param} onSignedIn={setUser} />;
  }
  if (user === null) return <Auth onSignedIn={setUser} />;

  // Logging out discards the CSRF cookie; this request fetches a new one for the next sign-in.
  const signOut = () => api('/api/auth/logout', 'POST').then(() => api('/api/version')).then(() => setUser(null));
  return (
    <div className="shell">
      <a className="skip" href="#main" onClick={(e) => { e.preventDefault(); document.getElementById('main')?.focus(); }}>Skip to content</a>
      <header>
        <strong>DeployLens</strong>
        <nav aria-label="Main">
          {Object.entries(PAGES).map(([key, name]) => (
            <a key={key} href={`#/${key}`} aria-current={page === key ? 'page' : undefined}>{name}</a>
          ))}
        </nav>
        <span className="who">{user.organisation}</span>
        <button className="quiet" onClick={signOut}>Sign out</button>
      </header>
      <main id="main" tabIndex={-1}>
        {!user.emailVerified && <Unverified />}
        {page === 'timeline' && <Timeline />}
        {page === 'investigate' && <Investigate key={param} incidentId={param} />}
        {page === 'search' && <Search />}
        {page === 'documents' && <Documents />}
        {page === 'settings' && <Settings user={user} onDeleted={() => setUser(null)} />}
      </main>
    </div>
  );
}

createRoot(document.getElementById('root')!).render(<StrictMode><App /></StrictMode>);
