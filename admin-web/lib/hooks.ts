"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, errorMessage, type Caller } from "./api";
import { useAuth, useCaller } from "./auth";
import { useToast } from "./toast";

export type Query<T> = {
  data: T | undefined;
  error: ApiError | Error | undefined;
  /** True until the first response for the current path arrives. */
  loading: boolean;
  /** True while a reload runs and older data is still shown. */
  refreshing: boolean;
  reload: () => void;
};

/** GET a path; pass null to stay idle. Data from the previous load stays visible while a reload runs. */
export function useQuery<T>(path: string | null): Query<T> {
  const call = useCaller();
  const { token } = useAuth();
  const [tick, setTick] = useState(0);
  const [result, setResult] = useState<{ path: string; tick: number; data?: T; error?: Error } | null>(null);

  useEffect(() => {
    if (!path || !token) return;
    let live = true;
    call<T>(path).then(
      (data) => { if (live) setResult({ path, tick, data }); },
      (error: Error) => { if (live) setResult({ path, tick, error }); },
    );
    return () => { live = false; };
  }, [call, path, token, tick]);

  const reload = useCallback(() => setTick((value) => value + 1), []);
  const mine = result && result.path === path ? result : null;
  return {
    data: mine?.error ? undefined : mine?.data,
    error: mine?.error,
    loading: !!path && !mine,
    refreshing: !!path && !!mine && mine.tick !== tick,
    reload,
  };
}

/** Runs a mutation, toasts the outcome and reports success; `busy` is true while any run is in flight. */
export function useAction() {
  const call = useCaller();
  const toast = useToast();
  const [busy, setBusy] = useState(0);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => { alive.current = false; };
  }, []);

  const run = useCallback(async function <T>(action: (call: Caller) => Promise<T>, success?: string): Promise<{ ok: true; value: T } | { ok: false }> {
    setBusy((count) => count + 1);
    try {
      const value = await action(call);
      if (success) toast.success(success);
      return { ok: true, value };
    } catch (cause) {
      if (!(cause instanceof ApiError && cause.status === 401)) toast.error(errorMessage(cause, "The request failed"));
      return { ok: false };
    } finally {
      if (alive.current) setBusy((count) => count - 1);
    }
  }, [call, toast]);

  return { run, busy: busy > 0 };
}

/** True when the failure is a permission refusal, so a screen can say so instead of showing a raw error. */
export function isForbidden(error: Error | undefined): boolean {
  return error instanceof ApiError && error.status === 403;
}
