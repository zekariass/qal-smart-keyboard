// Browser storage can be unavailable (blocked cookies, embedded previews, private modes). Fall back to memory
// instead of throwing, so the console still loads; the session then simply lasts until the page is reloaded.
const memory = { session: new Map<string, string>(), local: new Map<string, string>() };

function store(kind: "session" | "local"): Storage | null {
  try {
    return kind === "session" ? window.sessionStorage : window.localStorage;
  } catch {
    return null;
  }
}

export const storage = {
  get(kind: "session" | "local", key: string): string | null {
    try {
      return store(kind)?.getItem(key) ?? memory[kind].get(key) ?? null;
    } catch {
      return memory[kind].get(key) ?? null;
    }
  },
  set(kind: "session" | "local", key: string, value: string) {
    memory[kind].set(key, value);
    try { store(kind)?.setItem(key, value); } catch { /* memory copy is enough */ }
  },
  remove(kind: "session" | "local", key: string) {
    memory[kind].delete(key);
    try { store(kind)?.removeItem(key); } catch { /* nothing to clean */ }
  },
};
