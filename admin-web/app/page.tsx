"use client";

import { useState, useSyncExternalStore } from "react";
import emptyThemeManifest from "./empty-theme-manifest.json";

const base = (process.env.NEXT_PUBLIC_QAL_API_BASE_URL ?? "http://localhost:8081").replace(/\/$/, "");

// The admin bearer token lives only as long as the browser tab (sessionStorage), never in persistent storage.
const TOKEN_KEY = "qalAdminToken";
const tokenListeners = new Set<() => void>();
function subscribeToken(listener: () => void) {
  tokenListeners.add(listener);
  return () => { tokenListeners.delete(listener); };
}
function readToken() {
  return sessionStorage.getItem(TOKEN_KEY) ?? "";
}
function saveToken(value: string) {
  sessionStorage.setItem(TOKEN_KEY, value);
  localStorage.removeItem(TOKEN_KEY); // left by earlier versions
  tokenListeners.forEach((listener) => listener());
}

type JsonValue = string | number | boolean | null | undefined | JsonValue[] | { [key: string]: JsonValue };
type Row = Record<string, JsonValue>;

async function api<T>(token: string, path: string, method = "GET", body?: Row): Promise<T> {
  const response = await fetch(base + path, {
    method,
    cache: "no-store",
    body: body && JSON.stringify(body),
    headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
  });
  const text = await response.text();
  const data: unknown = text ? JSON.parse(text) : null;
  if (!response.ok) {
    const problem = data as { title?: string; detail?: string } | null;
    throw new Error(problem?.title || problem?.detail || String(response.status));
  }
  return data as T;
}

function str(row: Row | null, key: string, fallback = ""): string {
  const value = row?.[key];
  return typeof value === "string" ? value : typeof value === "number" ? String(value) : fallback;
}

function num(row: Row | null, key: string, fallback = 0): number {
  const value = row?.[key];
  return typeof value === "number" ? value : typeof value === "string" && value !== "" ? Number(value) : fallback;
}

function yes(row: Row | null, key: string): boolean {
  return row?.[key] === true;
}

function csv(value: string): string[] {
  return value.split(",").map((part) => part.trim()).filter(Boolean);
}

const input = "w-full rounded border border-zinc-700 bg-zinc-950 px-2 py-1 text-sm";
const button = "rounded bg-violet-700 px-3 py-1 text-sm font-medium hover:bg-violet-600 disabled:opacity-50";
const subtleButton = "rounded bg-zinc-700 px-3 py-1 text-sm hover:bg-zinc-600";

function Field({ label, value, onChange, type = "text" }: {
  label: string;
  value: string | number;
  onChange: (value: string) => void;
  type?: string;
}) {
  return <label className="block text-xs text-zinc-400">{label}
    <input className={`${input} mt-1`} type={type} value={value} onChange={(event) => onChange(event.target.value)} />
  </label>;
}


function CommitField({ label, value, onCommit, type = "text" }: {
  label: string;
  value: string | number;
  onCommit: (value: string) => void;
  type?: string;
}) {
  return <label className="block text-xs text-zinc-400">{label}
    <input className={`${input} mt-1`} type={type} defaultValue={value} onBlur={(event) => {
      if (event.target.value !== String(value)) onCommit(event.target.value);
    }} />
  </label>;
}

function Check({ label, checked, onChange }: { label: string; checked: boolean; onChange: (value: boolean) => void }) {
  return <label className="flex items-center justify-between rounded border border-zinc-800 p-2 text-sm">
    <span>{label}</span><input type="checkbox" checked={checked} onChange={(event) => onChange(event.target.checked)} />
  </label>;
}

function parseManifest(text: string): Row {
  const parsed: unknown = JSON.parse(text);
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) throw new Error("Manifest must be a JSON object");
  return parsed as Row;
}

function manifestTokens(text: string): Record<string, JsonValue> | null {
  try {
    const manifest = parseManifest(text);
    const tokens = manifest.tokens;
    return typeof tokens === "object" && tokens !== null && !Array.isArray(tokens) ? tokens as Record<string, JsonValue> : null;
  } catch {
    return null;
  }
}

