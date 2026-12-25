"use client";

import { useState } from "react";
import { Eye, EyeOff, KeyRound, Layers, ShieldCheck, Zap } from "lucide-react";
import { API_BASE } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { Alert, Button, Field } from "./ui";
import { ThemeToggle } from "./theme-toggle";
import { Logo } from "./logo";

const points = [
  { icon: ShieldCheck, title: "Role-based and audited", text: "Every change is checked against your admin role and written to the audit trail." },
  { icon: Layers, title: "One console, every surface", text: "Ads, themes, language packs and the billing catalogue, managed without an app release." },
  { icon: Zap, title: "Live configuration", text: "Changes reach keyboards through the backend, so no store update is needed." },
];

export function Login() {
  const { signIn, notice } = useAuth();
  const [value, setValue] = useState("");
  const [visible, setVisible] = useState(false);

  return <div className="grid min-h-screen lg:grid-cols-[1.05fr_1fr]">
    <aside className="relative hidden overflow-hidden bg-[#14102e] p-12 text-white lg:flex lg:flex-col lg:justify-between">
      <div aria-hidden className="pointer-events-none absolute -top-32 -right-24 size-[28rem] rounded-full bg-[#7a6cf3]/30 blur-3xl" />
      <div aria-hidden className="pointer-events-none absolute -bottom-40 -left-20 size-[26rem] rounded-full bg-[#2160d8]/25 blur-3xl" />
      <Logo light />
      <div className="relative max-w-md">
        <h1 className="text-4xl leading-[1.15] font-semibold tracking-tight">Run Zekey from one place.</h1>
        <p className="mt-4 text-[15px] leading-7 text-white/70">The operations console for the Ethiopian AI keyboard: monetisation, language resources and billing for the team that keeps it running.</p>
        <ul className="mt-10 space-y-6">
          {points.map(({ icon: PointIcon, title, text }) => <li key={title} className="flex gap-4">
            <span className="mt-0.5 flex size-9 shrink-0 items-center justify-center rounded-lg bg-white/10 ring-1 ring-white/15"><PointIcon className="size-4" /></span>
            <div><p className="text-sm font-semibold">{title}</p><p className="mt-0.5 text-[13px] leading-5 text-white/65">{text}</p></div>
          </li>)}
        </ul>
      </div>
      <p className="relative text-xs text-white/45">Restricted to authorised staff. Activity is logged.</p>
    </aside>

    <main className="relative flex items-center justify-center p-6 sm:p-12">
      <div className="absolute top-4 right-4"><ThemeToggle /></div>
      <form
        className="rise w-full max-w-sm"
        onSubmit={(event) => {
          event.preventDefault();
          if (value.trim()) signIn(value);
        }}
      >
        <div className="mb-8 lg:hidden"><Logo /></div>
        <span className="mb-5 flex size-11 items-center justify-center rounded-xl bg-brand-soft text-brand"><KeyRound className="size-5" /></span>
        <h2 className="text-2xl font-semibold tracking-tight">Sign in to the console</h2>
        <p className="mt-2 text-sm leading-6 text-muted">Paste an access token for an account that holds an admin role. It is kept for this browser tab only.</p>

        <div className="mt-7 space-y-5">
          {notice && <Alert tone="warning">{notice}</Alert>}
          <Field label="Access token" htmlFor="token" help="A login token the backend issues to your staff account — get one by signing in through the API (see the README's 'Local backend and an admin token' section). The account must also hold an admin role like SUPER_ADMIN, or every screen will show 'You do not have access'. Tokens expire after about 15 minutes; sign in again to get a fresh one. Nothing is sent anywhere except the API shown below.">
            <div className="relative">
              <input
                id="token"
                className="field-control pr-10 font-mono text-[13px]"
                type={visible ? "text" : "password"}
                value={value}
                autoComplete="off"
                spellCheck={false}
                placeholder="eyJhbGciOi…"
                onChange={(event) => setValue(event.target.value)}
              />
              <button type="button" className="absolute inset-y-0 right-0 px-3 text-subtle hover:text-fg" onClick={() => setVisible((current) => !current)} aria-label={visible ? "Hide token" : "Show token"}>
                {visible ? <EyeOff className="size-4" /> : <Eye className="size-4" />}
              </button>
            </div>
          </Field>
          <Button type="submit" className="w-full" disabled={!value.trim()}>Continue</Button>
        </div>

        <dl className="mt-8 space-y-2 rounded-xl border border-line bg-surface-2/60 p-4 text-xs">
          <div className="flex justify-between gap-4"><dt className="text-subtle">API endpoint</dt><dd className="font-mono text-fg">{API_BASE}</dd></div>
          <div className="flex justify-between gap-4"><dt className="text-subtle">Requires</dt><dd className="text-right text-fg">qal.admin.enabled=true</dd></div>
        </dl>
        <p className="mt-4 text-xs leading-5 text-subtle">Workforce single sign-on with MFA and an IP allow-list replaces token sign-in in the security hardening step (H3.2).</p>
      </form>
    </main>
  </div>;
}
