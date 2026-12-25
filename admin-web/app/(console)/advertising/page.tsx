"use client";

import { useState } from "react";
import { LayoutGrid, Megaphone, Pencil, Plus, RefreshCw, ToggleRight } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Badge, Button, Card, CardHeader, CommitField, EmptyState, IconButton, Modal, NumberField, PageHeader, SelectField, StatusBadge, Switch, SwitchRow, Table, TextArea, TextField, Td } from "@/components/ui";
import type { Row } from "@/lib/api";
import { num, str, yes } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";

const switches: Array<[string, string, string, string, string]> = [
  ["ads_enabled", "adsEnabled", "Advertisements", "Master switch. Turning it off stops every ad placement.",
    "The emergency off-switch for all advertising. When off, no user anywhere sees any ad, regardless of every other setting. Use it if ads are misbehaving in production; nothing else needs changing and nothing is lost when you turn it back on."],
  ["rewarded_ads_enabled", "rewardedAdsEnabled", "Rewarded advertisements", "Allow users to watch an ad in exchange for a reward.",
    "Rewarded ads are opt-in: the user chooses to watch a video and receives a reward (credits or a theme) when it finishes. This is the only ad format the keyboard uses. If off, users are never offered the choice."],
  ["credit_rewards_enabled", "creditRewardsEnabled", "Credit rewards", "Rewarded ads can grant AI credits.",
    "Lets users earn AI credits — the currency spent on AI features — by watching ads. Independent of theme rewards, so you can offer one, both, or neither. Requires rewarded ads to be enabled as well."],
  ["theme_rewards_enabled", "themeRewardsEnabled", "Theme rewards", "Rewarded ads can unlock themes.",
    "Lets users unlock premium keyboard themes by watching ads instead of paying. Each theme also has its own unlock configuration on the Themes screen. Requires rewarded ads to be enabled as well."],
  ["android_enabled", "androidEnabled", "Android advertising", "Serve ads on Android devices.",
    "Platform gate for Android. Ads only reach a device when both this and the master switch are on. Turn it off to keep monetisation running on other platforms while Android is investigated."],
  ["premium_theme_access_enabled", "premiumThemeAccessEnabled", "Premium rewarded-theme access", "Premium themes can be unlocked through rewards.",
    "Controls whether premium-tier themes may be unlocked through rewarded ads at all. When off, premium themes are purchase-only even if individual themes still advertise an ad-unlock option."],
];

const emptyProfile: Row = { profileCode: "", platform: "ANDROID", adUnitId: "", environment: "TEST", expectedRewardItem: "credits", expectedRewardAmount: 1, status: "ACTIVE", minAppVersion: "", notes: "" };