function ThemePreview({ manifestText }: { manifestText: string }) {
  const tokens = manifestTokens(manifestText);
  if (!tokens) return <div className="rounded border border-red-900 bg-red-950/40 p-3 text-sm text-red-300">Invalid or incomplete manifest JSON</div>;
  const color = (key: string, fallback: string) => {
    const value = tokens[key];
    return typeof value === "string" && /^[0-9a-fA-F]{8}$/.test(value) ? `#${value.slice(2)}` : fallback;
  };
  const keyColor = color("key", "#333333");
  const background = `linear-gradient(${color("bgTop", "#111111")}, ${color("bgBottom", "#000000")})`;
  return <div className="rounded-xl border border-zinc-800 p-3" style={{ background }}>
    <div className="mb-2 flex items-center gap-2 rounded p-2" style={{ backgroundColor: color("stripBg", "#222222"), color: color("stripText", "#eeeeee") }}>
      <span className="text-xs">suggestions</span><span className="ml-auto text-xs">⌨</span>
    </div>
    {[0, 1, 2].map((row) => <div className="mt-1 flex gap-1" key={row}>
      {Array.from({ length: row === 1 ? 8 : 9 }, (_, index) => <div className="h-8 flex-1 rounded text-center text-xs leading-8" key={index}
        style={{ backgroundColor: keyColor, color: color("keyText", "#ffffff"), border: `1px solid ${color("border", "#555555")}` }}>q</div>)}
    </div>)}
    <div className="mt-2 text-xs" style={{ color: color("hintText", "#aaaaaa") }}>Manifest schema-version 1 preview</div>
  </div>;
}

