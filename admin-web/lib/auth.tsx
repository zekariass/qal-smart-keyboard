"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState, useSyncExternalStore, type ReactNode } from "react";
import { api, type Caller } from "./api";
import { storage } from "./storage";

// The admin bearer token lives only as long as the browser tab (sessionStorage), never in persistent storage.
const TOKEN_KEY = "qalAdminToken";
const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function readToken() {
  return storage.get("session", TOKEN_KEY) ?? "";
}

function writeToken(value: string) {
  if (value) storage.set("session", TOKEN_KEY, value);
  else storage.remove("session", TOKEN_KEY);
  storage.remove("local", TOKEN_KEY); // left by earlier versions
  listeners.forEach((listener) => listener());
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
  notice: string;
  signIn: (token: string) => void;
  signOut: (reason?: string) => void;
};

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  // The server snapshot is empty, so the prerendered page and the first client render agree.
  const token = useSyncExternalStore(subscribe, readToken, () => "");
  const ready = useSyncExternalStore(noopSubscribe, () => true, () => false);
  const [notice, setNotice] = useState("");

  const signIn = useCallback((value: string) => {
    setNotice("");
    writeToken(value.trim());
  }, []);
  const signOut = useCallback((reason = "") => {
    setNotice(reason);
    writeToken("");
  }, []);

  const claims = useMemo(() => decodeClaims(token), [token]);
  const value = useMemo(() => ({ ready, token, claims, notice, signIn, signOut }), [ready, token, claims, notice, signIn, signOut]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const context = useContext(AuthContext);
  if (!context) throw new Error("useAuth must be used inside AuthProvider");
  return context;
}

/** A fetch helper bound to the current token; a 401 anywhere ends the session. */
export function useCaller(): Caller {
  const { token, signOut } = useAuth();
  return useMemo<Caller>(() => async <T,>(path: string, method = "GET", body?: unknown) => {
    try {
      return await api<T>(token, path, method, body);
    } catch (cause) {
      if (cause instanceof Error && "status" in cause && cause.status === 401) signOut("Your session expired or the token was rejected. Paste a fresh token to continue.");
      throw cause;
    }
  }, [token, signOut]);
}

/** Seconds until the token expires, ticking every 15 s; null when the token carries no expiry. */
export function useExpiry(): number | null {
  const { claims } = useAuth();
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 15000);
    return () => clearInterval(timer);
  }, []);
  return claims.exp ? Math.round(claims.exp - now / 1000) : null;
}
