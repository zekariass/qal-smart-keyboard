"use client";

import { useState, type ReactNode } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { Loader2, LogOut, Menu, X } from "lucide-react";
import { API_BASE } from "@/lib/api";
import { useAuth, useExpiry } from "@/lib/auth";
import { cn } from "@/lib/cn";
import { navigation, titleFor } from "@/lib/nav";
import { Login } from "./login";
import { Logo } from "./logo";
import { ThemeToggle } from "./theme-toggle";
import { Badge, Button, IconButton, InfoTip } from "./ui";

function Sidebar({ onNavigate }: { onNavigate?: () => void }) {
  const pathname = usePathname();
  return <nav className="flex h-full flex-col" aria-label="Main">
    <div className="flex h-16 shrink-0 items-center px-5"><Logo /></div>
    <div className="flex-1 space-y-6 overflow-y-auto px-3 pt-2 pb-6">
      {navigation.map((group) => <div key={group.title}>
        <p className="mb-1.5 px-3 text-[11px] font-semibold tracking-wider text-subtle uppercase">{group.title}</p>
        <ul className="space-y-0.5">
          {group.items.map((item) => {
            const active = item.href === "/" ? pathname === "/" : pathname.startsWith(item.href);
            const ItemIcon = item.icon;
            if (item.planned) return <li key={item.href}>
              <span title={item.planned} className="flex cursor-not-allowed items-center gap-3 rounded-lg px-3 py-2 text-sm text-subtle">
                <ItemIcon className="size-4" /><span className="flex-1">{item.label}</span><Badge>Soon</Badge>
              </span>
            </li>;
            return <li key={item.href}>
              <Link
                href={item.href}
                onClick={onNavigate}
                aria-current={active ? "page" : undefined}
                className={cn("group relative flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium transition", active ? "bg-brand-soft text-brand" : "text-muted hover:bg-surface-2 hover:text-fg")}
              >
                {active && <span aria-hidden className="absolute top-1.5 bottom-1.5 -left-3 w-1 rounded-r-full bg-brand" />}
                <ItemIcon className="size-4" />{item.label}
              </Link>
            </li>;
          })}
        </ul>
      </div>)}
    </div>
    <div className="shrink-0 border-t border-line p-4">
      <p className="flex items-center gap-1.5 text-[11px] font-semibold tracking-wider text-subtle uppercase">Connected API<InfoTip text="The backend server this console talks to. In development it is your local machine; in production it is the live service. If screens show 'Cannot reach the API', this server is not running or not reachable." /></p>
      <p className="mt-1 flex items-center gap-2 truncate font-mono text-xs text-muted"><span className="size-1.5 shrink-0 rounded-full bg-success" />{API_BASE.replace(/^https?:\/\//, "")}</p>
    </div>
  </nav>;
}

function expiryLabel(seconds: number | null): string | null {
  if (seconds === null) return null;
  if (seconds <= 0) return "Token expired";
  if (seconds < 3600) return `Token expires in ${Math.max(1, Math.round(seconds / 60))} min`;
  return `Token expires in ${Math.round(seconds / 3600)} h`;
}

function UserChip() {
  const { claims, signOut } = useAuth();
  const expiry = useExpiry();
  const label = expiryLabel(expiry);
  const id = claims.sub ? claims.sub.slice(0, 8) : "admin";
  return <div className="flex items-center gap-3">
    <div className="hidden text-right sm:block">
      <p className="flex items-center justify-end gap-1 font-mono text-xs text-fg">{id}<InfoTip text="Your sign-in is a short-lived token (about 15 minutes). When it runs out the console returns to the sign-in screen — your work is not lost, but you must paste a fresh token. This is the interim sign-in until workforce single sign-on arrives." /></p>
      {label && <p className={cn("text-[11px]", expiry !== null && expiry < 600 ? "text-warning" : "text-subtle")}>{label}</p>}
    </div>
    <span className="flex size-8 items-center justify-center rounded-full bg-brand-soft text-xs font-semibold text-brand uppercase">{id.slice(0, 2)}</span>
    <Button variant="secondary" size="sm" icon={LogOut} onClick={() => signOut()}>Sign out</Button>
  </div>;
}

export function Shell({ children }: { children: ReactNode }) {
  const { ready, token } = useAuth();
  const pathname = usePathname();
  const [drawer, setDrawer] = useState(false);

  if (!ready) return <div className="flex min-h-screen flex-col items-center justify-center gap-4 p-6 text-center">
    <Logo />
    <p id="boot-status" className="flex items-center gap-2 text-sm text-muted"><Loader2 className="size-4 animate-spin" />Loading the console…</p>
    <p className="boot-hint max-w-md text-[13px] leading-5 text-subtle">
      Still here? The page&apos;s scripts may not be running. Open the browser console (F12) and look for red errors, make sure you opened
      <span className="mx-1 font-mono">localhost</span>or the address the dev server printed, then hard-refresh (Ctrl+Shift+R).
    </p>
  </div>;
  if (!token) return <Login />;

  return <div className="min-h-screen">
    <aside className="fixed inset-y-0 left-0 z-30 hidden w-64 border-r border-line bg-surface lg:block"><Sidebar /></aside>

    {drawer && <div className="fixed inset-0 z-40 lg:hidden">
      <button className="absolute inset-0 bg-black/50" aria-label="Close menu" onClick={() => setDrawer(false)} />
      <aside className="rise absolute inset-y-0 left-0 w-72 border-r border-line bg-surface shadow-[var(--shadow-lg)]">
        <div className="absolute top-3 right-3"><IconButton label="Close menu" icon={X} onClick={() => setDrawer(false)} /></div>
        <Sidebar onNavigate={() => setDrawer(false)} />
      </aside>
    </div>}

    <div className="lg:pl-64">
      <header className="sticky top-0 z-20 flex h-16 items-center gap-3 border-b border-line bg-surface/85 px-4 backdrop-blur sm:px-8">
        <IconButton className="lg:hidden" label="Open menu" icon={Menu} onClick={() => setDrawer(true)} />
        <p className="text-sm font-medium text-muted"><span className="hidden sm:inline">Zekey / </span><span className="text-fg">{titleFor(pathname)}</span></p>
        <div className="ml-auto flex items-center gap-2 sm:gap-4">
          <ThemeToggle />
          <UserChip />
        </div>
      </header>
      <main className="mx-auto w-full max-w-7xl px-4 py-8 sm:px-8">
        <div key={pathname} className="rise">{children}</div>
      </main>
    </div>
  </div>;
}
