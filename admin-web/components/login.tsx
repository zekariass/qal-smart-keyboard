"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { ArrowLeft, KeyRound, Layers, MailCheck, ShieldCheck, Zap } from "lucide-react";
import { API_BASE, ApiError, errorMessage, publicApi } from "@/lib/api";
import { useAuth, type AuthSessionResponse } from "@/lib/auth";
import { Alert, Button, Field } from "./ui";
import { ThemeToggle } from "./theme-toggle";
import { Logo } from "./logo";

const points = [
  { icon: ShieldCheck, title: "Role-based and audited", text: "Every change is checked against your admin role and written to the audit trail." },
  { icon: Layers, title: "One console, every surface", text: "Ads, themes, language packs and the billing catalogue, managed without an app release." },
  { icon: Zap, title: "Live configuration", text: "Changes reach keyboards through the backend, so no store update is needed." },
];

/** The web OAuth client id (the same one the app uses). Read at build time. */
const GOOGLE_CLIENT_ID = process.env.NEXT_PUBLIC_GOOGLE_CLIENT_ID ?? "";
const DEV = process.env.NODE_ENV === "development";

type Challenge = { challengeId: string; maskedEmail: string; expiresAt: string; resendAvailableAt?: string; codeLength: number };

// The few Google Identity Services calls used here (https://developers.google.com/identity/gsi/web).
type GoogleId = {
  initialize: (options: { client_id: string; nonce: string; callback: (response: { credential?: string }) => void; auto_select?: boolean; ux_mode?: "popup" | "redirect"; use_fedcm_for_button?: boolean }) => void;
  renderButton: (parent: HTMLElement, options: Record<string, string | number>) => void;
  cancel: () => void;
};
declare global {
  interface Window { google?: { accounts?: { id?: GoogleId } } }
}

let gsiScript: Promise<GoogleId> | null = null;

function loadGoogle(): Promise<GoogleId> {
  if (window.google?.accounts?.id) return Promise.resolve(window.google.accounts.id);
  gsiScript ??= new Promise<GoogleId>((resolve, reject) => {
    const script = document.createElement("script");
    script.src = "https://accounts.google.com/gsi/client";
    script.async = true;
    script.onload = () => (window.google?.accounts?.id ? resolve(window.google.accounts.id) : reject(new Error("Google sign-in did not load")));
    script.onerror = () => { gsiScript = null; reject(new Error("Google sign-in could not be loaded. Check the connection, or an ad blocker.")); };
    document.head.appendChild(script);
  });
  return gsiScript;
}

/** A fresh random value per sign-in: Google puts it in the ID token and the server checks that they match. */
function newNonce(): string {
  const bytes = new Uint8Array(24);
  crypto.getRandomValues(bytes);
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function useSecondsUntil(iso: string | undefined): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);
  return iso ? Math.max(0, Math.ceil((Date.parse(iso) - now) / 1000)) : 0;
}

function GoogleStep({ onChallenge, onError }: { onChallenge: (challenge: Challenge, credential: { idToken: string; nonce: string }) => void; onError: (message: string) => void }) {
  const button = useRef<HTMLDivElement>(null);
  const [busy, setBusy] = useState(false);
  const [loadError, setLoadError] = useState("");

  useEffect(() => {
    if (!GOOGLE_CLIENT_ID) return;
    let live = true;
    const nonce = newNonce();
    loadGoogle().then((google) => {
      if (!live || !button.current) return;
      google.initialize({
        client_id: GOOGLE_CLIENT_ID,
        nonce,
        ux_mode: "popup",
        callback: async ({ credential }) => {
          if (!credential) return;
          setBusy(true);
          onError("");
          try {
            const challenge = await publicApi<Challenge>("/admin/v1/auth/google", { idToken: credential, nonce });
            onChallenge(challenge, { idToken: credential, nonce });
          } catch (cause) {
            onError(errorMessage(cause, "Sign-in failed"));
          } finally {
            if (live) setBusy(false);
          }
        },
      });
      button.current.replaceChildren();
      google.renderButton(button.current, { type: "standard", theme: "outline", size: "large", text: "signin_with", shape: "pill", width: 320 });
    }, (cause: Error) => { if (live) setLoadError(cause.message); });
    return () => { live = false; };
  }, [onChallenge, onError]);

  if (!GOOGLE_CLIENT_ID) return <Alert tone="warning" title="Google sign-in is not set up">
    Set <span className="font-mono">NEXT_PUBLIC_GOOGLE_CLIENT_ID</span> to the web OAuth client id when building the console (see the README).
  </Alert>;
  return <div className="space-y-3">
    {loadError && <Alert tone="danger">{loadError}</Alert>}
    <div ref={button} className="flex min-h-11 justify-center" aria-busy={busy} />
    {busy && <p className="text-center text-xs text-muted">Checking your account…</p>}
  </div>;
}

