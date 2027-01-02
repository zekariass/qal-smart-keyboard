"use client";

import { useState, type FormEvent } from "react";
import { ArrowLeft, Crown, RefreshCw, Search, UserRound, Users } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, CopyButton, Definition, EmptyState, PageHeader, SelectField, StatusBadge, Table, Td, TextField } from "@/components/ui";
import type { Row } from "@/lib/api";
import { str, titleCase, when } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";

const REASONS = [
  { value: "STORE_REVIEW", label: "App store reviewer" },
  { value: "TESTER", label: "Tester" },
  { value: "SUPPORT", label: "Support (making up for a problem)" },
  { value: "GIFT", label: "Gift" },
  { value: "OTHER", label: "Other" },
];

const SOURCES: Record<string, string> = {
  PAYMENT: "Paid (ArifPay or Chapa)", STORE: "Google Play", ADMIN_GRANT: "Given by an admin", PROMOTION: "Promotion", PARTNER: "Partner",
};

/** The value of a date input for a day, in this computer's time zone. */
function dayOf(date: Date): string {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
}

function monthsAhead(months: number): string {
  const date = new Date();
  date.setMonth(date.getMonth() + months);
  return dayOf(date);
}

function contactOf(user: Row): string {
  return str(user, "email") || str(user, "phone") || str(user, "displayName") || str(user, "userId");
}

function PlanBadge({ user }: { user: Row }) {
  const plan = str(user, "planCode");
  if (!plan) return <Badge tone="warning">None</Badge>;
  return <Badge tone={plan === "PREMIUM" ? "brand" : "neutral"}>{titleCase(plan)}</Badge>;
}

function PremiumCard({ detail, onChanged }: { detail: Row; onChanged: () => void }) {
  const { run, busy } = useAction();
  const user = detail.user as Row;
  const path = `/admin/v1/users/${str(user, "userId")}/premium`;
  const granted = str(detail, "grantedPremiumUntil");
  const [until, setUntil] = useState(() => granted ? dayOf(new Date(granted)) : monthsAhead(3));
  const [reason, setReason] = useState("TESTER");
  const [removing, setRemoving] = useState(false);
  const eligible = str(user, "accountType") === "REGISTERED" && str(user, "accountStatus") === "ACTIVE";

  async function give() {
    // Until the end of the chosen day on this computer's clock.
    const result = await run((call) => call(path, "PUT", { until: new Date(`${until}T23:59:59`).toISOString(), reason }), "Premium given");
    if (result.ok) onChanged();
  }

  async function remove() {
    const result = await run((call) => call(path, "DELETE"), "Premium removed");
    setRemoving(false);
    if (result.ok) onChanged();
  }

  return <Card>
    <CardHeader icon={Crown} title="Give Premium"
      description="Free of charge, until the date you choose. Useful for app store reviewers and testers."
      help="This never touches a subscription the person paid for: if they also pay, both run side by side. Needs the SUPER_ADMIN role, and every change is recorded in the audit trail with your account and the reason." />
    <CardBody className="space-y-5">
      {granted && <Alert tone="success" title={`Has Premium from an admin until ${when(granted)}`}
        action={<Button size="sm" variant="secondary" onClick={() => setRemoving(true)} disabled={busy}>Remove</Button>}>Choose another date below to move the end.</Alert>}
      {!eligible && <Alert tone="warning" title="Not possible for this account">Premium can be given only to an active account that has signed up.</Alert>}
      <div className="grid gap-4 sm:grid-cols-2">
        <div>
          <TextField label="Until" type="date" value={until} onChange={setUntil} disabled={!eligible} hint="Premium stops by itself at the end of this day." />
          <div className="mt-2 flex flex-wrap gap-2">
            {[[1, "1 month"], [3, "3 months"], [12, "1 year"]].map(([months, label]) =>
              <Button key={label} size="sm" variant="ghost" disabled={!eligible} onClick={() => setUntil(monthsAhead(Number(months)))}>{label}</Button>)}
          </div>
        </div>
        <SelectField label="Reason" value={reason} onChange={setReason} options={REASONS} disabled={!eligible} hint="Kept in the audit trail." />
      </div>
      <div className="flex justify-end">
        <Button icon={Crown} loading={busy} disabled={!eligible || !until} onClick={() => void give()}>{granted ? "Change the end date" : "Give Premium"}</Button>
      </div>
    </CardBody>
    <ConfirmDialog open={removing} title="Remove Premium?" confirmLabel="Remove Premium" tone="danger" busy={busy}
      message="The Premium an admin gave ends now. A subscription the person paid for is not affected. Saved passwords are kept."
      onConfirm={() => void remove()} onClose={() => setRemoving(false)} />
  </Card>;
}