function ProfileModal({ open, editing, initial, onClose, onSaved }: { open: boolean; editing: boolean; initial: Row; onClose: () => void; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState<Row>(initial);
  const set = (patch: Row) => setForm((current) => ({ ...current, ...patch }));
  const code = str(form, "profileCode").trim();

  async function save() {
    const body: Row = { ...form, profileCode: code, expectedRewardAmount: num(form, "expectedRewardAmount", 1) };
    const result = await run((call) => editing ? call(`/admin/v1/advertising/ad-unit-profiles/${code}`, "PATCH", body) : call("/admin/v1/advertising/ad-unit-profiles", "POST", body), "Ad-unit profile saved");
    if (result.ok) { onSaved(); onClose(); }
  }

  return <Modal open={open} onClose={onClose} size="lg" title={editing ? `Edit ${code}` : "New ad-unit profile"} description="An ad-unit profile ties an AdMob unit to the reward the app expects for it."
    footer={<><Button variant="secondary" onClick={onClose}>Cancel</Button><Button loading={busy} disabled={!code || !str(form, "adUnitId").trim()} onClick={() => void save()}>Save profile</Button></>}>
    <div className="grid gap-4 sm:grid-cols-2">
      <TextField label="Profile code" help="The internal name other settings use to reference this ad unit. It cannot be changed after creation, so choose carefully." mono value={str(form, "profileCode")} disabled={editing} hint="Uppercase letters, digits and underscores, e.g. REWARDED_CREDITS_ANDROID." onChange={(value) => set({ profileCode: value.toUpperCase() })} />
      <TextField label="AdMob ad unit id" help="Copy this exactly from the AdMob console (Apps → your app → Ad units). The server uses it to verify with Google that a user really watched the ad before granting the reward — a typo silently breaks verification." mono value={str(form, "adUnitId")} placeholder="ca-app-pub-…/…" onChange={(value) => set({ adUnitId: value })} />
      <SelectField label="Platform" help="Which mobile platform this AdMob unit belongs to. AdMob units are created per platform, so Android and iOS always need separate profiles." value={str(form, "platform", "ANDROID")} options={["ANDROID", "IOS"]} onChange={(value) => set({ platform: value })} />
      <SelectField label="Environment" help="TEST profiles point at Google's demo ad units — use them while integrating. PRODUCTION profiles serve real ads and earn real money. The badge in the table warns you which is which." value={str(form, "environment", "TEST")} options={["TEST", "PRODUCTION"]} onChange={(value) => set({ environment: value })} hint="Production units serve real ads." />
      <TextField label="Expected reward item" help="What the user receives — usually 'credits' for AI credits or the id of a theme. Must match what you configured in the AdMob console for this unit." value={str(form, "expectedRewardItem")} onChange={(value) => set({ expectedRewardItem: value })} />
      <NumberField label="Expected reward amount" help="How many of the item one completed view grants. The server rejects completions whose reward does not match AdMob exactly — this is the anti-fraud check, so it must equal the value in the AdMob console." min={1} value={num(form, "expectedRewardAmount", 1)} onChange={(value) => set({ expectedRewardAmount: value })} hint="Must match the AdMob reward exactly." />
      <SelectField label="Status" help="INACTIVE keeps the profile but stops it being used. Prefer this over deletion — placements referencing the profile keep their configuration and nothing breaks." value={str(form, "status", "ACTIVE")} options={["ACTIVE", "INACTIVE"]} onChange={(value) => set({ status: value })} />
      <TextField label="Minimum app version" help="Only app versions equal or newer use this unit. Use it when a new unit requires app support — older versions fall back to any unit without this restriction. Leave empty to serve every version." value={str(form, "minAppVersion")} placeholder="e.g. 1.4.0" onChange={(value) => set({ minAppVersion: value })} />
      <div className="sm:col-span-2"><TextArea label="Notes" help="Free text for your team — why this unit exists, who created it in AdMob, anything unusual. Never shown to users." rows={3} value={str(form, "notes")} onChange={(value) => set({ notes: value })} /></div>
    </div>
  </Modal>;
}

export default function AdvertisingPage() {
  const settings = useQuery<Row>("/admin/v1/advertising/settings");
  const placements = useQuery<Row[]>("/admin/v1/advertising/placements");
  const profiles = useQuery<Row[]>("/admin/v1/advertising/ad-unit-profiles");
  const { run, busy } = useAction();
  const [modal, setModal] = useState<{ editing: boolean; initial: Row } | null>(null);

  const reloadAll = () => { settings.reload(); placements.reload(); profiles.reload(); };
  const update = (path: string, body: Row, message: string, reload: () => void) => void run((call) => call(path, "PUT", body), message).then((result) => { if (result.ok) reload(); });

  function edit(profile: Row) {
    setModal({
      editing: true,
      initial: {
        profileCode: str(profile, "profile_code"), platform: str(profile, "platform", "ANDROID"), adUnitId: str(profile, "ad_unit_id"),
        environment: str(profile, "environment", "TEST"), expectedRewardItem: str(profile, "expected_reward_item", "credits"),
        expectedRewardAmount: num(profile, "expected_reward_amount", 1), status: str(profile, "profile_status", "ACTIVE"),
        minAppVersion: str(profile, "min_app_version"), notes: str(profile, "notes"),
      },
    });
  }

  return <>
    <PageHeader title="Advertising" help="Everything about how ads behave in the keyboard. The typical workflow: create an ad-unit profile for your AdMob unit, point a placement at it, then enable the switches. Changes reach devices within minutes — no app release needed."
      description="Control which ads run, where they appear and which AdMob units back them. Changes apply to keyboards through the backend without an app release."
      actions={<Button variant="secondary" icon={RefreshCw} onClick={reloadAll}>Refresh</Button>} />

    <div className="space-y-6">
      <Card>
        <CardHeader icon={ToggleRight} title="Master switches" help="The global gates for monetisation. A feature only reaches users when every switch above it in the chain is on — for example a theme unlock needs Advertisements, Rewarded advertisements, Theme rewards and the platform switch. Each change is audited with your name and the time." description="Every switch is saved immediately and recorded in the audit log." />
        <Async query={settings} what="advertising settings">{(data) => <div className="space-y-4 p-5">
          <div className="grid gap-3 md:grid-cols-2">
            {switches.map(([responseKey, requestKey, label, description, help]) => <SwitchRow key={responseKey} label={label} description={description} help={help} checked={yes(data, responseKey)} disabled={busy}
              onChange={(value) => update("/admin/v1/advertising/settings", { [requestKey]: value }, `${label} ${value ? "enabled" : "disabled"}`, settings.reload)} />)}
          </div>
          {Array.isArray(data.warnings) && data.warnings.length > 0 && <Alert tone="warning" title="Configuration warnings">{data.warnings.map((warning) => <p key={String(warning)} className="font-mono text-xs">{String(warning)}</p>)}</Alert>}
        </div>}</Async>
      </Card>

      <Card>
        <CardHeader icon={LayoutGrid} title="Placements" help="A placement is one moment in the app where a user can choose to watch an ad — for example 'unlock a theme' or 'earn credits when the balance runs out'. Each placement has its own frequency limits, so a heavy user cannot drain the reward budget." description="Where rewarded ads appear and how often a user may watch them." />
        <Async query={placements} what="placements">{(rows) => rows.length === 0
          ? <EmptyState icon={LayoutGrid} title="No placements" description="Placements are seeded by the backend migrations." />
          : <div className="grid gap-4 p-5 lg:grid-cols-2">{rows.map((placement) => {
            const code = str(placement, "placement_code");
            const path = `/admin/v1/advertising/placements/${code}`;
            return <div key={code} className="rounded-xl border border-line p-4">
              <div className="flex items-center justify-between gap-3">
                <div className="min-w-0">
                  <p className="font-mono text-sm font-semibold text-fg">{code}</p>
                  <p className="mt-0.5 truncate text-xs text-subtle">Ad unit: {str(placement, "default_ad_unit_profile_code", "not configured")}</p>
                </div>
                <div className="flex items-center gap-2.5">
                  <StatusBadge value={yes(placement, "enabled") ? "ACTIVE" : "INACTIVE"} />
                  <Switch checked={yes(placement, "enabled")} label={`${code} enabled`} disabled={busy} onChange={(value) => update(path, { enabled: value }, "Placement updated", placements.reload)} />
                </div>
              </div>
              <div className="mt-4 grid grid-cols-2 gap-3">
                <CommitField label="Daily limit" help="Maximum completed views per user per day for this placement. The count resets at midnight UTC. Lower it if the reward budget is draining; raise it if users complain they hit the wall too early." type="number" value={num(placement, "daily_limit")} onCommit={(value) => update(path, { dailyLimit: Number(value) }, "Placement updated", placements.reload)} />
                <CommitField label="Cooldown (seconds)" help="Minimum seconds a user must wait between two views at this placement. 300 means at most one ad every five minutes. Use it to stop rapid-fire farming even within the daily limit." type="number" value={num(placement, "cooldown_seconds")} onCommit={(value) => update(path, { cooldownSeconds: Number(value) }, "Placement updated", placements.reload)} />
              </div>
            </div>;
          })}</div>}
        </Async>
      </Card>

      <Card>
        <CardHeader icon={Megaphone} title="AdMob ad-unit profiles" help="One profile per ad unit you created in the Google AdMob console. The profile tells the backend which unit to use and what reward to expect, so completions can be verified with Google before anything is granted. You normally need at least one per platform."
          description="Reward rules and placements reference these profiles by code."
          actions={<Button size="sm" icon={Plus} onClick={() => setModal({ editing: false, initial: emptyProfile })}>New profile</Button>} />
        <Async query={profiles} what="ad-unit profiles">{(rows) => rows.length === 0
          ? <EmptyState icon={Megaphone} title="No ad-unit profiles yet" description="Create a profile before enabling rewarded ads." action={<Button size="sm" icon={Plus} onClick={() => setModal({ editing: false, initial: emptyProfile })}>New profile</Button>} />
          : <Table head={[
            { label: "Profile", help: "The internal code other settings use to reference this ad unit." },
            "Platform",
            { label: "Ad unit", help: "The AdMob ad unit id from the Google console. The server verifies completions against this id." },
            { label: "Environment", help: "Test units serve Google's demo ads and earn nothing. Production units serve real ads and earn real money." },
            { label: "Reward", help: "What one completed view grants, e.g. 3 credits. Must match the AdMob console exactly or verification fails." },
            "Status",
            { label: "", className: "w-12" },
          ]}>
            {rows.map((profile) => <tr key={str(profile, "profile_code")} className="transition hover:bg-surface-2/50">
              <Td mono className="font-semibold">{str(profile, "profile_code")}</Td>
              <Td>{str(profile, "platform")}</Td>
              <Td mono className="max-w-[16rem] truncate text-muted">{str(profile, "ad_unit_id")}</Td>
              <Td>{str(profile, "environment") === "PRODUCTION" ? <Badge tone="info" dot>Production</Badge> : <Badge tone="warning" dot>Test</Badge>}</Td>
              <Td className="text-muted">{num(profile, "expected_reward_amount")} {str(profile, "expected_reward_item")}</Td>
              <Td><StatusBadge value={str(profile, "profile_status", "ACTIVE")} /></Td>
              <Td><IconButton label={`Edit ${str(profile, "profile_code")}`} icon={Pencil} onClick={() => edit(profile)} /></Td>
            </tr>)}
          </Table>}
        </Async>
      </Card>
    </div>

    {modal && <ProfileModal open editing={modal.editing} initial={modal.initial} onClose={() => setModal(null)} onSaved={profiles.reload} />}
  </>;
}
