"use client";

import Link from "next/link";
import { ArrowUpRight, CheckCircle2, Clock, Coins, Gift, History, Palette, PlayCircle, RefreshCw, XCircle } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Badge, Button, Card, CardBody, CardHeader, EmptyState, PageHeader, Stat, StatusBadge } from "@/components/ui";
import type { Row } from "@/lib/api";
import { ago, num, str, yes } from "@/lib/data";
import { useQuery } from "@/lib/hooks";
import { navigation } from "@/lib/nav";

const switches: Array<[string, string]> = [
  ["ads_enabled", "Advertisements"],
  ["rewarded_ads_enabled", "Rewarded ads"],
  ["credit_rewards_enabled", "Credit rewards"],
  ["theme_rewards_enabled", "Theme rewards"],
  ["android_enabled", "Android"],
  ["premium_theme_access_enabled", "Premium themes"],
];

const blurbs: Record<string, string> = {
  "/advertising": "Master switches, placements and AdMob ad units.",
  "/rewards": "Credit rules by country and region, plus reward activity.",
  "/themes": "Theme catalogue, manifests and unlock rules.",
  "/packs": "Upload, stage, approve and publish signed packs.",
  "/billing": "Products, prices, market offerings and payment routes.",
  "/audit": "Who changed what, and when.",
};

export default function OverviewPage() {
  const overview = useQuery<Row>("/admin/v1/advertising/overview");
  const settings = useQuery<Row>("/admin/v1/advertising/settings");
  const audit = useQuery<Row[]>("/admin/v1/monetization/audit-events?limit=8");

  const failures = overview.data ? num(overview.data, "verificationFailures") : 0;
  const warnings = settings.data && Array.isArray(settings.data.warnings) ? settings.data.warnings.map(String) : [];

  return <>
    <PageHeader
      title="Overview"
      help="Your starting point. Check here first: the numbers show whether monetisation is healthy, the switches show what users can see right now, and recent activity shows what other admins have changed."
      description="Live monetisation numbers, the state of the advertising switches, and recent administrative activity."
      actions={<Button variant="secondary" icon={RefreshCw} onClick={() => { overview.reload(); settings.reload(); audit.reload(); }}>Refresh</Button>}
    />

    {overview.error && !overview.data && <div className="mb-6"><Async query={overview} what="advertising overview">{() => null}</Async></div>}

    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-5">
      <Stat label="Completed ads" help="Rewarded ads users finished watching, counted since launch. Only verified completions count — a user closing the ad early does not." value={num(overview.data, "completedRewardedAds").toLocaleString()} icon={PlayCircle} loading={overview.loading} />
      <Stat label="Credits awarded" help="Total AI credits granted as ad rewards. Credits are the currency users spend on AI features like smart replies and translation." value={num(overview.data, "creditsAwarded").toLocaleString()} icon={Coins} tone="success" loading={overview.loading} />
      <Stat label="Theme unlocks" help="Premium keyboard themes users unlocked by watching a rewarded ad instead of paying." value={num(overview.data, "themesUnlocked").toLocaleString()} icon={Palette} tone="info" loading={overview.loading} />
      <Stat label="Verification failures" help="Completions we could not verify with Google. A rising number usually means ad fraud attempts or a misconfigured AdMob unit — investigate before paying out more rewards." value={failures.toLocaleString()} icon={XCircle} tone={failures > 0 ? "danger" : "neutral"} loading={overview.loading} hint={failures > 0 ? "Review reward transactions" : undefined} />
      <Stat label="Pending sessions" help="Ad watches that started but never completed. Users closed the ad early, lost connection, or the app was killed. These cost nothing and grant nothing." value={num(overview.data, "pendingSessions").toLocaleString()} icon={Clock} tone="warning" loading={overview.loading} />
    </div>

    <div className="mt-6 grid gap-6 lg:grid-cols-5">
      <Card className="lg:col-span-2">
        <CardHeader title="Advertising switches" help="The live state of every monetisation switch. This panel is read-only — use Manage to change them. Any warnings below mean the configuration is inconsistent (for example, rewards enabled while ads are off)." description="What is live for users right now." icon={Gift} actions={<Link href="/advertising" className="text-[13px] font-medium text-brand hover:underline">Manage</Link>} />
        <Async query={settings} what="advertising settings">{(data) => <CardBody className="space-y-2.5">
          {switches.map(([key, label]) => <div key={key} className="flex items-center justify-between text-sm">
            <span className="text-muted">{label}</span>
            {yes(data, key) ? <Badge tone="success" dot>On</Badge> : <Badge dot>Off</Badge>}
          </div>)}
          {warnings.length > 0 && <div className="pt-2"><Alert tone="warning" title="Needs attention">{warnings.map((warning) => <p key={warning} className="font-mono text-xs">{warning}</p>)}</Alert></div>}
          {warnings.length === 0 && <p className="flex items-center gap-2 pt-2 text-xs text-muted"><CheckCircle2 className="size-3.5 text-success" />No configuration warnings.</p>}
        </CardBody>}</Async>
      </Card>

      <Card className="lg:col-span-3">
        <CardHeader title="Recent activity" help="The most recent changes any admin made through this console. Use it to see what changed before you edit the same area — two admins working on the same feature can overwrite each other." description="Latest monetisation changes." icon={History} actions={<Link href="/audit" className="text-[13px] font-medium text-brand hover:underline">View all</Link>} />
        <Async query={audit} what="the audit log">{(events) => events.length === 0
          ? <EmptyState icon={History} title="No activity yet" description="Changes made in this console will appear here." />
          : <ul className="divide-y divide-line">{events.map((event, index) => <li key={str(event, "id", String(index))} className="flex items-center justify-between gap-4 px-5 py-3">
            <div className="min-w-0">
              <p className="truncate font-mono text-[13px] text-fg">{str(event, "action_code")}</p>
              <p className="truncate text-xs text-subtle">{str(event, "entity_type")}{str(event, "entity_id") && ` / ${str(event, "entity_id")}`}</p>
            </div>
            <div className="flex shrink-0 items-center gap-3">
              <StatusBadge value={str(event, "outcome", "SUCCESS")} />
              <span className="hidden w-20 text-right text-xs text-subtle sm:block">{ago(str(event, "created_at"))}</span>
            </div>
          </li>)}</ul>}
        </Async>
      </Card>
    </div>

    <h2 className="mt-10 mb-4 text-sm font-semibold text-fg">Jump to</h2>
    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
      {navigation.flatMap((group) => group.items).filter((item) => blurbs[item.href]).map((item) => <Link key={item.href} href={item.href} className="group rounded-xl border border-line bg-surface p-5 shadow-[var(--shadow)] transition hover:border-brand/40 hover:shadow-md">
        <div className="flex items-center justify-between">
          <span className="rounded-lg bg-brand-soft p-2 text-brand"><item.icon className="size-4" /></span>
          <ArrowUpRight className="size-4 text-subtle transition group-hover:text-brand" />
        </div>
        <p className="mt-4 text-sm font-semibold text-fg">{item.label}</p>
        <p className="mt-1 text-[13px] leading-5 text-muted">{blurbs[item.href]}</p>
      </Link>)}
    </div>
  </>;
}