function CodeStep({ challenge, credential, onChallenge, onBack, onError }: {
  challenge: Challenge;
  credential: { idToken: string; nonce: string };
  onChallenge: (challenge: Challenge) => void;
  onBack: () => void;
  onError: (message: string) => void;
}) {
  const { signIn } = useAuth();
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [info, setInfo] = useState("");
  const wait = useSecondsUntil(challenge.resendAvailableAt);
  const input = useRef<HTMLInputElement>(null);
  useEffect(() => { input.current?.focus(); }, [challenge.challengeId]);

  const submit = async () => {
    setBusy(true);
    onError("");
    try {
      signIn(await publicApi<AuthSessionResponse>("/admin/v1/auth/verify", { challengeId: challenge.challengeId, code }));
    } catch (cause) {
      // a wrong code leaves tries (attemptsRemaining); anything else means this code is finished: start again
      const finished = cause instanceof ApiError && (cause.code === "OTP_EXPIRED" || cause.code === "OTP_TOO_MANY_ATTEMPTS"
        || cause.status === 403 || (cause.code === "OTP_INVALID" && cause.extras.attemptsRemaining === undefined));
      onError(errorMessage(cause, "The code was not accepted"));
      setCode("");
      if (finished) onBack();
    } finally {
      setBusy(false);
    }
  };

  const resend = async () => {
    setBusy(true);
    onError("");
    setInfo("");
    try {
      const next = await publicApi<Challenge>("/admin/v1/auth/google", credential);
      setInfo(next.challengeId === challenge.challengeId ? "The code was sent moments ago. Check your inbox and spam folder." : "A new code is on its way. The old one no longer works.");
      onChallenge(next);
    } catch (cause) {
      onError(errorMessage(cause, "No new code could be sent"));
      if (cause instanceof ApiError && cause.status === 401) onBack();
    } finally {
      setBusy(false);
    }
  };

  return <form className="space-y-5" onSubmit={(event) => { event.preventDefault(); if (code.length === challenge.codeLength) void submit(); }}>
    <Alert tone="info" title="Check your e-mail">
      We sent a {challenge.codeLength}-digit code to <span className="font-mono">{challenge.maskedEmail}</span>. It works for 10 minutes.
    </Alert>
    {info && <p className="text-xs text-muted">{info}</p>}
    <Field label="Code" htmlFor="code" help="The code from the e-mail sent to your second address. You have 5 tries; after that, sign in with Google again.">
      <input
        ref={input}
        id="code"
        className="field-control text-center font-mono text-lg tracking-[0.4em]"
        inputMode="numeric"
        autoComplete="one-time-code"
        pattern="[0-9]*"
        maxLength={challenge.codeLength}
        value={code}
        placeholder={"•".repeat(challenge.codeLength)}
        onChange={(event) => setCode(event.target.value.replace(/\D/g, "").slice(0, challenge.codeLength))}
      />
    </Field>
    <Button type="submit" className="w-full" loading={busy} disabled={code.length !== challenge.codeLength}>Sign in</Button>
    <div className="flex items-center justify-between gap-3 text-xs">
      <button type="button" className="inline-flex items-center gap-1 text-muted hover:text-fg" onClick={onBack}><ArrowLeft className="size-3.5" />Use another Google account</button>
      <button type="button" className="text-brand hover:underline disabled:cursor-not-allowed disabled:text-subtle disabled:no-underline" disabled={busy || wait > 0} onClick={() => void resend()}>
        {wait > 0 ? `Send a new code in ${wait}s` : "Send a new code"}
      </button>
    </div>
  </form>;
}

