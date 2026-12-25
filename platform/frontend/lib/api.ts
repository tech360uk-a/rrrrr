const BASE = process.env.NEXT_PUBLIC_API_BASE ?? '';

const TOKEN_KEY = 'alo_access_token';
const REFRESH_KEY = 'alo_refresh_token';
const ORG_KEY = 'alo_organization_id';

export function getToken(): string | null {
  if (typeof window === 'undefined') return null;
  return window.localStorage.getItem(TOKEN_KEY);
}

export function getOrgId(): string | null {
  if (typeof window === 'undefined') return null;
  return window.localStorage.getItem(ORG_KEY);
}

export function setSession(accessToken: string, refreshToken: string, organizationId?: string) {
  window.localStorage.setItem(TOKEN_KEY, accessToken);
  window.localStorage.setItem(REFRESH_KEY, refreshToken);
  if (organizationId) window.localStorage.setItem(ORG_KEY, organizationId);
}

export function setOrgId(organizationId: string) {
  window.localStorage.setItem(ORG_KEY, organizationId);
}

export function clearSession() {
  window.localStorage.removeItem(TOKEN_KEY);
  window.localStorage.removeItem(REFRESH_KEY);
  window.localStorage.removeItem(ORG_KEY);
}

export class ApiError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function parseError(res: Response): Promise<string> {
  try {
    const body = await res.json();
    if (typeof body?.message === 'string') return body.message;
    if (Array.isArray(body?.message)) return body.message.join(', ');
    return `Request failed (${res.status})`;
  } catch {
    return `Request failed (${res.status})`;
  }
}

export async function api<T = any>(path: string, init: RequestInit = {}): Promise<T> {
  const headers: Record<string, string> = {
    'content-type': 'application/json',
    ...(init.headers as Record<string, string> | undefined),
  };
  const token = getToken();
  if (token) headers.authorization = `Bearer ${token}`;
  const org = getOrgId();
  if (org) headers['x-organization-id'] = org;

  const res = await fetch(`${BASE}${path}`, { ...init, headers });
  if (res.status === 401 && token && !path.includes('/auth/')) {
    clearSession();
    if (typeof window !== 'undefined' && window.location.pathname !== '/login') {
      window.location.href = '/login';
    }
    throw new ApiError(401, 'Session expired. Please log in again.');
  }
  if (!res.ok) throw new ApiError(res.status, await parseError(res));
  return res.json() as Promise<T>;
}

export const apiGet = <T = any>(path: string) => api<T>(path);
export const apiPost = <T = any>(path: string, body: unknown) =>
  api<T>(path, { method: 'POST', body: JSON.stringify(body) });
export const apiPatch = <T = any>(path: string, body: unknown) =>
  api<T>(path, { method: 'PATCH', body: JSON.stringify(body) });
export const apiDelete = <T = any>(path: string) => api<T>(path, { method: 'DELETE' });

export interface MeResponse {
  id: string;
  email: string;
  name?: string | null;
  role: 'CUSTOMER' | 'SUPER_ADMIN';
  organizations: Array<{ id: string; name: string; slug: string; role: string }>;
}

export function estimateSegments(body: string): number {
  if (!body) return 1;
  const unicode = [...body].some((ch) => (ch.codePointAt(0) ?? 0) > 127);
  const single = unicode ? 70 : 160;
  const multi = unicode ? 67 : 153;
  return body.length <= single ? 1 : Math.ceil(body.length / multi);
}