export default function Home() {
  // The server snapshot is empty, so the prerendered page and the first client render agree.
  const token = useSyncExternalStore(subscribeToken, readToken, () => "");
  const [settings, setSettings] = useState<Row | null>(null);
  const [placements, setPlacements] = useState<Row[]>([]);
  const [rules, setRules] = useState<Row[]>([]);
  const [regions, setRegions] = useState<Row[]>([]);
  const [adUnits, setAdUnits] = useState<Row[]>([]);
  const [themes, setThemes] = useState<Row[]>([]);
  const [transactions, setTransactions] = useState<Row[]>([]);
  const [overview, setOverview] = useState<Row | null>(null);
  const [audit, setAudit] = useState<Row[]>([]);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const emptyTheme: Row = {
    themeId: "", name: "", description: "", displayOrder: 100, accessType: "REWARDED_AD", publicationStatus: "DRAFT",
    supportedLanguages: "", supportedLayouts: "", manifest: JSON.stringify(emptyThemeManifest, null, 2),
  };
  const [themeForm, setThemeForm] = useState<Row>(emptyTheme);
  const [themeMode, setThemeMode] = useState<"new" | "edit">("new");
  const [rewardForm, setRewardForm] = useState<Row>({ enabled: true, permanent: true, durationSeconds: 86400, repeatActivation: true, dailyLimit: 1, cooldownSeconds: 300, active: true, adUnitProfileCode: "" });
  const [ruleForm, setRuleForm] = useState<Row>({ scope: "GLOBAL", key: "", credits: 1, dailyLimit: 5, cooldownSeconds: 300, active: true, adUnitProfileCode: "" });
  const [regionForm, setRegionForm] = useState<Row>({ regionCode: "", displayName: "", priority: 0, active: true, countries: "" });
  const [adUnitForm, setAdUnitForm] = useState<Row>({ profileCode: "", platform: "ANDROID", adUnitId: "", environment: "TEST", expectedRewardItem: "credits", expectedRewardAmount: 1, status: "ACTIVE", minAppVersion: "", notes: "" });
  const [adUnitMode, setAdUnitMode] = useState<"new" | "edit">("new");

  async function load(activeToken = token) {
    if (!activeToken) return;
    try {
      const [s, p, r, g, units, th, tx, o, a] = await Promise.all([
        api<Row>(activeToken, "/admin/v1/advertising/settings"), api<Row[]>(activeToken, "/admin/v1/advertising/placements"),
        api<Row[]>(activeToken, "/admin/v1/advertising/reward-rules"), api<Row[]>(activeToken, "/admin/v1/advertising/reward-regions"),
        api<Row[]>(activeToken, "/admin/v1/advertising/ad-unit-profiles"), api<Row[]>(activeToken, "/admin/v1/themes"),
        api<Row[]>(activeToken, "/admin/v1/advertising/reward-transactions"), api<Row>(activeToken, "/admin/v1/advertising/overview"),
        api<Row[]>(activeToken, "/admin/v1/monetization/audit-events"),
      ]);
      setSettings(s); setPlacements(p); setRules(r); setRegions(g); setAdUnits(units); setThemes(th); setTransactions(tx); setOverview(o); setAudit(a);
      setError("");
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Request failed");
    }
  }

  async function run(action: Promise<unknown>, message: string) {
    try {
      await action;
      setNotice(message);
      setError("");
      await load();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Save failed");
      setNotice("");
    }
  }

  const settingKeys: Array<[string, string, string]> = [
    ["ads_enabled", "Advertisements", "adsEnabled"],
    ["rewarded_ads_enabled", "Rewarded advertisements", "rewardedAdsEnabled"],
    ["credit_rewards_enabled", "Credit rewards", "creditRewardsEnabled"],
    ["theme_rewards_enabled", "Theme rewards", "themeRewardsEnabled"],
    ["android_enabled", "Android advertising", "androidEnabled"],
    ["premium_theme_access_enabled", "Premium rewarded-theme access", "premiumThemeAccessEnabled"],
  ];

  function selectTheme(theme: Row) {
    setThemeMode("edit");
    setThemeForm({
      themeId: str(theme, "theme_key"),
      name: str(theme, "display_name"),
      description: str(theme, "description"),
      displayOrder: num(theme, "display_order", 100),
      accessType: str(theme, "access_type", "REWARDED_AD"),
      publicationStatus: str(theme, "publication_status", "DRAFT"),
      supportedLanguages: Array.isArray(theme.supported_languages) ? theme.supported_languages.join(",") : "",
      supportedLayouts: Array.isArray(theme.supported_layouts) ? theme.supported_layouts.join(",") : "",
      manifest: JSON.stringify(theme.manifest ?? {}, null, 2),
    });
    api<Row | null>(token, `/admin/v1/themes/${str(theme, "theme_key")}/reward-config`).then((config) => setRewardForm({
      enabled: yes(config, "enabled"),
      permanent: str(config, "reward_duration_type", "PERMANENT") === "PERMANENT",
      durationSeconds: num(config, "duration_seconds", 86400),
      repeatActivation: yes(config, "repeat_activation"),
      dailyLimit: num(config, "daily_limit", 1),
      cooldownSeconds: num(config, "cooldown_seconds", 300),
      active: yes(config, "active"),
      adUnitProfileCode: str(config, "ad_unit_profile_code"),
    })).catch(() => setRewardForm({
      enabled: false, permanent: true, durationSeconds: 86400, repeatActivation: true,
      dailyLimit: 1, cooldownSeconds: 300, active: true, adUnitProfileCode: "",
    }));
  }

  async function saveTheme() {
    try {
      const body: Row = {
        themeId: str(themeForm, "themeId").trim(),
        name: str(themeForm, "name").trim(),
        description: str(themeForm, "description"),
        manifest: parseManifest(str(themeForm, "manifest")),
        displayOrder: num(themeForm, "displayOrder", 100),
        supportedLanguages: csv(str(themeForm, "supportedLanguages")),
        supportedLayouts: csv(str(themeForm, "supportedLayouts")),
        accessType: str(themeForm, "accessType", "REWARDED_AD"),
        publicationStatus: str(themeForm, "publicationStatus", "DRAFT"),
      };
      if (!body.themeId || !body.name) throw new Error("Theme id and name are required");
      await run(themeMode === "new"
        ? api(token, "/admin/v1/themes", "POST", body)
        : api(token, `/admin/v1/themes/${body.themeId}`, "PATCH", body), "Theme saved");
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Invalid theme");
    }
  }

  function saveRewardConfig() {
    const themeId = str(themeForm, "themeId");
    if (!themeId || themeMode === "new") {
      setError("Select an existing theme before saving its reward configuration");
      return;
    }
    void run(api(token, `/admin/v1/themes/${themeId}/reward-config`, "PUT", rewardForm), "Theme reward configuration saved");
  }

  function saveRule() {
    const scope = str(ruleForm, "scope", "GLOBAL");
    const key = str(ruleForm, "key").trim().toUpperCase();
    const path = scope === "GLOBAL" ? "/admin/v1/advertising/reward-rules/default"
      : scope === "COUNTRY" ? `/admin/v1/advertising/reward-rules/countries/${key}`
        : `/admin/v1/advertising/reward-rules/regions/${key}`;
    const body: Row = {
      credits: num(ruleForm, "credits", 1), dailyLimit: num(ruleForm, "dailyLimit", 0),
      cooldownSeconds: num(ruleForm, "cooldownSeconds", 0), active: yes(ruleForm, "active"),
      adUnitProfileCode: str(ruleForm, "adUnitProfileCode"),
    };
    void run(api(token, path, "PUT", body), "Reward rule saved");
  }

  function saveRegion() {
    const code = str(regionForm, "regionCode").trim().toUpperCase();
    const body: Row = {
      regionCode: code, displayName: str(regionForm, "displayName"), priority: num(regionForm, "priority"),
      active: yes(regionForm, "active"), countries: csv(str(regionForm, "countries").toUpperCase()),
    };
    const exists = regions.some((region) => str(region, "region_code") === code);
    void run(api(token, exists ? `/admin/v1/advertising/reward-regions/${code}` : "/admin/v1/advertising/reward-regions", exists ? "PUT" : "POST", body), "Reward region saved");
  }

  function saveAdUnit() {
    const body: Row = { ...adUnitForm, expectedRewardAmount: num(adUnitForm, "expectedRewardAmount", 1) };
    const code = str(adUnitForm, "profileCode");
    void run(api(token,
      adUnitMode === "new" ? "/admin/v1/advertising/ad-unit-profiles" : `/admin/v1/advertising/ad-unit-profiles/${code}`,
      adUnitMode === "new" ? "POST" : "PATCH", body), "Ad-unit profile saved");
  }

  return <main className="min-h-screen bg-zinc-950 p-6 text-zinc-100"><div className="mx-auto max-w-7xl space-y-6">
    <header className="flex items-end justify-between"><div><h1 className="text-3xl font-bold">Zekey Monetisation</h1><p className="text-zinc-400">Advertising, geographic rewards and backend-driven themes</p></div><button className={button} onClick={() => void load()}>Refresh</button></header>

    <section className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><b>Admin bearer token</b><div className="mt-2 flex gap-2"><input className={input} type="password" value={token} onChange={(event) => saveToken(event.target.value)} /><button className={subtleButton} onClick={() => void load()}>Connect</button></div><p className="mt-1 text-xs text-zinc-500">API {base}; requires qal.admin.enabled=true and an administrator token.</p>{error && <p className="mt-2 text-red-400">{error}</p>}{notice && <p className="mt-2 text-emerald-400">{notice}</p>}</section>

    {overview && <section className="grid gap-3 md:grid-cols-5">{[
      ["completedRewardedAds", "Completed ads"], ["creditsAwarded", "Credits"], ["themesUnlocked", "Theme unlocks"],
      ["verificationFailures", "Failures"], ["pendingSessions", "Pending"],
    ].map(([key, label]) => <div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4" key={key}><div className="text-sm text-zinc-400">{label}</div><div className="text-2xl font-bold">{String(overview[key] ?? 0)}</div></div>)}</section>}

    {settings && <section className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Advertising settings</h2><div className="mt-3 grid gap-2 md:grid-cols-2">{settingKeys.map(([responseKey, label, requestKey]) => <Check key={responseKey} label={label} checked={yes(settings, responseKey)} onChange={(value) => void run(api(token, "/admin/v1/advertising/settings", "PUT", { [requestKey]: value }), "Settings updated")} />)}</div>{Array.isArray(settings.warnings) && settings.warnings.map((warning) => <p className="mt-2 text-amber-400" key={String(warning)}>{String(warning)}</p>)}</section>}

    <section className="grid gap-6 lg:grid-cols-2">
      <div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Placements</h2>{placements.map((placement) => <div className="mt-3 rounded border border-zinc-800 p-3" key={str(placement, "placement_code")}><div className="flex justify-between"><b>{str(placement, "placement_code")}</b><button className={subtleButton} onClick={() => void run(api(token, `/admin/v1/advertising/placements/${str(placement, "placement_code")}`, "PUT", { enabled: !yes(placement, "enabled") }), "Placement updated")}>{yes(placement, "enabled") ? "Disable" : "Enable"}</button></div><div className="mt-2 grid grid-cols-2 gap-2"><CommitField label="Daily limit" type="number" value={num(placement, "daily_limit")} onCommit={(value) => void run(api(token, `/admin/v1/advertising/placements/${str(placement, "placement_code")}`, "PUT", { dailyLimit: Number(value) }), "Placement updated")} /><CommitField label="Cooldown seconds" type="number" value={num(placement, "cooldown_seconds")} onCommit={(value) => void run(api(token, `/admin/v1/advertising/placements/${str(placement, "placement_code")}`, "PUT", { cooldownSeconds: Number(value) }), "Placement updated")} /></div><div className="mt-2 text-xs text-zinc-500">Ad unit {str(placement, "default_ad_unit_profile_code", "not configured")}</div></div>)}</div>

      <div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">AdMob ad-unit profiles</h2><div className="mt-2 max-h-44 overflow-auto">{adUnits.map((unit) => <button className="mr-2 mt-2 rounded border border-zinc-700 px-2 py-1 text-xs" key={str(unit, "profile_code")} onClick={() => { setAdUnitMode("edit"); setAdUnitForm({ profileCode: str(unit, "profile_code"), platform: str(unit, "platform", "ANDROID"), adUnitId: str(unit, "ad_unit_id"), environment: str(unit, "environment", "TEST"), expectedRewardItem: str(unit, "expected_reward_item", "credits"), expectedRewardAmount: num(unit, "expected_reward_amount", 1), status: str(unit, "profile_status", "ACTIVE"), minAppVersion: str(unit, "min_app_version"), notes: str(unit, "notes") }); }}>{str(unit, "profile_code")} · {str(unit, "profile_status")}</button>)}</div><div className="mt-3 grid gap-2 md:grid-cols-2"><Field label="Profile code" value={str(adUnitForm, "profileCode")} onChange={(value) => setAdUnitForm({ ...adUnitForm, profileCode: value })} /><Field label="AdMob ad unit id" value={str(adUnitForm, "adUnitId")} onChange={(value) => setAdUnitForm({ ...adUnitForm, adUnitId: value })} /><Field label="Expected reward item" value={str(adUnitForm, "expectedRewardItem")} onChange={(value) => setAdUnitForm({ ...adUnitForm, expectedRewardItem: value })} /><Field label="Expected reward amount" type="number" value={num(adUnitForm, "expectedRewardAmount", 1)} onChange={(value) => setAdUnitForm({ ...adUnitForm, expectedRewardAmount: Number(value) })} /><Field label="Minimum app version" value={str(adUnitForm, "minAppVersion")} onChange={(value) => setAdUnitForm({ ...adUnitForm, minAppVersion: value })} /><label className="text-xs text-zinc-400">Status<select className={`${input} mt-1`} value={str(adUnitForm, "status", "ACTIVE")} onChange={(event) => setAdUnitForm({ ...adUnitForm, status: event.target.value })}><option>ACTIVE</option><option>INACTIVE</option></select></label></div><div className="mt-3 flex gap-2"><button className={button} onClick={saveAdUnit}>{adUnitMode === "new" ? "Create profile" : "Save profile"}</button><button className={subtleButton} onClick={() => { setAdUnitMode("new"); setAdUnitForm({ ...adUnitForm, profileCode: "", adUnitId: "", notes: "" }); }}>New</button></div></div>
    </section>

    <section className="grid gap-6 lg:grid-cols-2">
      <div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Reward rules</h2><div className="mt-2 max-h-56 overflow-auto">{rules.map((rule, index) => <button className="mb-2 block w-full rounded border border-zinc-800 p-2 text-left text-sm" key={index} onClick={() => setRuleForm({ scope: str(rule, "scope_type", "GLOBAL"), key: str(rule, "country_code") || str(rule, "region_code"), credits: num(rule, "credits", 1), dailyLimit: num(rule, "daily_limit"), cooldownSeconds: num(rule, "cooldown_seconds"), active: yes(rule, "active"), adUnitProfileCode: str(rule, "ad_unit_profile_code") })}><b>{str(rule, "scope_type")} {str(rule, "country_code") || str(rule, "region_code")}</b><span className={yes(rule, "adUnitRewardMatches") ? "ml-2 text-emerald-400" : "ml-2 text-amber-400"}>{yes(rule, "adUnitRewardMatches") ? "AdMob match" : "AdMob mismatch"}</span><div className="text-zinc-400">{num(rule, "credits")} credits · daily {num(rule, "daily_limit")} · cooldown {num(rule, "cooldown_seconds")}s · {str(rule, "ad_unit_profile_code")}</div></button>)}</div><div className="grid gap-2 md:grid-cols-2"><label className="text-xs text-zinc-400">Scope<select className={`${input} mt-1`} value={str(ruleForm, "scope", "GLOBAL")} onChange={(event) => setRuleForm({ ...ruleForm, scope: event.target.value })}><option>GLOBAL</option><option>REGION</option><option>COUNTRY</option></select></label><Field label="Country/region code (blank for global)" value={str(ruleForm, "key")} onChange={(value) => setRuleForm({ ...ruleForm, key: value })} /><Field label="Credits" type="number" value={num(ruleForm, "credits", 1)} onChange={(value) => setRuleForm({ ...ruleForm, credits: Number(value) })} /><Field label="Daily limit" type="number" value={num(ruleForm, "dailyLimit")} onChange={(value) => setRuleForm({ ...ruleForm, dailyLimit: Number(value) })} /><Field label="Cooldown seconds" type="number" value={num(ruleForm, "cooldownSeconds")} onChange={(value) => setRuleForm({ ...ruleForm, cooldownSeconds: Number(value) })} /><label className="text-xs text-zinc-400">Ad-unit profile<select className={`${input} mt-1`} value={str(ruleForm, "adUnitProfileCode")} onChange={(event) => setRuleForm({ ...ruleForm, adUnitProfileCode: event.target.value })}><option value="">Choose…</option>{adUnits.map((unit) => <option key={str(unit, "profile_code")}>{str(unit, "profile_code")}</option>)}</select></label></div><div className="mt-2"><Check label="Rule active" checked={yes(ruleForm, "active")} onChange={(value) => setRuleForm({ ...ruleForm, active: value })} /></div><button className={`${button} mt-3`} onClick={saveRule}>Save reward rule</button><p className="mt-2 text-xs text-zinc-500">Effective precedence is country, then custom region, then global. Reward amount must match the AdMob profile exactly.</p></div>

      <div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Custom regions</h2><div className="mt-2 max-h-48 overflow-auto">{regions.map((region) => <button className="mb-2 block w-full rounded border border-zinc-800 p-2 text-left text-sm" key={str(region, "region_code")} onClick={() => setRegionForm({ regionCode: str(region, "region_code"), displayName: str(region, "display_name"), priority: num(region, "priority"), active: yes(region, "active"), countries: Array.isArray(region.countries) ? region.countries.join(",") : "" })}><b>{str(region, "region_code")}</b> — {str(region, "display_name")}<div className="text-xs text-zinc-500">{Array.isArray(region.countries) ? region.countries.join(", ") : ""}</div></button>)}</div><div className="grid gap-2 md:grid-cols-2"><Field label="Region code" value={str(regionForm, "regionCode")} onChange={(value) => setRegionForm({ ...regionForm, regionCode: value.toUpperCase() })} /><Field label="Display name" value={str(regionForm, "displayName")} onChange={(value) => setRegionForm({ ...regionForm, displayName: value })} /><Field label="Priority" type="number" value={num(regionForm, "priority")} onChange={(value) => setRegionForm({ ...regionForm, priority: Number(value) })} /><Field label="Countries (comma separated)" value={str(regionForm, "countries")} onChange={(value) => setRegionForm({ ...regionForm, countries: value })} /></div><div className="mt-2"><Check label="Region active" checked={yes(regionForm, "active")} onChange={(value) => setRegionForm({ ...regionForm, active: value })} /></div><div className="mt-3 flex gap-2"><button className={button} onClick={saveRegion}>Save region</button><button className={subtleButton} onClick={() => setRegionForm({ regionCode: "", displayName: "", priority: 0, active: true, countries: "" })}>New</button></div></div>
    </section>

    <section className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Theme catalogue and visual editor</h2><div className="mt-4 grid gap-6 lg:grid-cols-[280px_1fr_320px]"><div className="max-h-[620px] overflow-auto pr-2">{themes.map((theme) => <button className={`mb-2 block w-full rounded border p-2 text-left text-sm ${str(themeForm, "themeId") === str(theme, "theme_key") && themeMode === "edit" ? "border-violet-500 bg-violet-950/30" : "border-zinc-800"}`} key={str(theme, "theme_key")} onClick={() => selectTheme(theme)}><b>{str(theme, "display_name")}</b><div className="text-xs text-zinc-500">{str(theme, "theme_key")}</div><div className="mt-1 text-xs"><span className="text-violet-300">{str(theme, "access_type")}</span> · <span className="text-zinc-400">{str(theme, "publication_status")}</span></div></button>)}<button className={subtleButton} onClick={() => { setThemeMode("new"); setThemeForm(emptyTheme); }}>Create new theme</button></div>

      <div className="space-y-3"><div className="grid gap-2 md:grid-cols-2"><Field label="Stable theme id" value={str(themeForm, "themeId")} onChange={(value) => setThemeForm({ ...themeForm, themeId: value })} /><Field label="Display name" value={str(themeForm, "name")} onChange={(value) => setThemeForm({ ...themeForm, name: value })} /><label className="text-xs text-zinc-400">Access type<select className={`${input} mt-1`} value={str(themeForm, "accessType", "REWARDED_AD")} onChange={(event) => setThemeForm({ ...themeForm, accessType: event.target.value })}><option>FREE</option><option>PREMIUM</option><option>REWARDED_AD</option></select></label><label className="text-xs text-zinc-400">Publication status<select className={`${input} mt-1`} value={str(themeForm, "publicationStatus", "DRAFT")} onChange={(event) => setThemeForm({ ...themeForm, publicationStatus: event.target.value })}><option>DRAFT</option><option>PUBLISHED</option><option>UNPUBLISHED</option><option>ARCHIVED</option></select></label><Field label="Display order" type="number" value={num(themeForm, "displayOrder", 100)} onChange={(value) => setThemeForm({ ...themeForm, displayOrder: Number(value) })} /><Field label="Languages (comma separated)" value={str(themeForm, "supportedLanguages")} onChange={(value) => setThemeForm({ ...themeForm, supportedLanguages: value })} /><Field label="Layouts (comma separated)" value={str(themeForm, "supportedLayouts")} onChange={(value) => setThemeForm({ ...themeForm, supportedLayouts: value })} /><Field label="Description" value={str(themeForm, "description")} onChange={(value) => setThemeForm({ ...themeForm, description: value })} /></div><label className="block text-xs text-zinc-400">Manifest JSON<textarea className={`${input} mt-1 h-72 font-mono`} value={str(themeForm, "manifest")} onChange={(event) => setThemeForm({ ...themeForm, manifest: event.target.value })} /></label><div className="flex gap-2"><button className={button} onClick={() => void saveTheme()}>{themeMode === "new" ? "Create theme" : "Save theme"}</button>{themeMode === "edit" && <button className={subtleButton} onClick={() => void run(api(token, `/admin/v1/themes/${str(themeForm, "themeId")}`, "PATCH", { publicationStatus: str(themeForm, "publicationStatus") === "PUBLISHED" ? "UNPUBLISHED" : "PUBLISHED" }), "Publication state changed")}>{str(themeForm, "publicationStatus") === "PUBLISHED" ? "Unpublish" : "Publish"}</button>}</div>

        {themeMode === "edit" && str(themeForm, "accessType") === "REWARDED_AD" && <div className="rounded border border-zinc-800 p-3"><h3 className="font-semibold">Rewarded access configuration</h3><div className="mt-2 grid gap-2 md:grid-cols-2"><Check label="Enabled" checked={yes(rewardForm, "enabled")} onChange={(value) => setRewardForm({ ...rewardForm, enabled: value })} /><Check label="Permanent unlock" checked={yes(rewardForm, "permanent")} onChange={(value) => setRewardForm({ ...rewardForm, permanent: value })} /><Field label="Temporary duration seconds" type="number" value={num(rewardForm, "durationSeconds", 86400)} onChange={(value) => setRewardForm({ ...rewardForm, durationSeconds: Number(value) })} /><Field label="Daily limit" type="number" value={num(rewardForm, "dailyLimit", 1)} onChange={(value) => setRewardForm({ ...rewardForm, dailyLimit: Number(value) })} /><Field label="Cooldown seconds" type="number" value={num(rewardForm, "cooldownSeconds", 300)} onChange={(value) => setRewardForm({ ...rewardForm, cooldownSeconds: Number(value) })} /><label className="text-xs text-zinc-400">Ad-unit profile<select className={`${input} mt-1`} value={str(rewardForm, "adUnitProfileCode")} onChange={(event) => setRewardForm({ ...rewardForm, adUnitProfileCode: event.target.value })}><option value="">Choose…</option>{adUnits.map((unit) => <option key={str(unit, "profile_code")}>{str(unit, "profile_code")}</option>)}</select></label></div><div className="mt-2 grid gap-2 md:grid-cols-2"><Check label="Repeat activation" checked={yes(rewardForm, "repeatActivation")} onChange={(value) => setRewardForm({ ...rewardForm, repeatActivation: value })} /><Check label="Configuration active" checked={yes(rewardForm, "active")} onChange={(value) => setRewardForm({ ...rewardForm, active: value })} /></div><button className={`${button} mt-3`} onClick={saveRewardConfig}>Save reward configuration</button></div>}</div>

      <div><h3 className="mb-2 font-semibold">Live visual preview</h3><ThemePreview manifestText={str(themeForm, "manifest")} /><p className="mt-2 text-xs text-zinc-500">Only declarative colour and shape tokens are accepted. The Android keyboard validates the same schema before rendering.</p></div></div></section>

    <section className="grid gap-6 lg:grid-cols-2"><div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Reward transactions</h2>{transactions.slice(0, 30).map((transaction, index) => <div className="border-t border-zinc-800 py-2 text-xs" key={index}>{str(transaction, "reward_type")} {num(transaction, "reward_credits") || ""} {str(transaction, "theme_key")} — {str(transaction, "verification_status", "PENDING")}<div className="text-zinc-500">{str(transaction, "admob_transaction_id", "no transaction")} · {str(transaction, "created_at")}</div></div>)}</div><div className="rounded-xl border border-zinc-800 bg-zinc-900 p-4"><h2 className="text-xl font-semibold">Audit log</h2>{audit.slice(0, 30).map((event, index) => <div className="border-t border-zinc-800 py-2 text-xs" key={index}>{str(event, "action_code")} {str(event, "entity_type")}/{str(event, "entity_id")}<div className="text-zinc-500">{str(event, "actor_user_id")} · {str(event, "created_at")}</div></div>)}</div></section>
  </div></main>;
}
