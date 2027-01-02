export type User = { email: string; organisation: string; role: 'OWNER' | 'MEMBER'; userId: string; emailVerified: boolean };
export type TeamList = {
  members: { userId: string; email: string; role: string }[];
  invites: { id: string; email: string; role: string }[];
};
export type Kind = 'incident' | 'deployment' | 'pull_request' | 'commit' | 'workflow_run';
export type TimelineRecord = {
  id: string; kind: Kind; service: string; environment: string | null; status: string | null;
  title: string; body: string; url: string | null; ref: string | null; occurredAt: string;
};
export type Doc = { id: string; name: string; sizeBytes: number; status: 'PENDING' | 'INDEXED' | 'FAILED'; createdAt: string };
export type Hit = { sourceType: string; sourceId: string; title: string; content: string; url: string | null; occurredAt: string };
export type Evidence = { number: number; type: string; sourceId: string; title: string; excerpt: string; url: string | null; occurredAt: string };
export type Investigation = {
  id: string; question: string; createdAt: string;
  answer: { sufficient: boolean; claims: { text: string; citations: number[] }[]; evidence: Evidence[] };
};
export type Repositories = { githubConfigured: boolean; repositories: { id: string; fullName: string }[] };
export type ApiKey = { id: string; name: string; prefix: string; createdAt: string; revokedAt: string | null };

export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

const csrf = () => decodeURIComponent(document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? '');

export async function api<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const headers: Record<string, string> = {};
  if (method !== 'GET') headers['X-XSRF-TOKEN'] = csrf();
  if (body !== undefined && !(body instanceof FormData)) headers['Content-Type'] = 'application/json';
  const response = await fetch(path, {
    method,
    headers,
    body: body === undefined ? undefined : body instanceof FormData ? body : JSON.stringify(body),
  });
  const text = await response.text();
  if (!response.ok) {
    let detail = `Request failed (${response.status})`;
    try { detail = JSON.parse(text).detail ?? detail; } catch { /* not JSON */ }
    if (response.status === 401 && path !== '/api/me' && !path.startsWith('/api/auth/')) location.reload();
    throw new ApiError(response.status, detail);
  }
  return (text ? JSON.parse(text) : undefined) as T;
}
