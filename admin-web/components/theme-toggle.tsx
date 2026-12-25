"use client";

import { useEffect, useSyncExternalStore } from "react";
import { Monitor, Moon, Sun } from "lucide-react";
import { storage } from "@/lib/storage";
import { IconButton } from "./ui";

type Mode = "system" | "light" | "dark";
const KEY = "qalAdminTheme";
const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

function read(): Mode {
  const stored = storage.get("local", KEY);
  return stored === "light" || stored === "dark" ? stored : "system";
}

const order: Mode[] = ["system", "light", "dark"];
const icons = { system: Monitor, light: Sun, dark: Moon } as const;

export function ThemeToggle() {
  const mode = useSyncExternalStore(subscribe, read, () => "system" as Mode);
  useEffect(() => {
    const root = document.documentElement;
    if (mode === "system") delete root.dataset.theme;
    else root.dataset.theme = mode;
  }, [mode]);

  const next = order[(order.indexOf(mode) + 1) % order.length];
  return <IconButton
    label={`Theme: ${mode} (switch to ${next})`}
    icon={icons[mode]}
    onClick={() => {
      if (next === "system") storage.remove("local", KEY);
      else storage.set("local", KEY, next);
      listeners.forEach((listener) => listener());
    }}
  />;
}
