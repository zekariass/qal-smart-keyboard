"use client";

import { useState } from "react";
import { Braces, CheckCircle2, Palette, Plus, RefreshCw, Save, Sparkles, XCircle } from "lucide-react";
import { Async } from "@/components/query";
import { manifestTokens, ThemePreview } from "@/components/theme-preview";
import { Alert, Badge, Button, Card, CardBody, CardHeader, EmptyState, InfoTip, NumberField, PageHeader, SelectField, Skeleton, StatusBadge, SwitchRow, Tabs, TextArea, TextField } from "@/components/ui";
import type { Row } from "@/lib/api";
import { ApiError } from "@/lib/api";
import { csv, list, num, str, yes } from "@/lib/data";
import { cn } from "@/lib/cn";
import emptyThemeManifest from "@/lib/empty-theme-manifest.json";
import { useAction, useQuery } from "@/lib/hooks";

const templateManifest = JSON.stringify(emptyThemeManifest, null, 2);
const emptyTheme: Row = { themeId: "", name: "", description: "", displayOrder: 100, accessType: "REWARDED_AD", publicationStatus: "DRAFT", supportedLanguages: "", supportedLayouts: "", manifest: templateManifest };
const defaultReward: Row = { enabled: false, permanent: true, durationSeconds: 86400, repeatActivation: true, dailyLimit: 1, cooldownSeconds: 300, active: true, adUnitProfileCode: "" };

function fromTheme(theme: Row): Row {
  return {
    themeId: str(theme, "theme_key"), name: str(theme, "display_name"), description: str(theme, "description"), displayOrder: num(theme, "display_order", 100),
    accessType: str(theme, "access_type", "REWARDED_AD"), publicationStatus: str(theme, "publication_status", "DRAFT"),
    supportedLanguages: list(theme, "supported_languages").join(", "), supportedLayouts: list(theme, "supported_layouts").join(", "),
    manifest: JSON.stringify(theme.manifest ?? {}, null, 2),
  };
}

function manifestStatus(text: string): { ok: boolean; message: string } {
  try {
    const parsed: unknown = JSON.parse(text);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) return { ok: false, message: "The manifest must be a JSON object" };
    if (!manifestTokens(text)) return { ok: false, message: "Missing a \"tokens\" object" };
    return { ok: true, message: "Valid JSON with tokens" };
  } catch (cause) {
    return { ok: false, message: cause instanceof Error ? cause.message : "Invalid JSON" };
  }
}

function RewardForm({ themeId, initial, profiles }: { themeId: string; initial: Row; profiles: Row[] }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState<Row>(initial);
  const set = (patch: Row) => setForm((current) => ({ ...current, ...patch }));
  return <div className="space-y-4">
    <div className="grid gap-3 sm:grid-cols-2">
      <SwitchRow label="Rewarded unlock enabled" help="Whether users may unlock this theme by watching an ad at all. When off, this theme is purchase-only (or free, depending on its access type) — even if the global theme-rewards switch is on." checked={yes(form, "enabled")} onChange={(value) => set({ enabled: value })} />
      <SwitchRow label="Permanent unlock" description="Off makes the unlock temporary." help="ON: once unlocked, the user keeps the theme forever. OFF: the unlock expires after the duration below — useful for 'try before you buy' or recurring ad revenue." checked={yes(form, "permanent")} onChange={(value) => set({ permanent: value })} />
      <SwitchRow label="Repeat activation" description="Watching again extends a temporary unlock." help="Only matters for temporary unlocks. When on, a user whose unlock is about to expire can watch another ad to extend it. When off, an expired unlock is simply gone." checked={yes(form, "repeatActivation")} onChange={(value) => set({ repeatActivation: value })} />
      <SwitchRow label="Configuration active" help="A second gate so you can draft changes safely. The whole configuration is ignored while inactive, even when individual switches are on." checked={yes(form, "active")} onChange={(value) => set({ active: value })} />
    </div>
    <div className="grid gap-4 sm:grid-cols-2">
      <NumberField label="Temporary duration (seconds)" help="How long a temporary unlock lasts. 86400 is one day, 604800 is one week. Only used when permanent unlock is off." min={1} value={num(form, "durationSeconds", 86400)} disabled={yes(form, "permanent")} onChange={(value) => set({ durationSeconds: value })} hint="86400 is one day." />
      <SelectField label="Ad-unit profile" help="Which AdMob unit serves the unlock ad for this theme. Profiles are managed on the Advertising screen." value={str(form, "adUnitProfileCode")} onChange={(value) => set({ adUnitProfileCode: value })}
        options={[{ value: "", label: "Choose a profile…" }, ...profiles.map((profile) => ({ value: str(profile, "profile_code"), label: str(profile, "profile_code") }))]} />
      <NumberField label="Daily limit" help="How many times per day one user may unlock (or extend) this theme by watching ads." value={num(form, "dailyLimit", 1)} onChange={(value) => set({ dailyLimit: value })} />
      <NumberField label="Cooldown (seconds)" help="Minimum wait between two unlock views for this theme." value={num(form, "cooldownSeconds", 300)} onChange={(value) => set({ cooldownSeconds: value })} />
    </div>
    <div className="flex justify-end"><Button icon={Save} loading={busy} onClick={() => void run((call) => call(`/admin/v1/themes/${themeId}/reward-config`, "PUT", form), "Reward configuration saved")}>Save reward configuration</Button></div>
  </div>;
}

