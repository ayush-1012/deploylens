import { useCallback, useEffect, useState, type ReactNode } from 'react';

/** Loads data, optionally refreshing while the page is open. */
export function useData<T>(load: () => Promise<T>, deps: unknown[] = [], everyMs?: number) {
  const [data, setData] = useState<T>();
  const [error, setError] = useState('');
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const reload = useCallback(() => load().then((d) => { setData(d); setError(''); }, (e: Error) => setError(e.message)), deps);
  useEffect(() => {
    reload();
    if (!everyMs) return;
    // A hidden tab does not poll.
    const timer = setInterval(() => document.visibilityState === 'visible' && reload(), everyMs);
    return () => clearInterval(timer);
  }, [reload, everyMs]);
  return { data, error, reload };
}

export const when = (iso: string) =>
  new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(iso));

export const label = (kind: string) => kind.replace('_', ' ');

export function Problem({ message }: { message: string }) {
  return message ? <p className="problem" role="alert">{message}</p> : null;
}

export function State<T>({ data, error, empty, children }: {
  data: T[] | undefined; error: string; empty: ReactNode; children: (items: T[]) => ReactNode;
}) {
  if (error) return <Problem message={error} />;
  if (!data) return <p className="muted" role="status">Loading…</p>;
  return data.length ? <>{children(data)}</> : <div className="empty">{empty}</div>;
}

/** Links come from external events, so only web addresses become links. */
export function Source({ url, children }: { url: string | null; children: ReactNode }) {
  return url && /^https?:\/\//.test(url)
    ? <a href={url} target="_blank" rel="noreferrer">{children}</a>
    : <>{children}</>;
}
