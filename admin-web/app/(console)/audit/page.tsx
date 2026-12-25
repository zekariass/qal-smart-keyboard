"use client";

import { Fragment, useMemo, useState } from "react";
import { ChevronRight, RefreshCw, ScrollText, Search } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Button, Card, EmptyState, PageHeader, SelectField, StatusBadge, Table, Td, TextField } from "@/components/ui";
import type { Row } from "@/lib/api";
import { cn } from "@/lib/cn";
import { ago, str, when } from "@/lib/data";
import { useQuery } from "@/lib/hooks";

export default function AuditPage() {
  const [limit, setLimit] = useState("100");
  const query = useQuery<Row[]>(`/admin/v1/monetization/audit-events?limit=${limit}`);
  const [search, setSearch] = useState("");
  const [outcome, setOutcome] = useState("ALL");
  const [entity, setEntity] = useState("ALL");
  const [open, setOpen] = useState<string | null>(null);

  const entities = useMemo(() => ["ALL", ...Array.from(new Set((query.data ?? []).map((event) => str(event, "entity_type")))).sort()], [query.data]);

  return <>
    <PageHeader title="Audit log" help="Your accountability trail. Every change made through this console is recorded here permanently — including actions that were refused because the admin lacked permission. Use it to answer 'who changed this?', to undo mistakes, and for compliance reviews. Entries cannot be edited or deleted by anyone."
      description="A permanent record of administrative actions: who did what, to which record, and whether it was allowed."
      actions={<Button variant="secondary" icon={RefreshCw} loading={query.refreshing} onClick={query.reload}>Refresh</Button>} />

    <div className="mb-6"><Alert tone="info" title="Monetisation events only">This view covers advertising, rewards and themes. A cross-domain audit viewer for packs, billing and AI needs a general audit endpoint on the backend (plan step H3.6g).</Alert></div>

    <Card>
      <div className="grid gap-4 border-b border-line p-5 sm:grid-cols-2 lg:grid-cols-4">
        <div className="lg:col-span-2"><TextField label="Search" help="Matches against the action name, the record it touched, and the admin's id — e.g. search a price code to see every change it ever had." value={search} onChange={setSearch} placeholder="Action, record or admin id" /></div>
        <SelectField label="Record type" help="Narrow to one kind of record — e.g. only changes to ad-unit profiles or reward rules." value={entity} onChange={setEntity} options={entities} />
        <SelectField label="Outcome" help="SUCCESS: the action happened. FAILURE: it was attempted but errored. DENIED: the server refused it — usually a missing permission or a violated rule like the four-eyes requirement." value={outcome} onChange={setOutcome} options={["ALL", "SUCCESS", "FAILURE", "DENIED"]} />
      </div>
      <Async query={query} what="the audit log">{(events) => {
        const needle = search.trim().toLowerCase();
        const rows = events.filter((event) => (outcome === "ALL" || str(event, "outcome") === outcome) && (entity === "ALL" || str(event, "entity_type") === entity)
          && (!needle || [str(event, "action_code"), str(event, "entity_type"), str(event, "entity_id"), str(event, "actor_user_id")].some((value) => value.toLowerCase().includes(needle))));
        return rows.length === 0
          ? <EmptyState icon={needle || outcome !== "ALL" || entity !== "ALL" ? Search : ScrollText} title={events.length === 0 ? "No audit events yet" : "No events match these filters"} description={events.length === 0 ? "Administrative actions will be recorded here." : "Try clearing the search or filters."} />
          : <>
            <Table head={[
              { label: "", className: "w-10" },
              { label: "Action", help: "What was done, in machine-readable form — e.g. ADVERTISING_SETTINGS_UPDATE." },
              { label: "Record", help: "The thing that was changed. Click a row with an arrow to see exactly what changed in the detail view." },
              { label: "Admin", help: "The first characters of the admin user's id. The full id is in the row's detail view." },
              { label: "Outcome", help: "Whether the action succeeded, failed, or was denied permission." },
              { label: "When", help: "How long ago it happened. Hover for the exact timestamp." },
            ]}>
              {rows.map((event, index) => {
                const id = str(event, "id", String(index));
                const metadata = event.metadata && typeof event.metadata === "object" && Object.keys(event.metadata).length > 0 ? event.metadata : null;
                const expanded = open === id;
                return <Fragment key={id}>
                  <tr className={cn("transition hover:bg-surface-2/50", metadata && "cursor-pointer")} onClick={() => metadata && setOpen(expanded ? null : id)}>
                    <Td className="pr-0">{metadata && <ChevronRight className={cn("size-4 text-subtle transition", expanded && "rotate-90")} />}</Td>
                    <Td mono className="font-medium">{str(event, "action_code")}</Td>
                    <Td><span className="text-muted">{str(event, "entity_type")}</span>{str(event, "entity_id") && <span className="ml-1.5 font-mono text-[13px]">{str(event, "entity_id")}</span>}</Td>
                    <Td mono className="text-muted">{str(event, "actor_user_id").slice(0, 8) || str(event, "actor_type", "system").toLowerCase()}</Td>
                    <Td><StatusBadge value={str(event, "outcome", "SUCCESS")} /></Td>
                    <Td className="whitespace-nowrap text-muted" ><span title={when(str(event, "created_at"))}>{ago(str(event, "created_at"))}</span></Td>
                  </tr>
                  {expanded && metadata && <tr className="bg-surface-2/40"><td colSpan={6} className="px-5 py-4"><pre className="overflow-x-auto rounded-lg border border-line bg-surface p-4 font-mono text-xs leading-relaxed text-muted">{JSON.stringify(metadata, null, 2)}</pre></td></tr>}
                </Fragment>;
              })}
            </Table>
            <p className="border-t border-line px-5 py-3 text-xs text-subtle">Showing {rows.length} of {events.length} events. Metadata never contains user content, tokens or secrets.</p>
          </>;
      }}</Async>
      <div className="flex items-center justify-end gap-3 border-t border-line px-5 py-3">
        <span className="text-xs text-subtle">Load the latest</span>
        <div className="w-28"><SelectField label="" value={limit} onChange={setLimit} options={["50", "100", "200"]} /></div>
      </div>
    </Card>
  </>;
}