function RewardConfig({ themeId, profiles }: { themeId: string; profiles: Row[] }) {
  const config = useQuery<Row | null>(`/admin/v1/themes/${themeId}/reward-config`);
  if (config.loading) return <Skeleton className="h-48 w-full" />;
  if (config.error && !(config.error instanceof ApiError && config.error.status === 404)) {
    return <Alert tone="danger" title="Could not load the reward configuration">{config.error.message}</Alert>;
  }
  const data = config.data;
  const initial: Row = data ? {
    enabled: yes(data, "enabled"), permanent: str(data, "reward_duration_type", "PERMANENT") === "PERMANENT", durationSeconds: num(data, "duration_seconds", 86400),
    repeatActivation: yes(data, "repeat_activation"), dailyLimit: num(data, "daily_limit", 1), cooldownSeconds: num(data, "cooldown_seconds", 300),
    active: yes(data, "active"), adUnitProfileCode: str(data, "ad_unit_profile_code"),
  } : defaultReward;
  return <RewardForm themeId={themeId} initial={initial} profiles={profiles} />;
}

type EditorTab = "details" | "manifest" | "reward";

function Editor({ initial, isNew, profiles, onSaved }: { initial: Row; isNew: boolean; profiles: Row[]; onSaved: (themeId: string) => void }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState<Row>(initial);
  const [tab, setTab] = useState<EditorTab>("details");
  const set = (patch: Row) => setForm((current) => ({ ...current, ...patch }));

  const themeId = str(form, "themeId").trim();
  const manifest = str(form, "manifest");
  const status = manifestStatus(manifest);
  const tokens = manifestTokens(manifest);
  const idValid = /^[a-z][a-z0-9_]{0,39}$/.test(themeId);
  const published = str(form, "publicationStatus") === "PUBLISHED";

  function body(): Row {
    return {
      themeId, name: str(form, "name").trim(), description: str(form, "description"), manifest: JSON.parse(manifest) as Row,
      displayOrder: num(form, "displayOrder", 100), supportedLanguages: csv(str(form, "supportedLanguages")), supportedLayouts: csv(str(form, "supportedLayouts")),
      accessType: str(form, "accessType", "REWARDED_AD"), publicationStatus: str(form, "publicationStatus", "DRAFT"),
    };
  }

  async function save() {
    const payload = body();
    const result = await run((call) => isNew ? call("/admin/v1/themes", "POST", payload) : call(`/admin/v1/themes/${themeId}`, "PATCH", payload), isNew ? "Theme created" : "Theme saved");
    if (result.ok) onSaved(themeId);
  }

  async function togglePublish() {
    const next = published ? "UNPUBLISHED" : "PUBLISHED";
    const result = await run((call) => call(`/admin/v1/themes/${themeId}`, "PATCH", { publicationStatus: next }), published ? "Theme unpublished" : "Theme published");
    if (result.ok) onSaved(themeId);
  }

  const tabs: Array<{ id: EditorTab; label: string }> = [{ id: "details", label: "Details" }, { id: "manifest", label: "Manifest" }];
  if (!isNew && str(form, "accessType") === "REWARDED_AD") tabs.push({ id: "reward", label: "Rewarded access" });

  return <Card>
    <CardHeader icon={Palette} title={isNew ? "New theme" : str(form, "name") || themeId}
      help="Everything about one theme: its identity and audience (Details), its visual design (Manifest), and how ads can unlock it (Rewarded access). Saving does not affect users until the theme is published."
      description={isNew ? "Create a draft, preview it, then publish when ready." : <span className="font-mono text-xs">{themeId}</span>}
      actions={<>
        {!isNew && <Button variant="secondary" loading={busy} onClick={() => void togglePublish()}>{published ? "Unpublish" : "Publish"}</Button>}
        <Button icon={Save} loading={busy} disabled={!status.ok || !str(form, "name").trim() || (isNew && !idValid)} onClick={() => void save()}>{isNew ? "Create theme" : "Save changes"}</Button>
      </>} />
    <CardBody>
      <div className="grid gap-6 xl:grid-cols-[1fr_300px]">
        <div className="min-w-0">
          <Tabs value={tab} onChange={setTab} tabs={tabs} />
          {tab === "details" && <div className="grid gap-4 sm:grid-cols-2">
            <TextField label="Stable theme id" help="The permanent identifier users' devices and the API use for this theme. It appears in analytics and support tickets, so pick something readable. It can never be changed — deleting and recreating is the only way to rename." mono value={str(form, "themeId")} disabled={!isNew} onChange={(value) => set({ themeId: value })}
              hint={isNew ? (themeId && !idValid ? "Start with a lowercase letter; use a–z, 0–9 and underscores (max 40)." : "Cannot be changed after creation.") : "Cannot be changed after creation."} />
            <TextField label="Display name" help="The name users see in the theme picker inside the keyboard app." value={str(form, "name")} onChange={(value) => set({ name: value })} />
            <SelectField label="Access type" help="How users get this theme. FREE: everyone can use it. PREMIUM: only paying subscribers. REWARDED_AD: free users can unlock it by watching an ad — configure the details in the Rewarded access tab." value={str(form, "accessType", "REWARDED_AD")} options={[{ value: "FREE", label: "Free" }, { value: "PREMIUM", label: "Premium" }, { value: "REWARDED_AD", label: "Rewarded ad" }]} onChange={(value) => set({ accessType: value })} />
            <SelectField label="Publication status" help="DRAFT: invisible to users while you work on it. PUBLISHED: live in the app. UNPUBLISHED: taken offline but kept. ARCHIVED: hidden from normal use, kept for history." value={str(form, "publicationStatus", "DRAFT")} options={["DRAFT", "PUBLISHED", "UNPUBLISHED", "ARCHIVED"]} onChange={(value) => set({ publicationStatus: value })} />
            <NumberField label="Display order" help="Position in the app's theme picker. Lower numbers appear first. Use gaps (10, 20, 30…) so you can insert themes later without renumbering everything." value={num(form, "displayOrder", 100)} onChange={(value) => set({ displayOrder: value })} hint="Lower numbers appear first." />
            <div />
            <TextField label="Languages" help="Restrict this theme to users writing in these languages (ISO codes like am for Amharic, ti for Tigrinya). Leave empty to offer it to everyone." mono value={str(form, "supportedLanguages")} onChange={(value) => set({ supportedLanguages: value })} placeholder="am, ti, om, en" hint="Comma-separated. Leave empty for all." />
            <TextField label="Layouts" help="Restrict this theme to certain keyboard layouts, e.g. only the fidel (Ge'ez script) layout. Leave empty for every layout." mono value={str(form, "supportedLayouts")} onChange={(value) => set({ supportedLayouts: value })} placeholder="qwerty, fidel" hint="Comma-separated. Leave empty for all." />
            <div className="sm:col-span-2"><TextArea label="Description" help="Shown in the app under the theme name. A sentence about the mood or inspiration works well." rows={3} value={str(form, "description")} onChange={(value) => set({ description: value })} /></div>
          </div>}
          {tab === "manifest" && <div className="space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className={cn("inline-flex items-center gap-1.5 text-[13px]", status.ok ? "text-success" : "text-danger")}>
                {status.ok ? <CheckCircle2 className="size-4" /> : <XCircle className="size-4" />}{status.message}
              </span>
              <div className="flex gap-2">
                <Button size="sm" variant="secondary" icon={Braces} disabled={!status.ok} onClick={() => set({ manifest: JSON.stringify(JSON.parse(manifest), null, 2) })}>Format</Button>
                <Button size="sm" variant="ghost" onClick={() => set({ manifest: templateManifest })}>Reset to template</Button>
              </div>
            </div>
            <TextArea label="Manifest JSON" help="The theme's design tokens: colours and shapes for keys, background and text. The live preview on the right updates as you type, so experiment freely — nothing reaches users until you save and publish. Colours are 8-digit hex (AARRGGBB — the first two digits are opacity)." rows={20} mono invalid={!status.ok} value={manifest} onChange={(value) => set({ manifest: value })}
              hint="Only declarative colour and shape tokens are accepted (colours are AARRGGBB hex). The Android keyboard validates the same schema before rendering." />
          </div>}
          {tab === "reward" && <RewardConfig themeId={themeId} profiles={profiles} />}
        </div>

        <aside className="xl:sticky xl:top-24 xl:self-start">
          <p className="mb-2 flex items-center gap-1.5 text-[13px] font-medium text-fg"><Sparkles className="size-3.5 text-brand" />Live preview<InfoTip text="An approximation of how the keyboard will look with the current manifest, updated as you type. It is a guide, not pixel-perfect — always check on a real device before publishing." /></p>
          {tokens ? <ThemePreview tokens={tokens} /> : <div className="rounded-xl border border-dashed border-danger/40 p-6 text-center text-[13px] text-danger">The manifest is invalid, so there is nothing to preview.</div>}
          <div className="mt-3 flex flex-wrap items-center gap-2">
            <StatusBadge value={str(form, "publicationStatus", "DRAFT")} />
            <StatusBadge value={str(form, "accessType", "REWARDED_AD")} />
          </div>
        </aside>
      </div>
    </CardBody>
  </Card>;
}

