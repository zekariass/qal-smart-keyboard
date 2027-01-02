export const API_BASE = (process.env.NEXT_PUBLIC_ZEKEY_API_BASE_URL ?? "http://localhost:8081").replace(/\/$/, "");

export type JsonValue = string | number | boolean | null | undefined | JsonValue[] | { [key: string]: JsonValue };
export type Row = Record<string, JsonValue>;

export class ApiError extends Error {
  readonly status: number;
  readonly code?: string;
  /** The Problem body's other members (for example `attemptsRemaining`). */
  readonly extras: Record<string, unknown>;

  constructor(message: string, status: number, code?: string, extras: Record<string, unknown> = {}) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.extras = extras;
  }
}

type Problem = { title?: string; detail?: string; code?: string; errorCode?: string };

async function parse(response: Response): Promise<unknown> {
  const text = await response.text();
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

async function send<T>(token: string | null, path: string, init: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(API_BASE + path, {
      ...init,
      cache: "no-store",
      headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}), ...init.headers },
    });
  } catch {
    throw new ApiError(`Cannot reach the API at ${API_BASE}. Check that the backend is running and CORS allows this origin.`, 0);
  }
  const data = await parse(response);
  if (!response.ok) {
    const problem = (typeof data === "object" && data !== null ? data : {}) as Problem;
    const message = problem.detail || problem.title || (response.status === 404 ? "Not found, or the admin API is switched off" : `Request failed (${response.status})`);
    throw new ApiError(message, response.status, problem.code ?? problem.errorCode, problem as Record<string, unknown>);
  }
  return data as T;
}

export function api<T>(token: string, path: string, method = "GET", body?: unknown): Promise<T> {
  return send<T>(token, path, {
    method,
    body: body === undefined ? undefined : JSON.stringify(body),
    headers: { "Content-Type": "application/json" },
  });
}

/** A call without a bearer token: the sign-in steps and the session refresh. */
export function publicApi<T>(path: string, body: unknown): Promise<T> {
  return send<T>(null, path, { method: "POST", body: JSON.stringify(body), headers: { "Content-Type": "application/json" } });
}

export function uploadBinary<T>(token: string, path: string, file: Blob): Promise<T> {
  return send<T>(token, path, { method: "POST", body: file, headers: { "Content-Type": "application/octet-stream" } });
}

export type Caller = <T = unknown>(path: string, method?: string, body?: unknown) => Promise<T>;

export function errorMessage(cause: unknown, fallback = "Something went wrong"): string {
  return cause instanceof Error ? cause.message : fallback;
}
