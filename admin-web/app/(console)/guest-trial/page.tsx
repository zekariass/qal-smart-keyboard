"use client";

import { useState } from "react";
import { Gauge, RefreshCw, Save, ShieldCheck, Users } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Button, Card, CardHeader, NumberField, PageHeader, Stat } from "@/components/ui";
import type { Row } from "@/lib/api";
import { num, str } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";

const PATH = "/admin/v1/guest-trial/settings";

type Form = { verified: number; basic: number; perConnection: number; pool: number };

function formOf(data: Row): Form {
  return {
    verified: num(data, "verifiedDailyCredits", 5),
    basic: num(data, "basicDailyCredits", 2),
    perConnection: num(data, "basicGuestsPerConnectionPerDay", 10),
    pool: num(data, "dailyPoolCredits", 2000),
  };
}

function SettingsForm({ data, onSaved }: { data: Row; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState<Form>(() => formOf(data));
  const set = (patch: Partial<Form>) => setForm((current) => ({ ...current, ...patch }));
  const saved = formOf(data);
  const changed = (Object.keys(form) as Array<keyof Form>).some((key) => form[key] !== saved[key]);
  const invalid = form.verified < 0 || form.verified > 1000 || form.basic < 0 || form.basic > 1000
    || form.perConnection < 1 || form.perConnection > 100000 || !Number.isInteger(form.perConnection) || form.pool < 0 || form.pool > 10000000;

  async function save() {
    const body = {
      expectedRevision: num(data, "revision", 1),
      verifiedDailyCredits: form.verified,
      basicDailyCredits: form.basic,
      basicGuestsPerConnectionPerDay: form.perConnection,
      dailyPoolCredits: form.pool,
    };
    const result = await run((call) => call(PATH, "PUT", body), "Guest trial settings saved");
    if (result.ok) onSaved();
  }

  return <div className="space-y-5 p-5">
    <div className="grid gap-4 sm:grid-cols-2">
      <NumberField label="Free credits a day: verified guest" min={0} max={1000} value={form.verified} onChange={(value) => set({ verified: value })}
        help="A guest whose phone passed Google Play Integrity (a genuine phone with the app from Google Play). Only possible once Play Integrity is set up; until then every guest is a basic guest."
        hint="Default 5. 0 gives these guests no free credits." />
      <NumberField label="Free credits a day: basic guest" min={0} max={1000} value={form.basic} onChange={(value) => set({ basic: value })}
        help="Every other guest: Play Integrity not set up yet, a phone without Google Play services, the sideloaded app, or a phone that failed the check. They can still try AI, just a little less."
        hint="Default 2. 0 gives these guests no free credits." />
      <NumberField label="New basic guests per connection a day" min={1} max={100000} value={form.perConnection} onChange={(value) => set({ perConnection: Math.round(value) })}
        help="How many new basic guests one internet connection may create in a day (counted from midnight UTC) that still get free credits on their first day. Later ones are still created but get no free credits that day, so the app asks them to sign up. Many people in Ethiopia share one mobile-network address, so keep this generous. Verified guests are never limited. The address itself is never stored."
        hint="Default 10." />
      <NumberField label="Daily pool for all guests (credits)" min={0} max={10000000} value={form.pool} onChange={(value) => set({ pool: value })}
        help="The most free credits all guests together can receive in one day. When it is used up, guests get no more free credits until the next day and the app asks them to sign up. Registered users are never affected. Raise it when you see many real guests; lower it if costs grow."
        hint="Default 2,000. 0 turns guest free credits off." />
    </div>
    {invalid && <Alert tone="warning" title="Check the numbers">Free credits: 0 to 1,000. Guests per connection: a whole number from 1 to 100,000. Pool: 0 to 10,000,000.</Alert>}
    <div className="flex items-center justify-end gap-3">
      {changed && <Button variant="secondary" onClick={() => setForm(saved)} disabled={busy}>Undo changes</Button>}
      <Button icon={Save} loading={busy} disabled={!changed || invalid} onClick={() => void save()}>Save</Button>
    </div>
  </div>;
}

export default function GuestTrialPage() {
  const settings = useQuery<Row>(PATH);
  const data = settings.data;
  const granted = num(data, "poolGrantedCredits");
  const pool = num(data, "dailyPoolCredits");

  return <>
    <PageHeader title="Guest trial"
      help="Guests can try AI without signing up; they must sign up to buy. Each guest gets a few free credits a day. These numbers decide how many, and put a ceiling on what free guest use can cost you per day. Changes apply to the next free credits handed out; nobody needs a new app version."
      description="Free daily AI credits for people who have not signed up yet, and the limits that keep their cost bounded."
      actions={<Button variant="secondary" icon={RefreshCw} onClick={settings.reload}>Refresh</Button>} />

    <div className="space-y-6">
      <div className="grid gap-4 md:grid-cols-3">
        <Stat label="Given to guests today" icon={Gauge} loading={!data} value={`${granted.toLocaleString()} / ${pool.toLocaleString()}`}
          hint={data ? `Day ${str(data, "poolDay")} (${str(data, "marketTimeZone")})` : undefined}
          help="Free credits all guests have received today, out of the daily pool. The day starts at midnight in the market time zone, when guests' free credits renew." />
        <Stat label="Verified guest" icon={ShieldCheck} tone="success" loading={!data} value={`${num(data, "verifiedDailyCredits")} a day`}
          help="Phones that passed Google Play Integrity." />
        <Stat label="Basic guest" icon={Users} tone="info" loading={!data} value={`${num(data, "basicDailyCredits")} a day`}
          help="Every other phone or build." />
      </div>

      <Card>
        <CardHeader icon={Gauge} title="Numbers" description="Saved together; every change is recorded in the audit log with the old and new values."
          help="If someone else saved in the meantime, saving fails with a conflict: press Refresh and try again." />
        <Async query={settings} what="guest trial settings">{(row) => <SettingsForm key={num(row, "revision")} data={row} onSaved={settings.reload} />}</Async>
      </Card>
    </div>
  </>;
}