function UserDetail({ userId, onBack }: { userId: string; onBack: () => void }) {
  const query = useQuery<Row>(`/admin/v1/users/${userId}`);
  return <>
    <div className="mb-5 flex flex-wrap items-center justify-between gap-3">
      <Button variant="ghost" icon={ArrowLeft} onClick={onBack}>Back to the results</Button>
      <Button variant="secondary" icon={RefreshCw} loading={query.refreshing} onClick={query.reload}>Refresh</Button>
    </div>
    <Async query={query} what="this account">{(detail) => {
      const user = detail.user as Row;
      const subscriptions = (detail.subscriptions ?? []) as Row[];
      return <div className="space-y-6">
        <Card>
          <CardHeader icon={UserRound} title={contactOf(user)} description="Account data only. Nothing this person typed or saved is ever shown here."
            actions={<CopyButton value={str(user, "userId")} label="Copy id" />} />
          <CardBody><Definition items={[
            ["Email", str(user, "email")], ["Phone", str(user, "phone")], ["Name", str(user, "displayName")],
            ["Account", <StatusBadge key="status" value={str(user, "accountStatus")} />],
            ["Plan now", <span key="plan" className="inline-flex flex-wrap items-center gap-2"><PlanBadge user={user} />{str(user, "planUntil") && <span className="text-muted">until {when(str(user, "planUntil"))}</span>}</span>],
            ["Signed up", when(str(user, "createdAt"))], ["Last sign-in", when(str(user, "lastLoginAt"))],
          ]} /></CardBody>
        </Card>
        <PremiumCard key={str(detail, "grantedPremiumUntil")} detail={detail} onChanged={query.reload} />
        <Card>
          <CardHeader title="Subscriptions" description="Newest first, ended ones included." />
          {subscriptions.length === 0
            ? <EmptyState icon={Crown} title="No subscriptions" description="This person has never had Premium." />
            : <Table head={["Plan", "Where from", "Status", "From", "Until"]}>
              {subscriptions.map((row) => <tr key={str(row, "subscriptionId")}>
                <Td>{titleCase(str(row, "planCode"))}</Td>
                <Td className="text-muted">{SOURCES[str(row, "source")] ?? titleCase(str(row, "source"))}</Td>
                <Td><StatusBadge value={str(row, "status")} /></Td>
                <Td className="whitespace-nowrap text-muted">{when(str(row, "periodStart"))}</Td>
                <Td className="whitespace-nowrap text-muted">{when(str(row, "periodEnd"))}</Td>
              </tr>)}
            </Table>}
        </Card>
      </div>;
    }}</Async>
  </>;
}

export default function UsersPage() {
  const { run, busy } = useAction();
  const [text, setText] = useState("");
  const [found, setFound] = useState<Row[] | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const query = text.trim();

  async function search() {
    if (query.length < 3) return;
    const result = await run((call) => call<{ items: Row[] }>("/admin/v1/users/search", "POST", { query }));
    if (result.ok) { setFound(result.value.items); setSelected(null); }
  }

  return <>
    <PageHeader title="Users"
      help="Look up someone's account to see their plan, or give them Premium without payment. Searching needs the SUPPORT or SUPER_ADMIN role; giving Premium needs SUPER_ADMIN."
      description="Find an account, see its plan, and give or remove Premium by hand." />
    {selected
      ? <UserDetail userId={selected} onBack={() => { setSelected(null); void search(); }} />
      : <Card>
        <form onSubmit={(event: FormEvent) => { event.preventDefault(); void search(); }} className="flex flex-wrap items-end gap-3 border-b border-line p-5">
          <div className="min-w-64 flex-1"><TextField label="Email or phone number" value={text} onChange={setText} placeholder="name@example.com or 0911..."
            help="The beginning is enough, at least 3 characters. A full account id works too." /></div>
          <Button type="submit" icon={Search} loading={busy} disabled={query.length < 3}>Search</Button>
        </form>
        {found === null
          ? <EmptyState icon={Users} title="Search for an account" description="Type the start of an email address or phone number." />
          : found.length === 0
            ? <EmptyState icon={Search} title="No account found" description="Check the spelling. Guests have no email or phone number and cannot be found this way." />
            : <>
              <Table head={["Account", "Name", "Status", "Plan", "Signed up", { label: "", className: "w-24" }]}>
                {found.map((user) => <tr key={str(user, "userId")} className="transition hover:bg-surface-2/50">
                  <Td className="font-medium">{contactOf(user)}</Td>
                  <Td className="text-muted">{str(user, "displayName") || "—"}</Td>
                  <Td><StatusBadge value={str(user, "accountStatus")} /></Td>
                  <Td><PlanBadge user={user} /></Td>
                  <Td className="whitespace-nowrap text-muted">{when(str(user, "createdAt"))}</Td>
                  <Td><Button size="sm" variant="secondary" onClick={() => setSelected(str(user, "userId"))}>Open</Button></Td>
                </tr>)}
              </Table>
              {found.length >= 20 && <p className="border-t border-line px-5 py-3 text-xs text-subtle">Showing the newest 20. Type more to narrow it down.</p>}
            </>}
      </Card>}
  </>;
}
