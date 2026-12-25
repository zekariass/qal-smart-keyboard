"use client";

import { useState } from "react";
import { Globe2, Pencil, Plus, Receipt, RefreshCw, Scale, Trash2 } from "lucide-react";
import { Async } from "@/components/query";
import { Badge, Button, Card, ConfirmDialog, EmptyState, IconButton, InfoTip, Modal, NumberField, PageHeader, SelectField, StatusBadge, SwitchRow, Table, Tabs, Td, TextField } from "@/components/ui";
import type { Row } from "@/lib/api";
import { csv, list, num, str, when, yes } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";

type Tab = "rules" | "regions" | "transactions";

const emptyRule: Row = { scope: "GLOBAL", key: "", credits: 1, dailyLimit: 5, cooldownSeconds: 300, active: true, adUnitProfileCode: "" };
const emptyRegion: Row = { regionCode: "", displayName: "", priority: 0, active: true, countries: "" };

function RuleModal({ initial, profiles, onClose, onSaved }: { initial: Row; profiles: Row[]; onClose: () => void; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState<Row>(initial);
  const set = (patch: Row) => setForm((current) => ({ ...current, ...patch }));
  const scope = str(form, "scope", "GLOBAL");
  const key = str(form, "key").trim().toUpperCase();
  const keyValid = scope === "GLOBAL" || (scope === "COUNTRY" ? /^[A-Z]{2}$/.test(key) : key.length > 1);

  async function save() {
    const path = scope === "GLOBAL" ? "/admin/v1/advertising/reward-rules/default"
      : scope === "COUNTRY" ? `/admin/v1/advertising/reward-rules/countries/${key}`
        : `/admin/v1/advertising/reward-rules/regions/${key}`;
    const body: Row = { credits: num(form, "credits", 1), dailyLimit: num(form, "dailyLimit"), cooldownSeconds: num(form, "cooldownSeconds"), active: yes(form, "active"), adUnitProfileCode: str(form, "adUnitProfileCode") };
    const result = await run((call) => call(path, "PUT", body), "Reward rule saved");
    if (result.ok) { onSaved(); onClose(); }
  }

  return <Modal open onClose={onClose} title="Reward rule" description="Precedence when a user earns a reward: country, then custom region, then global."
    footer={<><Button variant="secondary" onClick={onClose}>Cancel</Button><Button loading={busy} disabled={!keyValid || !str(form, "adUnitProfileCode")} onClick={() => void save()}>Save rule</Button></>}>
    <div className="grid gap-4 sm:grid-cols-2">
      <SelectField label="Scope" help="Who this rule applies to. GLOBAL is the fallback for everyone. COUNTRY targets one country. REGION targets a custom group of countries you define in the Regions tab. When several rules could apply, the most specific wins." value={scope} options={["GLOBAL", "COUNTRY", "REGION"]} onChange={(value) => set({ scope: value })} />
      <TextField label={scope === "COUNTRY" ? "Country code" : scope === "REGION" ? "Region code" : "Applies to"} help={scope === "COUNTRY" ? "The two-letter ISO code of the country, e.g. ET for Ethiopia. The server detects a user's country from their connection, not from a setting the user controls." : scope === "REGION" ? "The code of a custom region from the Regions tab. Create the region first, then reference it here." : "The global rule needs no key — it is the fallback every user gets when no country or region rule matches."} mono value={scope === "GLOBAL" ? "Everyone (default)" : str(form, "key")} disabled={scope === "GLOBAL"}
        hint={scope === "COUNTRY" ? "Two letters, e.g. ET." : scope === "REGION" ? "A custom region code from the Regions tab." : undefined} onChange={(value) => set({ key: value.toUpperCase() })} />
      <NumberField label="Credits per ad" help="How many AI credits one verified view earns in this scope. Must equal the 'expected reward amount' of the chosen ad-unit profile, or the rule shows a mismatch warning and verification will reject rewards." min={1} value={num(form, "credits", 1)} onChange={(value) => set({ credits: value })} />
      <SelectField label="Ad-unit profile" help="Which AdMob unit serves ads for this rule. Pick the profile matching the platform you are configuring — profiles are managed on the Advertising screen." value={str(form, "adUnitProfileCode")} onChange={(value) => set({ adUnitProfileCode: value })}
        options={[{ value: "", label: "Choose a profile…" }, ...profiles.map((profile) => ({ value: str(profile, "profile_code"), label: str(profile, "profile_code") }))]} hint="Credits must match the profile's expected reward." />
      <NumberField label="Daily limit" help="Maximum rewarded ads one user can complete per day under this rule. Resets at midnight UTC. This caps your reward cost per user." value={num(form, "dailyLimit")} onChange={(value) => set({ dailyLimit: value })} hint="Ads per user per day. 0 means none." />
      <NumberField label="Cooldown (seconds)" help="Minimum wait between two completed views. 300 means one ad every five minutes at most, even if the daily limit is not reached." value={num(form, "cooldownSeconds")} onChange={(value) => set({ cooldownSeconds: value })} />
      <div className="sm:col-span-2"><SwitchRow label="Rule active" help="Inactive rules are ignored when a user earns a reward — the next rule in the precedence chain applies instead. Use this instead of deleting a rule you may need again." checked={yes(form, "active")} onChange={(value) => set({ active: value })} /></div>
    </div>
  </Modal>;
}

function RegionModal({ initial, editing, existing, onClose, onSaved }: { initial: Row; editing: boolean; existing: string[]; onClose: () => void; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState<Row>(initial);
  const set = (patch: Row) => setForm((current) => ({ ...current, ...patch }));
  const code = str(form, "regionCode").trim().toUpperCase();

  async function save() {
    const body: Row = { regionCode: code, displayName: str(form, "displayName"), priority: num(form, "priority"), active: yes(form, "active"), countries: csv(str(form, "countries").toUpperCase()) };
    const exists = existing.includes(code);
    const result = await run((call) => exists ? call(`/admin/v1/advertising/reward-regions/${code}`, "PUT", body) : call("/admin/v1/advertising/reward-regions", "POST", body), "Reward region saved");
    if (result.ok) { onSaved(); onClose(); }
  }

  return <Modal open onClose={onClose} title={editing ? `Edit ${code}` : "New reward region"} description="Group countries so they can share a reward rule."
    footer={<><Button variant="secondary" onClick={onClose}>Cancel</Button><Button loading={busy} disabled={!code || !str(form, "displayName").trim()} onClick={() => void save()}>Save region</Button></>}>
    <div className="grid gap-4 sm:grid-cols-2">
      <TextField label="Region code" help="The internal name rules use to reference this group, e.g. EAST_AFRICA. Cannot be changed after creation." mono value={str(form, "regionCode")} disabled={editing} onChange={(value) => set({ regionCode: value.toUpperCase() })} hint="Letters, digits and underscores." />
      <TextField label="Display name" help="The human-readable name shown in this console, e.g. 'East Africa'. Only admins see it." value={str(form, "displayName")} onChange={(value) => set({ displayName: value })} />
      <NumberField label="Priority" help="Tie-breaker when a country belongs to several regions: the region with the higher priority supplies the rule. For example, if ET is in both EAST_AFRICA (10) and AFRICA (5), the EAST_AFRICA rule applies." value={num(form, "priority")} onChange={(value) => set({ priority: value })} hint="Higher wins when a country is in several regions." />
      <TextField label="Countries" help="The two-letter ISO country codes in this group, separated by commas. A country may appear in several regions — priority decides which region's rule applies." mono value={str(form, "countries")} onChange={(value) => set({ countries: value })} placeholder="ET, ER, DJ" hint="Comma-separated two-letter codes." />
      <div className="sm:col-span-2"><SwitchRow label="Region active" help="Inactive regions are ignored when resolving which rule applies to a user — the country falls through to the next region, a country rule, or the global default." checked={yes(form, "active")} onChange={(value) => set({ active: value })} /></div>
    </div>
  </Modal>;
}

export default function RewardsPage() {
  const rules = useQuery<Row[]>("/admin/v1/advertising/reward-rules");
  const regions = useQuery<Row[]>("/admin/v1/advertising/reward-regions");
  const profiles = useQuery<Row[]>("/admin/v1/advertising/ad-unit-profiles");
  const transactions = useQuery<Row[]>("/admin/v1/advertising/reward-transactions?limit=100");
  const { run, busy } = useAction();
  const [tab, setTab] = useState<Tab>("rules");
  const [ruleModal, setRuleModal] = useState<Row | null>(null);
  const [regionModal, setRegionModal] = useState<{ initial: Row; editing: boolean } | null>(null);
  const [deleting, setDeleting] = useState<string | null>(null);
  const [filter, setFilter] = useState("ALL");

  async function removeRegion() {
    if (!deleting) return;
    const result = await run((call) => call(`/admin/v1/advertising/reward-regions/${deleting}`, "DELETE"), "Region deleted");
    if (result.ok) { regions.reload(); rules.reload(); }
    setDeleting(null);
  }

  const mismatches = (rules.data ?? []).filter((rule) => rule.adUnitRewardMatches === false).length;

  return <>
    <PageHeader title="Reward rules" help="This screen answers: 'how much does watching an ad earn, for whom?' Start with the global rule, then add country or region rules where you want different economics. The Transactions tab is where you investigate problems — every verified, rejected or duplicate callback lands there."
      description="Decide how many AI credits a rewarded ad earns, by country or custom region, and monitor reward activity."
      actions={<Button variant="secondary" icon={RefreshCw} onClick={() => { rules.reload(); regions.reload(); transactions.reload(); }}>Refresh</Button>} />

    <Tabs value={tab} onChange={setTab} tabs={[
      { id: "rules", label: "Rules", count: rules.data?.length },
      { id: "regions", label: "Regions", count: regions.data?.length },
      { id: "transactions", label: "Transactions", count: transactions.data?.length },
    ]} />

    {tab === "rules" && <Card>
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-4">
        <div className="flex items-center gap-3"><span className="rounded-lg bg-brand-soft p-2 text-brand"><Scale className="size-4" /></span>
          <div><h2 className="flex items-center gap-1.5 text-[15px] font-semibold">Credit rules<InfoTip text="One row per audience. When a user completes an ad, the backend picks the single most specific matching rule: a country rule if one exists for their country, otherwise the highest-priority region rule, otherwise the global fallback. There is no stacking — exactly one rule decides the reward." /></h2><p className="text-[13px] text-muted">{mismatches > 0 ? `${mismatches} rule(s) disagree with their AdMob profile.` : "Country beats region, region beats global."}</p></div></div>
        <Button size="sm" icon={Plus} onClick={() => setRuleModal(emptyRule)}>New rule</Button>
      </div>
      <Async query={rules} what="reward rules">{(rows) => rows.length === 0
        ? <EmptyState icon={Scale} title="No reward rules" description="Add a global rule first so every user earns something." action={<Button size="sm" icon={Plus} onClick={() => setRuleModal(emptyRule)}>New rule</Button>} />
        : <Table head={[
          { label: "Scope", help: "Who the rule applies to: everyone (global), one country, or a custom region." },
          { label: "Credits", help: "AI credits granted per verified view." },
          { label: "Daily limit", help: "Maximum rewarded ads per user per day under this rule." },
          { label: "Cooldown", help: "Minimum seconds between two completed views." },
          { label: "Ad-unit profile", help: "The AdMob unit serving ads for this rule." },
          { label: "AdMob", help: "Match means the rule's credits equal the profile's expected reward. A mismatch means completions will fail verification — fix one side or the other." },
          "Status",
          { label: "", className: "w-12" },
        ]}>
          {rows.map((rule, index) => {
            const scope = str(rule, "scope_type", "GLOBAL");
            const key = str(rule, "country_code") || str(rule, "region_code");
            return <tr key={index} className="transition hover:bg-surface-2/50">
              <Td><div className="flex items-center gap-2"><Badge tone={scope === "GLOBAL" ? "neutral" : scope === "COUNTRY" ? "brand" : "info"}>{scope.toLowerCase()}</Badge>{key && <span className="font-mono text-[13px]">{key}</span>}</div></Td>
              <Td className="tabular-nums">{num(rule, "credits")}</Td>
              <Td className="tabular-nums">{num(rule, "daily_limit")}</Td>
              <Td className="tabular-nums text-muted">{num(rule, "cooldown_seconds")}s</Td>
              <Td mono className="text-muted">{str(rule, "ad_unit_profile_code", "—")}</Td>
              <Td>{rule.adUnitRewardMatches === false ? <Badge tone="warning" dot>Mismatch</Badge> : <Badge tone="success" dot>Match</Badge>}</Td>
              <Td><StatusBadge value={yes(rule, "active") ? "ACTIVE" : "INACTIVE"} /></Td>
              <Td><IconButton label="Edit rule" icon={Pencil} onClick={() => setRuleModal({ scope, key, credits: num(rule, "credits", 1), dailyLimit: num(rule, "daily_limit"), cooldownSeconds: num(rule, "cooldown_seconds"), active: yes(rule, "active"), adUnitProfileCode: str(rule, "ad_unit_profile_code") })} /></Td>
            </tr>;
          })}
        </Table>}
      </Async>
    </Card>}

    {tab === "regions" && <Card>
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-4">
        <div className="flex items-center gap-3"><span className="rounded-lg bg-brand-soft p-2 text-brand"><Globe2 className="size-4" /></span>
          <div><h2 className="flex items-center gap-1.5 text-[15px] font-semibold">Custom regions<InfoTip text="Regions exist so you do not repeat the same rule for every country. Define the group here once, then create a single REGION rule referencing it. A region alone changes nothing — it only matters once a rule uses it." /></h2><p className="text-[13px] text-muted">Reusable country groups for reward rules.</p></div></div>
        <Button size="sm" icon={Plus} onClick={() => setRegionModal({ initial: emptyRegion, editing: false })}>New region</Button>
      </div>
      <Async query={regions} what="reward regions">{(rows) => rows.length === 0
        ? <EmptyState icon={Globe2} title="No custom regions" description="Create one to give a group of countries its own reward rule." action={<Button size="sm" icon={Plus} onClick={() => setRegionModal({ initial: emptyRegion, editing: false })}>New region</Button>} />
        : <Table head={[
          { label: "Region", help: "The code reward rules use to reference this group." },
          "Name",
          { label: "Countries", help: "The two-letter country codes in this group." },
          { label: "Priority", help: "Higher priority wins when a country belongs to several regions." },
          "Status",
          { label: "", className: "w-24" },
        ]}>
          {rows.map((region) => {
            const code = str(region, "region_code");
            return <tr key={code} className="transition hover:bg-surface-2/50">
              <Td mono className="font-semibold">{code}</Td>
              <Td>{str(region, "display_name")}</Td>
              <Td><div className="flex max-w-xs flex-wrap gap-1">{list(region, "countries").map((country) => <span key={country} className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-xs text-muted">{country}</span>)}</div></Td>
              <Td className="tabular-nums">{num(region, "priority")}</Td>
              <Td><StatusBadge value={yes(region, "active") ? "ACTIVE" : "INACTIVE"} /></Td>
              <Td><div className="flex">
                <IconButton label="Edit region" icon={Pencil} onClick={() => setRegionModal({ editing: true, initial: { regionCode: code, displayName: str(region, "display_name"), priority: num(region, "priority"), active: yes(region, "active"), countries: list(region, "countries").join(", ") } })} />
                <IconButton label="Delete region" icon={Trash2} className="hover:text-danger" onClick={() => setDeleting(code)} />
              </div></Td>
            </tr>;
          })}
        </Table>}
      </Async>
    </Card>}

    {tab === "transactions" && <Card>
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-4">
        <div className="flex items-center gap-3"><span className="rounded-lg bg-brand-soft p-2 text-brand"><Receipt className="size-4" /></span>
          <div><h2 className="flex items-center gap-1.5 text-[15px] font-semibold">Reward transactions<InfoTip text="This is a read-only ledger — nothing here can be edited. When Google tells us a user finished an ad, we verify the callback and record the outcome. Look here when a user says they watched an ad but got nothing: REJECTED means verification failed, DUPLICATE means the same callback arrived twice and was safely ignored." /></h2><p className="text-[13px] text-muted">The 100 most recent AdMob-verified callbacks.</p></div></div>
        <div className="w-44"><SelectField label="Status" help="Filter the ledger by verification outcome." value={filter} onChange={setFilter} options={["ALL", "VERIFIED", "REJECTED", "DUPLICATE"]} /></div>
      </div>
      <Async query={transactions} what="reward transactions">{(rows) => {
        const visible = rows.filter((row) => filter === "ALL" || str(row, "verification_status") === filter);
        return visible.length === 0
          ? <EmptyState icon={Receipt} title="No transactions" description={filter === "ALL" ? "Verified reward callbacks will appear here." : "Nothing matches this filter."} />
          : <Table head={[
            { label: "Reward", help: "What was granted — credits or a theme unlock." },
            { label: "Theme", help: "The theme key, when the reward was a theme unlock." },
            { label: "Status", help: "Verified means the reward was granted. Rejected means Google could not confirm the view. Duplicate means the same callback arrived twice and was ignored." },
            { label: "AdMob transaction", help: "Google's own id for the completion — quote it if you ever dispute a verification with AdMob support." },
            "When",
          ]}>
            {visible.map((row, index) => <tr key={index} className="transition hover:bg-surface-2/50">
              <Td>{str(row, "reward_type")}{num(row, "reward_credits") > 0 && <span className="ml-2 text-muted tabular-nums">+{num(row, "reward_credits")}</span>}</Td>
              <Td mono className="text-muted">{str(row, "theme_key", "—")}</Td>
              <Td><StatusBadge value={str(row, "verification_status", "PENDING")} /></Td>
              <Td mono className="max-w-[14rem] truncate text-muted">{str(row, "admob_transaction_id", "—")}</Td>
              <Td className="whitespace-nowrap text-muted">{when(str(row, "created_at"))}</Td>
            </tr>)}
          </Table>;
      }}</Async>
    </Card>}

    {ruleModal && <RuleModal initial={ruleModal} profiles={profiles.data ?? []} onClose={() => setRuleModal(null)} onSaved={rules.reload} />}
    {regionModal && <RegionModal initial={regionModal.initial} editing={regionModal.editing} existing={(regions.data ?? []).map((region) => str(region, "region_code"))} onClose={() => setRegionModal(null)} onSaved={regions.reload} />}
    <ConfirmDialog open={deleting !== null} tone="danger" busy={busy} title={`Delete region ${deleting ?? ""}?`} confirmLabel="Delete region" onClose={() => setDeleting(null)} onConfirm={() => void removeRegion()}
      message="Rules that reference this region will stop applying to its countries. This is recorded in the audit log." />
  </>;
}