export default function ThemesPage() {
  const themes = useQuery<Row[]>("/admin/v1/themes");
  const profiles = useQuery<Row[]>("/admin/v1/advertising/ad-unit-profiles");
  const [selected, setSelected] = useState<string | null>(null);

  const current = selected && selected !== "new" ? themes.data?.find((theme) => str(theme, "theme_key") === selected) : undefined;

  function select(key: string) {
    setSelected(key);
    if (window.matchMedia("(max-width: 1023px)").matches) requestAnimationFrame(() => document.getElementById("theme-editor")?.scrollIntoView({ behavior: "smooth" }));
  }

  return <>
    <PageHeader title="Themes" help="Themes change how the keyboard looks — colours, key shapes, backgrounds. Because they live on the server, you can create, edit and publish them here and every user's app updates without an app-store release. Nothing is visible to users until you publish."
      description="Backend-driven keyboard themes. Edit colours, control who can unlock a theme, and publish without shipping an app update."
      actions={<><Button variant="secondary" icon={RefreshCw} onClick={themes.reload}>Refresh</Button><Button icon={Plus} onClick={() => setSelected("new")}>New theme</Button></>} />

    <div className="grid gap-6 lg:grid-cols-[320px_1fr]">
      <Card className="self-start">
        <CardHeader title="Catalogue" help="Every theme in the system, with a thumbnail. Select one to edit it on the right. The badges show whether it is live and who can use it — free, premium or ad-unlock." description={themes.data ? `${themes.data.length} theme${themes.data.length === 1 ? "" : "s"}` : undefined} />
        <Async query={themes} what="themes">{(rows) => rows.length === 0
          ? <EmptyState icon={Palette} title="No themes yet" description="Create the first theme to get started." />
          : <ul className="max-h-[70vh] space-y-1.5 overflow-y-auto p-3">{rows.map((theme) => {
            const key = str(theme, "theme_key");
            const tokens = theme.manifest ? manifestTokens(JSON.stringify(theme.manifest)) : null;
            return <li key={key}>
              <button onClick={() => select(key)} className={cn("flex w-full items-center gap-3 rounded-lg border p-2.5 text-left transition", selected === key ? "border-brand bg-brand-soft" : "border-transparent hover:bg-surface-2")}>
                <div className="w-20 shrink-0">{tokens ? <ThemePreview tokens={tokens} compact /> : <div className="h-14 rounded-md bg-surface-2" />}</div>
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-medium text-fg">{str(theme, "display_name")}</p>
                  <p className="truncate font-mono text-[11px] text-subtle">{key}</p>
                  <div className="mt-1.5 flex flex-wrap gap-1"><StatusBadge value={str(theme, "publication_status", "DRAFT")} />{str(theme, "access_type") !== "FREE" && <Badge tone={str(theme, "access_type") === "PREMIUM" ? "brand" : "info"}>{str(theme, "access_type") === "PREMIUM" ? "Premium" : "Ad"}</Badge>}</div>
                </div>
              </button>
            </li>;
          })}</ul>}
        </Async>
      </Card>

      <div id="theme-editor" className="min-w-0 scroll-mt-24">
        {selected && selected !== "new" && !current && <Card><div className="space-y-3 p-5"><Skeleton className="h-6 w-48" /><Skeleton className="h-64 w-full" /></div></Card>}
        {selected === "new" && <Editor key="new" isNew initial={emptyTheme} profiles={profiles.data ?? []} onSaved={(id) => { themes.reload(); setSelected(id); }} />}
        {current && <Editor key={`${str(current, "theme_key")}:${str(current, "updated_at")}:${str(current, "publication_status")}`} isNew={false} initial={fromTheme(current)} profiles={profiles.data ?? []} onSaved={() => themes.reload()} />}
        {!selected && <Card><EmptyState icon={Palette} title="Select a theme to edit" description="Pick a theme from the catalogue, or create a new one. A live keyboard preview updates as you edit the manifest." action={<Button icon={Plus} onClick={() => setSelected("new")}>New theme</Button>} /></Card>}
      </div>
    </div>
  </>;
}
