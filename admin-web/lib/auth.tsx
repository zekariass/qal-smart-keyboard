"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { api, ApiError, publicApi, type Caller } from "./api";
import { storage } from "./storage";

/**
 * The console session: the access token (about 15 minutes) and the refresh token from the admin sign-in
 * (Google, then the e-mailed code). It lives only as long as the browser tab (sessionStorage), is renewed silently
 * before the access token runs out, and "Sign out" revokes it on the server.
 */
const SESSION_KEY = "qalAdminSession";
const LEGACY_TOKEN_KEY = "qalAdminToken"; // the pasted token of earlier versions
const listeners = new Set<() => void>();

/** The `AuthSession` the backend returns from the sign-in and from a refresh. */
export type AuthSessionResponse = {
  accessToken: string;
  accessTokenExpiresAt: string;
  refreshToken: string;
  refreshTokenExpiresAt?: string;
  user?: { id?: string; displayName?: string | null };
};

type Session = { accessToken: string; accessTokenExpiresAt?: string; refreshToken?: string; displayName?: string };

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function readRaw() {
  return storage.get("session", SESSION_KEY) ?? "";
}

function parse(raw: string): Session | null {
  if (!raw) return null;
  try {
    const value: unknown = JSON.parse(raw);
    if (typeof value === "object" && value !== null && typeof (value as Session).accessToken === "string") return value as Session;
  } catch { /* fall through */ }
  return null;
}

function readSession(): Session | null {
  return parse(readRaw());
}

function writeSession(value: Session | null) {
  if (value) storage.set("session", SESSION_KEY, JSON.stringify(value));
  else storage.remove("session", SESSION_KEY);
  storage.remove("session", LEGACY_TOKEN_KEY);
  storage.remove("local", LEGACY_TOKEN_KEY);
  listeners.forEach((listener) => listener());
}

function fromResponse(response: AuthSessionResponse): Session {
  return {
    accessToken: response.accessToken,
    accessTokenExpiresAt: response.accessTokenExpiresAt,
    refreshToken: response.refreshToken,
    displayName: response.user?.displayName ?? undefined,
  };
}

let inFlight: Promise<string | null> | null = null;

/**
 * Rotates the refresh token once (concurrent callers share the call; the server treats a second use of the same
 * refresh token as theft). Resolves to the new access token, or null when the session cannot be renewed.
 */
function renewSession(): Promise<string | null> {
  if (inFlight) return inFlight;
  const current = readSession();
  if (!current?.refreshToken) return Promise.resolve(null);
  inFlight = (async () => {
    try {
      const next = await publicApi<AuthSessionResponse>("/api/v1/auth/refresh", { refreshToken: current.refreshToken });
      writeSession({ ...fromResponse(next), displayName: next.user?.displayName ?? current.displayName });
      return next.accessToken;
    } catch (cause) {
      // a network failure keeps the session (the next call tries again); a refusal ends it
      if (cause instanceof ApiError && cause.status === 0) return current.accessToken;
      return null;
    } finally {
      inFlight = null;
    }
  })();
  return inFlight;
}

const noopSubscribe = () => () => {};

export type Claims = { sub?: string; exp?: number; iat?: number };

export function decodeClaims(token: string): Claims {
  try {
    const payload = token.split(".")[1];
    if (!payload) return {};
    const json = atob(payload.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(payload.length / 4) * 4, "="));
    const parsed: unknown = JSON.parse(json);
    return typeof parsed === "object" && parsed !== null ? parsed as Claims : {};
  } catch {
    return {};
  }
}

type AuthState = {
  ready: boolean;
  token: string;
  claims: Claims;
  displayName: string;
  notice: string;
  /** Stores the session the sign-in returned. */
  signIn: (session: AuthSessionResponse) => void;
  /** Development builds only: a pasted access token, without renewal. */
  signInWithToken: (token: string) => void;
  /** Ends the session here and on the server. */
  signOut: (reason?: string) => void;
  /** Renews now; resolves to the new access token or null (then the session has ended). */
  renew: () => Promise<string | null>;
};

const AuthContext = createContext<AuthState | null>(null);

const EXPIRED_NOTICE = "Your session ended. Sign in again to continue.";

export function AuthProvider({ children }: { children: ReactNode }) {
  // The server snapshot is empty, so the prerendered page and the first client render agree.
  const raw = useSyncExternalStore(subscribe, readRaw, () => "");
  const ready = useSyncExternalStore(noopSubscribe, () => true, () => false);
  const [notice, setNotice] = useState("");
  const session = useMemo(() => parse(raw), [raw]);
  const token = session?.accessToken ?? "";

  const signIn = useCallback((value: AuthSessionResponse) => {
    setNotice("");
    writeSession(fromResponse(value));
  }, []);
  const signInWithToken = useCallback((value: string) => {
    setNotice("");
    writeSession({ accessToken: value.trim() });
  }, []);
  const signOut = useCallback((reason = "") => {
    const current = readSession();
    setNotice(reason);
    writeSession(null);
    // revoke on the server too; the local session is gone either way
    if (current?.refreshToken) api(current.accessToken, "/api/v1/auth/logout", "POST").catch(() => {});
  }, []);
  const renew = useCallback(async () => {
    const fresh = await renewSession();
    if (!fresh) {
      setNotice(EXPIRED_NOTICE);
      writeSession(null);
    }
    return fresh;
  }, []);

  // Renew about a minute before the access token runs out, and when a hidden tab comes back late.
  const expiresAt = session?.refreshToken && session.accessTokenExpiresAt ? Date.parse(session.accessTokenExpiresAt) : NaN;
  useEffect(() => {
    if (Number.isNaN(expiresAt)) return;
    const timer = setTimeout(() => { void renew(); }, Math.max(5_000, expiresAt - Date.now() - 60_000));
    const onVisible = () => {
      if (document.visibilityState === "visible" && expiresAt - Date.now() < 90_000) void renew();
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [expiresAt, renew]);

  const claims = useMemo(() => decodeClaims(token), [token]);
  const displayName = session?.displayName ?? "";
  const value = useMemo(() => ({ ready, token, claims, displayName, notice, signIn, signInWithToken, signOut, renew }),
    [ready, token, claims, displayName, notice, signIn, signInWithToken, signOut, renew]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const context = useContext(AuthContext);
  if (!context) throw new Error("useAuth must be used inside AuthProvider");
  return context;
}

/** A fetch helper bound to the current token; a 401 renews the session once and retries, else ends it. */
export function useCaller(): Caller {
  const { token, renew, signOut } = useAuth();
  return useMemo<Caller>(() => async <T,>(path: string, method = "GET", body?: unknown) => {
    try {
      return await api<T>(token, path, method, body);
    } catch (cause) {
      if (!(cause instanceof ApiError) || cause.status !== 401) throw cause;
      const fresh = await renew();
      if (!fresh) throw cause;
      try {
        return await api<T>(fresh, path, method, body);
      } catch (again) {
        if (again instanceof ApiError && again.status === 401) signOut(EXPIRED_NOTICE);
        throw again;
      }
    }
  }, [token, renew, signOut]);
}
