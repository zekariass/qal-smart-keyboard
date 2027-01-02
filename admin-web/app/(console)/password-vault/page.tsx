"use client";

import { useState } from "react";
import { KeyRound, RefreshCw, Save } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Button, Card, CardHeader, NumberField, PageHeader } from "@/components/ui";
import type { Row } from "@/lib/api";
import { num, when, str } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";

const PATH = "/admin/v1/password-manager/settings";
const MAX = 100000;

function LimitForm({ data, onSaved }: { data: Row; onSaved: () => void }) {
  const { run, busy } = useAction();
  const saved = num(data, "freeEntryLimit", 3);
  const [limit, setLimit] = useState(saved);
  const invalid = !Number.isInteger(limit) || limit < 0 || limit > MAX;

  async function save() {
    const result = await run((call) => call(PATH, "PUT", { expectedRevision: num(data, "revision", 1), freeEntryLimit: limit }), "Free password limit saved");
    if (result.ok) onSaved();
  }

  return <div className="space-y-5 p-5">
    <div className="max-w-sm">
      <NumberField label="Free passwords per account" min={0} max={MAX} value={limit} onChange={setLimit}
        help="How many entries an account without Premium can keep in the password vault. Logins and secure notes count the same: the vault is encrypted on the phone, so the server cannot tell them apart."
        hint="Starts at 3. 0 means saving any password needs Premium." />
    </div>
    {invalid && <Alert tone="warning" title="Check the number">Use a whole number from 0 to 100,000.</Alert>}
    {!invalid && limit < saved && <Alert tone="info" title="Nobody loses a password">People who already saved more than {limit} keep all of them and can still use, edit and delete them. To add a new one they need Premium.</Alert>}
    <div className="flex items-center justify-between gap-3">
      <p className="text-xs text-subtle">{str(data, "updatedAt") && `Last changed ${when(str(data, "updatedAt"))}`}</p>
      <div className="flex items-center gap-3">
        {limit !== saved && <Button variant="secondary" onClick={() => setLimit(saved)} disabled={busy}>Undo changes</Button>}
        <Button icon={Save} loading={busy} disabled={limit === saved || invalid} onClick={() => void save()}>Save</Button>
      </div>
    </div>
  </div>;
}

export default function PasswordVaultPage() {
  const settings = useQuery<Row>(PATH);
  return <>
    <PageHeader title="Password vault"
      help="The password vault is a Premium feature with a small free allowance. Everyone who signs up can save a few passwords for free; saving more needs Premium, which has no limit."
      description="How many passwords people can save for free before they need Premium."
      actions={<Button variant="secondary" icon={RefreshCw} onClick={settings.reload}>Refresh</Button>} />
    <Card>
      <CardHeader icon={KeyRound} title="Free limit" description="Applies to the next password someone adds. No new app version is needed."
        help="If someone else saved in the meantime, saving fails with a conflict: press Refresh and try again." />
      <Async query={settings} what="password vault settings">{(row) => <LimitForm key={num(row, "revision")} data={row} onSaved={settings.reload} />}</Async>
    </Card>
  </>;
}
