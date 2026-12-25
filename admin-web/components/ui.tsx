"use client";

import { useEffect, useId, useRef, useState, type ButtonHTMLAttributes, type ComponentType, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { AlertTriangle, Check, CheckCircle2, Copy, Info, Loader2, Lock, X } from "lucide-react";
import { cn } from "@/lib/cn";

export type Tone = "neutral" | "brand" | "success" | "warning" | "danger" | "info";
type Icon = ComponentType<{ className?: string }>;

/* ---------- buttons ---------- */

const variants = {
  primary: "bg-brand text-brand-fg shadow-sm hover:bg-brand-hover",
  secondary: "border border-line-strong bg-surface text-fg shadow-sm hover:bg-surface-2",
  ghost: "text-muted hover:bg-surface-2 hover:text-fg",
  danger: "bg-danger text-white shadow-sm hover:opacity-90",
};
const sizes = { sm: "h-8 gap-1.5 px-3 text-[13px]", md: "h-9 gap-2 px-4 text-sm" };

export function Button({ variant = "primary", size = "md", loading, icon: IconComponent, className, children, disabled, ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: keyof typeof variants;
  size?: keyof typeof sizes;
  loading?: boolean;
  icon?: Icon;
}) {
  return <button
    type="button"
    disabled={disabled || loading}
    className={cn("inline-flex shrink-0 items-center justify-center rounded-lg font-medium whitespace-nowrap transition disabled:cursor-not-allowed disabled:opacity-50", variants[variant], sizes[size], className)}
    {...rest}
  >
    {loading ? <Loader2 className="size-4 animate-spin" /> : IconComponent && <IconComponent className="size-4" />}
    {children}
  </button>;
}

export function IconButton({ label, icon: IconComponent, className, ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { label: string; icon: Icon }) {
  return <button type="button" aria-label={label} title={label} className={cn("inline-flex size-8 items-center justify-center rounded-lg text-muted transition hover:bg-surface-2 hover:text-fg disabled:opacity-40", className)} {...rest}>
    <IconComponent className="size-4" />
  </button>;
}

/**
 * An (i) button that explains a feature in plain language.
 * Shows on hover and focus, toggles on click (touch). Rendered in a portal —
 * into the enclosing <dialog> when inside a modal, so it stays in the top layer.
 */
export function InfoTip({ text, className }: { text: ReactNode; className?: string }) {
  const [open, setOpen] = useState(false);
  const [pos, setPos] = useState<{ top: number; left: number; flip: boolean; container: Element | null } | null>(null);
  const btnRef = useRef<HTMLButtonElement>(null);
  const pinnedRef = useRef(false);
  const WIDTH = 288;

  const show = () => {
    const btn = btnRef.current;
    if (!btn) return;
    const rect = btn.getBoundingClientRect();
    let left = rect.left + rect.width / 2 - WIDTH / 2;
    left = Math.max(8, Math.min(left, window.innerWidth - WIDTH - 8));
    const flip = rect.bottom + 180 > window.innerHeight && rect.top > 200;
    setPos({ top: flip ? rect.top - 8 : rect.bottom + 8, left, flip, container: btn.closest("dialog") ?? document.body });
    setOpen(true);
  };
  const hide = () => { if (!pinnedRef.current) setOpen(false); };
  const close = () => { pinnedRef.current = false; setOpen(false); };

  const tip = open && pos ? createPortal(
    <div
      role="tooltip"
      className="fixed z-[100] w-72 rounded-xl border border-line bg-surface p-3.5 text-left text-[13px] leading-5 font-normal text-fg shadow-[var(--shadow-lg)]"
      style={{ top: pos.top, left: pos.left, transform: pos.flip ? "translateY(-100%)" : undefined }}
    >
      {text}
    </div>,
    pos.container ?? document.body,
  ) : null;

  return <>
    <button
      ref={btnRef}
      type="button"
      aria-label="What is this?"
      aria-expanded={open}
      className={cn("inline-flex size-4.5 shrink-0 cursor-help items-center justify-center rounded-full text-subtle transition hover:bg-brand-soft hover:text-brand focus-visible:outline-2 focus-visible:outline-brand", className)}
      onMouseEnter={show}
      onMouseLeave={hide}
      onFocus={show}
      onBlur={close}
      onClick={(event) => {
        event.preventDefault();
        event.stopPropagation();
        // Clicking pins the tip open — important because focus and hover may
        // already have opened it, so a naive toggle would close it instead.
        if (pinnedRef.current) close(); else { pinnedRef.current = true; show(); }
      }}
    >
      <Info className="size-3.5" />
    </button>
    {tip}
  </>;
}

/* ---------- surfaces ---------- */

export function Card({ children, className }: { children: ReactNode; className?: string }) {
  return <section className={cn("rounded-xl border border-line bg-surface shadow-[var(--shadow)]", className)}>{children}</section>;
}

export function CardHeader({ title, description, actions, icon: IconComponent, help }: { title: ReactNode; description?: ReactNode; actions?: ReactNode; icon?: Icon; help?: ReactNode }) {
  return <header className="flex flex-wrap items-start justify-between gap-3 border-b border-line px-5 py-4">
    <div className="flex min-w-0 items-start gap-3">
      {IconComponent && <span className="mt-0.5 rounded-lg bg-brand-soft p-2 text-brand"><IconComponent className="size-4" /></span>}
      <div className="min-w-0">
        <h2 className="flex items-center gap-1.5 text-[15px] font-semibold leading-6 text-fg">{title}{help && <InfoTip text={help} />}</h2>
        {description && <p className="mt-0.5 text-[13px] leading-5 text-muted">{description}</p>}
      </div>
    </div>
    {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
  </header>;
}

export function CardBody({ children, className }: { children: ReactNode; className?: string }) {
  return <div className={cn("p-5", className)}>{children}</div>;
}

export function PageHeader({ title, description, actions, badge, help }: { title: string; description?: string; actions?: ReactNode; badge?: ReactNode; help?: ReactNode }) {
  return <div className="mb-7 flex flex-wrap items-end justify-between gap-4">
    <div className="min-w-0">
      <div className="flex items-center gap-3">
        <h1 className="flex items-center gap-2 text-2xl font-semibold tracking-tight text-fg">{title}{help && <InfoTip text={help} className="mt-1" />}</h1>
        {badge}
      </div>
      {description && <p className="mt-1.5 max-w-2xl text-sm leading-6 text-muted">{description}</p>}
    </div>
    {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
  </div>;
}

export function Stat({ label, value, icon: IconComponent, tone = "brand", hint, loading, help }: { label: string; value: ReactNode; icon: Icon; tone?: Tone; hint?: string; loading?: boolean; help?: ReactNode }) {
  return <Card className="p-5">
    <div className="flex items-center justify-between">
      <p className="flex items-center gap-1.5 text-[13px] font-medium text-muted">{label}{help && <InfoTip text={help} />}</p>
      <span className={cn("tone-" + tone, "rounded-lg border p-2")}><IconComponent className="size-4" /></span>
    </div>
    {loading ? <Skeleton className="mt-3 h-8 w-20" /> : <p className="mt-3 text-3xl font-semibold tabular-nums tracking-tight text-fg">{value}</p>}
    {hint && <p className="mt-1 text-xs text-subtle">{hint}</p>}
  </Card>;
}

/* ---------- status ---------- */

export function Badge({ tone = "neutral", children, dot }: { tone?: Tone; children: ReactNode; dot?: boolean }) {
  return <span className={cn("tone-" + tone, "inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs font-medium whitespace-nowrap")}>
    {dot && <span className="size-1.5 rounded-full bg-current" />}
    {children}
  </span>;
}

const statusTones: Record<string, Tone> = {
  ACTIVE: "success", PUBLISHED: "success", VERIFIED: "success", REWARDED: "success", SUCCESS: "success", STABLE: "success", REGISTERED: "success",
  DRAFT: "neutral", INACTIVE: "neutral", UNPUBLISHED: "neutral", RETIRED: "neutral", ARCHIVED: "neutral", INTERNAL: "neutral", NONE: "neutral",
  PENDING: "warning", STAGED: "warning", BETA: "warning", EXPIRED: "warning", DUPLICATE: "warning", DENIED: "warning", TEST: "warning",
  FAILED: "danger", REJECTED: "danger", REVOKED: "danger", FAILURE: "danger",
  PRODUCTION: "info", FREE: "neutral", PREMIUM: "brand", REWARDED_AD: "info",
};

const statusMeanings: Record<string, string> = {
  ACTIVE: "In use. Users or the system can use this right now.",
  INACTIVE: "Exists but disabled. Nothing is deleted; reactivate it any time.",
  DRAFT: "Work in progress. Not visible to users or devices yet.",
  STAGED: "Checked and waiting. A second admin must approve it before it can go live.",
  PUBLISHED: "Live. Devices can download and use this version.",
  RETIRED: "No longer offered to new devices, but existing installs keep working.",
  REVOKED: "Withdrawn. Devices must stop using this version.",
  PENDING: "Requested but not finished. Waiting for the ad network or a second admin.",
  REWARDED: "Completed. The user received the reward.",
  FAILED: "Did not complete. See the details or audit log for the reason.",
  REJECTED: "A second admin reviewed this and refused it.",
  DENIED: "The action was blocked — usually a missing permission or a broken rule.",
  DUPLICATE: "Already recorded. The system ignored the repeated request.",
  EXPIRED: "Was valid once, but its time ran out.",
  VERIFIED: "Checked and confirmed correct.",
  TEST: "Test data from Google's AdMob test units. Never earns or spends real money.",
  PRODUCTION: "Real money. Live traffic from the published app.",
  FREE: "Anyone can use this at no cost.",
  PREMIUM: "Requires a paid plan.",
  REWARDED_AD: "Unlocked by watching a rewarded ad instead of paying.",
  SUCCESS: "The action completed.",
  FAILURE: "The action did not complete.",
  REGISTERED: "Recorded in the catalogue.",
  INTERNAL: "Visible only to staff accounts, never to end users.",
  STABLE: "The main release channel — all users.",
  BETA: "The early-access channel — users who opted in to test versions.",
  UNPUBLISHED: "Was live once, but has been taken offline.",
  ARCHIVED: "Kept for history. Hidden from normal use.",
  NONE: "Not set.",
};

export function StatusBadge({ value }: { value: string }) {
  const label = value.replace(/_/g, " ").toLowerCase().replace(/^\w/, (c) => c.toUpperCase());
  return <span title={statusMeanings[value]}>
    <Badge tone={statusTones[value] ?? "neutral"} dot>{label}</Badge>
  </span>;
}

const alertIcons = { neutral: Info, brand: Info, info: Info, success: CheckCircle2, warning: AlertTriangle, danger: AlertTriangle } as const;

export function Alert({ tone = "info", title, children, action }: { tone?: Tone; title?: string; children?: ReactNode; action?: ReactNode }) {
  const IconComponent = alertIcons[tone];
  return <div role={tone === "danger" ? "alert" : "status"} className={cn("tone-" + tone, "flex items-start gap-3 rounded-xl border p-4 text-sm")}>
    <IconComponent className="mt-0.5 size-4 shrink-0" />
    <div className="min-w-0 flex-1 leading-relaxed">
      {title && <p className="font-semibold">{title}</p>}
      {children && <div className={cn(title && "mt-0.5 opacity-90")}>{children}</div>}
    </div>
    {action}
  </div>;
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn("skeleton rounded-md", className)} aria-hidden />;
}

export function EmptyState({ icon: IconComponent, title, description, action }: { icon: Icon; title: string; description?: string; action?: ReactNode }) {
  return <div className="flex flex-col items-center px-6 py-12 text-center">
    <span className="rounded-full bg-surface-2 p-3 text-subtle"><IconComponent className="size-6" /></span>
    <p className="mt-4 text-sm font-semibold text-fg">{title}</p>
    {description && <p className="mt-1 max-w-sm text-[13px] leading-5 text-muted">{description}</p>}
    {action && <div className="mt-4">{action}</div>}
  </div>;
}

export function AccessDenied({ what }: { what: string }) {
  return <EmptyState icon={Lock} title="You do not have access" description={`Your admin role does not include permission to view ${what}. Ask a super admin to assign the matching role.`} />;
}

/* ---------- form controls ---------- */

export function Field({ label, hint, children, htmlFor, help }: { label: string; hint?: ReactNode; children: ReactNode; htmlFor?: string; help?: ReactNode }) {
  return <div className="block">
    {label && <label htmlFor={htmlFor} className="mb-1.5 flex items-center gap-1.5 text-[13px] font-medium text-fg">{label}{help && <InfoTip text={help} />}</label>}
    {children}
    {hint && <p className="mt-1.5 text-xs leading-4 text-subtle">{hint}</p>}
  </div>;
}

export function TextField({ label, hint, help, value, onChange, type = "text", placeholder, disabled, mono, autoComplete }: {
  label: string; hint?: ReactNode; help?: ReactNode; value: string | number; onChange: (value: string) => void; type?: string; placeholder?: string; disabled?: boolean; mono?: boolean; autoComplete?: string;
}) {
  const id = useId();
  return <Field label={label} hint={hint} help={help} htmlFor={id}>
    <input id={id} className={cn("field-control", mono && "font-mono text-[13px]")} type={type} value={value} placeholder={placeholder} disabled={disabled} autoComplete={autoComplete ?? "off"} onChange={(event) => onChange(event.target.value)} />
  </Field>;
}

export function NumberField({ label, hint, help, value, onChange, min = 0, max, disabled }: { label: string; hint?: ReactNode; help?: ReactNode; value: number; onChange: (value: number) => void; min?: number; max?: number; disabled?: boolean }) {
  const id = useId();
  return <Field label={label} hint={hint} help={help} htmlFor={id}>
    <input id={id} className="field-control tabular-nums" type="number" min={min} max={max} disabled={disabled} value={Number.isFinite(value) ? value : ""} onChange={(event) => onChange(event.target.value === "" ? 0 : Number(event.target.value))} />
  </Field>;
}

export function SelectField({ label, hint, help, value, onChange, options, disabled }: { label: string; hint?: ReactNode; help?: ReactNode; value: string; onChange: (value: string) => void; options: Array<string | { value: string; label: string }>; disabled?: boolean }) {
  const id = useId();
  return <Field label={label} hint={hint} help={help} htmlFor={id}>
    <select id={id} className="field-control appearance-none bg-[length:16px] bg-[right_0.65rem_center] bg-no-repeat pr-9" style={{ backgroundImage: "url(\"data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24' fill='none' stroke='%238390a3' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'%3E%3Cpath d='m6 9 6 6 6-6'/%3E%3C/svg%3E\")" }} value={value} disabled={disabled} onChange={(event) => onChange(event.target.value)}>
      {options.map((option) => typeof option === "string"
        ? <option key={option} value={option}>{option}</option>
        : <option key={option.value} value={option.value}>{option.label}</option>)}
    </select>
  </Field>;
}

export function TextArea({ label, hint, help, value, onChange, rows = 4, mono, invalid }: { label: string; hint?: ReactNode; help?: ReactNode; value: string; onChange: (value: string) => void; rows?: number; mono?: boolean; invalid?: boolean }) {
  const id = useId();
  return <Field label={label} hint={hint} help={help} htmlFor={id}>
    <textarea id={id} rows={rows} spellCheck={false} className={cn("field-control resize-y leading-relaxed", mono && "font-mono text-[12.5px]", invalid && "border-danger focus:border-danger focus:ring-danger/25")} value={value} onChange={(event) => onChange(event.target.value)} />
  </Field>;
}

/** A text/number input that saves on blur or Enter, and only when the value changed. */
export function CommitField({ label, help, value, onCommit, type = "text", disabled }: { label: string; help?: ReactNode; value: string | number; onCommit: (value: string) => void; type?: string; disabled?: boolean }) {
  const id = useId();
  return <Field label={label} help={help} htmlFor={id}>
    <input
      id={id}
      key={String(value)}
      className="field-control tabular-nums"
      type={type}
      min={type === "number" ? 0 : undefined}
      defaultValue={value}
      disabled={disabled}
      onBlur={(event) => { if (event.target.value !== String(value)) onCommit(event.target.value); }}
      onKeyDown={(event) => { if (event.key === "Enter") event.currentTarget.blur(); }}
    />
  </Field>;
}

export function Switch({ checked, onChange, label, disabled }: { checked: boolean; onChange: (value: boolean) => void; label: string; disabled?: boolean }) {
  return <button
    type="button"
    role="switch"
    aria-checked={checked}
    aria-label={label}
    disabled={disabled}
    onClick={() => onChange(!checked)}
    className={cn("relative inline-flex h-6 w-11 shrink-0 items-center rounded-full transition-colors disabled:cursor-not-allowed disabled:opacity-50", checked ? "bg-brand" : "bg-line-strong")}
  >
    <span className={cn("inline-block size-5 rounded-full bg-white shadow transition-transform", checked ? "translate-x-[22px]" : "translate-x-0.5")} />
  </button>;
}

export function SwitchRow({ label, description, help, checked, onChange, disabled }: { label: string; description?: string; help?: ReactNode; checked: boolean; onChange: (value: boolean) => void; disabled?: boolean }) {
  return <div className="flex items-center justify-between gap-4 rounded-xl border border-line bg-surface px-4 py-3">
    <div className="min-w-0">
      <p className="flex items-center gap-1.5 text-sm font-medium text-fg">{label}{help && <InfoTip text={help} />}</p>
      {description && <p className="mt-0.5 text-xs leading-4 text-muted">{description}</p>}
    </div>
    <Switch checked={checked} onChange={onChange} label={label} disabled={disabled} />
  </div>;
}

/* ---------- overlays ---------- */

export function Modal({ open, onClose, title, description, children, footer, size = "md" }: {
  open: boolean; onClose: () => void; title: string; description?: string; children: ReactNode; footer?: ReactNode; size?: "sm" | "md" | "lg";
}) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);
  const width = { sm: "max-w-md", md: "max-w-xl", lg: "max-w-3xl" }[size];
  return <dialog
    ref={ref}
    onClose={onClose}
    onClick={(event) => { if (event.target === ref.current) onClose(); }}
    className={cn("m-auto w-[calc(100%-2rem)] rounded-2xl border border-line bg-surface p-0 text-fg shadow-[var(--shadow-lg)] backdrop:bg-black/50 backdrop:backdrop-blur-[2px]", width)}
  >
    {open && <div className="flex max-h-[85vh] flex-col">
      <header className="flex items-start justify-between gap-4 border-b border-line px-6 py-4">
        <div>
          <h2 className="text-base font-semibold">{title}</h2>
          {description && <p className="mt-0.5 text-[13px] leading-5 text-muted">{description}</p>}
        </div>
        <IconButton label="Close" icon={X} onClick={onClose} />
      </header>
      <div className="overflow-y-auto px-6 py-5">{children}</div>
      {footer && <footer className="flex items-center justify-end gap-2 border-t border-line bg-surface-2/50 px-6 py-3.5">{footer}</footer>}
    </div>}
  </dialog>;
}

export function ConfirmDialog({ open, title, message, confirmLabel = "Confirm", tone = "primary", busy, onConfirm, onClose }: {
  open: boolean; title: string; message: ReactNode; confirmLabel?: string; tone?: "primary" | "danger"; busy?: boolean; onConfirm: () => void; onClose: () => void;
}) {
  return <Modal open={open} onClose={onClose} title={title} size="sm" footer={<>
    <Button variant="secondary" onClick={onClose}>Cancel</Button>
    <Button variant={tone} loading={busy} onClick={onConfirm}>{confirmLabel}</Button>
  </>}>
    <div className="text-sm leading-6 text-muted">{message}</div>
  </Modal>;
}

/* ---------- navigation within a page ---------- */

export function Tabs<T extends string>({ tabs, value, onChange }: { tabs: Array<{ id: T; label: string; count?: number }>; value: T; onChange: (id: T) => void }) {
  return <div role="tablist" className="mb-6 flex gap-1 overflow-x-auto border-b border-line">
    {tabs.map((tab) => <button
      key={tab.id}
      role="tab"
      aria-selected={tab.id === value}
      onClick={() => onChange(tab.id)}
      className={cn("-mb-px flex items-center gap-2 border-b-2 px-3.5 py-2.5 text-sm font-medium whitespace-nowrap transition", tab.id === value ? "border-brand text-fg" : "border-transparent text-muted hover:text-fg")}
    >
      {tab.label}
      {tab.count !== undefined && <span className="rounded-full bg-surface-2 px-1.5 py-0.5 text-[11px] tabular-nums text-muted">{tab.count}</span>}
    </button>)}
  </div>;
}

/* ---------- data display ---------- */

export function Table({ head, children, empty }: { head: Array<string | { label: string; className?: string; help?: ReactNode }>; children: ReactNode; empty?: ReactNode }) {
  return <div className="overflow-x-auto">
    <table className="w-full text-left text-sm">
      <thead>
        <tr className="border-b border-line text-xs font-medium tracking-wide text-subtle uppercase">
          {head.map((cell) => {
            const label = typeof cell === "string" ? cell : cell.label;
            const help = typeof cell === "string" ? undefined : cell.help;
            return <th key={label} className={cn("px-5 py-3 font-medium whitespace-nowrap", typeof cell !== "string" && cell.className)}>
              <span className="inline-flex items-center gap-1.5">{label}{help && <InfoTip text={help} />}</span>
            </th>;
          })}
        </tr>
      </thead>
      <tbody className="divide-y divide-line">{children}</tbody>
    </table>
    {empty}
  </div>;
}

export function Td({ children, className, mono }: { children?: ReactNode; className?: string; mono?: boolean }) {
  return <td className={cn("px-5 py-3 align-middle text-fg", mono && "font-mono text-[13px]", className)}>{children}</td>;
}

export function Code({ children }: { children: ReactNode }) {
  return <code className="rounded-md bg-surface-2 px-1.5 py-0.5 font-mono text-[12.5px] text-fg">{children}</code>;
}

export function Definition({ items }: { items: Array<[string, ReactNode]> }) {
  return <dl className="grid gap-x-6 gap-y-3.5 sm:grid-cols-2">
    {items.map(([term, detail]) => <div key={term} className="min-w-0">
      <dt className="text-xs font-medium tracking-wide text-subtle uppercase">{term}</dt>
      <dd className="mt-1 text-sm break-words text-fg">{detail || "—"}</dd>
    </div>)}
  </dl>;
}

export function CopyButton({ value, label = "Copy" }: { value: string; label?: string }) {
  const [copied, setCopied] = useState(false);
  return <Button variant="ghost" size="sm" icon={copied ? Check : Copy} onClick={() => {
    void navigator.clipboard.writeText(value).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  }}>{copied ? "Copied" : label}</Button>;
}

export function Spinner({ label = "Loading" }: { label?: string }) {
  return <div className="flex items-center justify-center gap-2 py-10 text-sm text-muted" role="status"><Loader2 className="size-4 animate-spin" />{label}</div>;
}
