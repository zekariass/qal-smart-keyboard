"use client";

import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from "react";
import { AlertTriangle, CheckCircle2, Info, X } from "lucide-react";

type Tone = "success" | "danger" | "info";
type Toast = { id: number; tone: Tone; message: string };
type ToastApi = { success: (message: string) => void; error: (message: string) => void; info: (message: string) => void };

const ToastContext = createContext<ToastApi | null>(null);
let counter = 0;

const icons = { success: CheckCircle2, danger: AlertTriangle, info: Info } as const;

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([]);

  const dismiss = useCallback((id: number) => setToasts((current) => current.filter((toast) => toast.id !== id)), []);
  const push = useCallback((tone: Tone, message: string) => {
    const id = ++counter;
    setToasts((current) => [...current.slice(-3), { id, tone, message }]);
    setTimeout(() => dismiss(id), tone === "danger" ? 8000 : 4000);
  }, [dismiss]);

  const api = useMemo<ToastApi>(() => ({
    success: (message) => push("success", message),
    error: (message) => push("danger", message),
    info: (message) => push("info", message),
  }), [push]);

  return <ToastContext.Provider value={api}>
    {children}
    <div className="pointer-events-none fixed inset-x-0 bottom-0 z-[60] flex flex-col items-end gap-2 p-4 sm:p-6" aria-live="polite">
      {toasts.map((toast) => {
        const Icon = icons[toast.tone];
        return <div key={toast.id} role="status" className="rise pointer-events-auto flex w-full max-w-sm items-start gap-3 rounded-xl border border-line bg-surface p-3.5 text-sm shadow-[var(--shadow-lg)]">
          <span className={`tone-${toast.tone} mt-0.5 rounded-full border p-1`}><Icon className="size-3.5" /></span>
          <p className="flex-1 leading-relaxed text-fg">{toast.message}</p>
          <button className="rounded p-0.5 text-subtle hover:text-fg" onClick={() => dismiss(toast.id)} aria-label="Dismiss"><X className="size-4" /></button>
        </div>;
      })}
    </div>
  </ToastContext.Provider>;
}

export function useToast(): ToastApi {
  const context = useContext(ToastContext);
  if (!context) throw new Error("useToast must be used inside ToastProvider");
  return context;
}