/** Development builds only: paste an access token from the API, as before Google sign-in existed. */
function DevTokenSignIn() {
  const { signInWithToken } = useAuth();
  const [value, setValue] = useState("");
  return <details className="mt-6 rounded-xl border border-dashed border-line p-4 text-xs">
    <summary className="cursor-pointer font-medium text-muted">Development: paste an access token</summary>
    <form className="mt-3 space-y-3" onSubmit={(event) => { event.preventDefault(); if (value.trim()) signInWithToken(value); }}>
      <input className="field-control font-mono text-[13px]" type="password" value={value} autoComplete="off" spellCheck={false} placeholder="eyJhbGciOi…" aria-label="Access token" onChange={(event) => setValue(event.target.value)} />
      <Button type="submit" variant="secondary" size="sm" disabled={!value.trim()}>Use token</Button>
      <p className="leading-5 text-subtle">Only in <span className="font-mono">npm run dev</span>. The token is not renewed: paste a new one after about 15 minutes.</p>
    </form>
  </details>;
}

export function Login() {
  const { notice } = useAuth();
  const [challenge, setChallenge] = useState<Challenge | null>(null);
  const [credential, setCredential] = useState<{ idToken: string; nonce: string } | null>(null);
  const [error, setError] = useState("");

  const onGoogle = useCallback((next: Challenge, signedIn: { idToken: string; nonce: string }) => {
    setChallenge(next);
    setCredential(signedIn);
  }, []);
  const back = useCallback(() => {
    setChallenge(null);
    setCredential(null);
  }, []);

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
      <div className="rise w-full max-w-sm">
        <div className="mb-8 lg:hidden"><Logo /></div>
        <span className="mb-5 flex size-11 items-center justify-center rounded-xl bg-brand-soft text-brand">{challenge ? <MailCheck className="size-5" /> : <KeyRound className="size-5" />}</span>
        <h2 className="text-2xl font-semibold tracking-tight">{challenge ? "Enter your code" : "Sign in to the console"}</h2>
        <p className="mt-2 text-sm leading-6 text-muted">
          {challenge ? "Step 2 of 2: the code proves you also hold your second e-mail address." : "Step 1 of 2: sign in with the Google account that holds your admin role. A code then goes to your second e-mail address."}
        </p>

        <div className="mt-7 space-y-5">
          {notice && !error && <Alert tone="warning">{notice}</Alert>}
          {error && <Alert tone="danger">{error}</Alert>}
          {challenge && credential
            ? <CodeStep challenge={challenge} credential={credential} onChallenge={setChallenge} onBack={back} onError={setError} />
            : <GoogleStep onChallenge={onGoogle} onError={setError} />}
        </div>

        <dl className="mt-8 space-y-2 rounded-xl border border-line bg-surface-2/60 p-4 text-xs">
          <div className="flex justify-between gap-4"><dt className="text-subtle">API endpoint</dt><dd className="font-mono text-fg">{API_BASE}</dd></div>
          <div className="flex justify-between gap-4"><dt className="text-subtle">Session</dt><dd className="text-right text-fg">This tab only, renews itself</dd></div>
        </dl>
        {DEV && <DevTokenSignIn />}
      </div>
    </main>
  </div>;
}
