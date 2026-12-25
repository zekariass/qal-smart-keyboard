"use client";

import { useRef, useState, type DragEvent } from "react";
import { Archive, Check, CheckCheck, Database, FileUp, KeyRound, Package, Rocket, Search, ShieldAlert, ShieldCheck, UploadCloud } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Badge, Button, Card, CardBody, CardHeader, ConfirmDialog, CopyButton, Definition, EmptyState, InfoTip, Modal, NumberField, PageHeader, SelectField, StatusBadge, Switch, Table, Tabs, Td, TextArea, TextField } from "@/components/ui";
import { uploadBinary, type Row } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { cn } from "@/lib/cn";
import { bytes, csv, str, when } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";
import { storage } from "@/lib/storage";

const MAX_CONTAINER_BYTES = 33_685_504;
const RECENT_KEY = "qalAdminRecentPacks";

type Resource = {
  id: string; languageCode: string; resourceType: string; version: string; platform: string; state: string; channel: string; rolloutPercentage: number;
  minAppVersion?: string; sha256: string; sizeBytes?: number; containerSizeBytes?: number; licenseCode?: string; signatureKeyId?: string; artifactUri: string;
  datasetCodes: string[]; releaseNotes?: string; publishedAt?: string; createdAt: string; updatedAt: string;
};
type Recent = { id: string; label: string };

function loadRecent(): Recent[] {
  try {
    const parsed: unknown = JSON.parse(storage.get("session", RECENT_KEY) ?? "[]");
    return Array.isArray(parsed) ? parsed as Recent[] : [];
  } catch {
    return [];
  }
}

function remember(resource: Resource): Recent[] {
  const entry = { id: resource.id, label: `${resource.languageCode} · ${resource.resourceType} · v${resource.version}` };
  const next = [entry, ...loadRecent().filter((item) => item.id !== resource.id)].slice(0, 12);
  storage.set("session", RECENT_KEY, JSON.stringify(next));
  return next;
}

const steps = ["Uploaded", "Staged", "Published", "Retired"];
function stepIndex(state: string): number {
  return state === "DRAFT" ? 0 : state === "STAGED" ? 1 : state === "PUBLISHED" ? 2 : 3;
}

function Stepper({ state }: { state: string }) {
  const current = stepIndex(state);
  return <ol className="flex items-center">
    {steps.map((step, index) => <li key={step} className={cn("flex items-center", index < steps.length - 1 && "flex-1")}>
      <span className={cn("flex size-6 shrink-0 items-center justify-center rounded-full text-[11px] font-semibold", index < current ? "bg-success text-white" : index === current ? (state === "REVOKED" ? "bg-danger text-white" : "bg-brand text-brand-fg") : "bg-surface-2 text-subtle")}>
        {index < current ? <Check className="size-3.5" /> : index + 1}
      </span>
      <span className={cn("ml-2 text-xs font-medium", index === current ? "text-fg" : "text-subtle")}>{step}</span>
      {index < steps.length - 1 && <span className={cn("mx-3 h-px flex-1", index < current ? "bg-success" : "bg-line")} />}
    </li>)}
  </ol>;
}

function PublishModal({ resource, onClose, onDone }: { resource: Resource; onClose: () => void; onDone: (resource: Resource) => void }) {
  const { run, busy } = useAction();
  const [channel, setChannel] = useState("BETA");
  const [rollout, setRollout] = useState(resource.rolloutPercentage || 10);
  const [minApp, setMinApp] = useState(resource.minAppVersion ?? "");
  const [notes, setNotes] = useState(resource.releaseNotes ?? "");

  async function publish() {
    const body: Row = { channel, rolloutPercentage: rollout, releaseNotes: notes };
    if (minApp.trim()) body.minAppVersion = minApp.trim();
    const result = await run((call) => call<Resource>(`/admin/v1/language-resources/${resource.id}/publish`, "POST", body), `Published to ${channel}`);
    if (result.ok) { onDone(result.value); onClose(); }
  }

  return <Modal open onClose={onClose} title="Publish resource" description={`${resource.languageCode} · ${resource.resourceType} · v${resource.version}`}
    footer={<><Button variant="secondary" onClick={onClose}>Cancel</Button><Button icon={Rocket} loading={busy} onClick={() => void publish()}>Publish to {channel}</Button></>}>
    <div className="space-y-4">
      {channel === "STABLE" && <Alert tone="warning" title="Needs a second administrator">Publishing to STABLE requires an approval from a different admin first (four-eyes, Review D25). The server refuses it otherwise.</Alert>}
      <div className="grid gap-4 sm:grid-cols-2">
        <SelectField label="Release channel" help="BETA reaches only users who opted in to early access — use it to test in the wild. STABLE reaches everyone, and for safety it requires a different admin to have approved this exact pack first." value={channel} options={[{ value: "BETA", label: "Beta" }, { value: "STABLE", label: "Stable" }]} onChange={setChannel} />
        <NumberField label="Rollout percentage" help="The share of eligible devices that receive this pack, chosen at random. Start low (10%) and raise it once you are confident — a bad pack at 100% reaches everyone at once. You can raise it later by publishing again." min={0} max={100} value={rollout} onChange={(value) => setRollout(Math.min(100, value))} hint="Share of devices that receive it." />
      </div>
      <div className="px-1"><input type="range" min={0} max={100} value={rollout} onChange={(event) => setRollout(Number(event.target.value))} className="w-full accent-[var(--brand)]" aria-label="Rollout percentage" /></div>
      <TextField label="Minimum app version" help="Only devices running this app version or newer receive the pack. Use it when the pack depends on newer app features; older devices simply never see it." value={minApp} onChange={setMinApp} placeholder="e.g. 1.4.0" hint="Leave empty to keep the current value." />
      <TextArea label="Release notes" help="What changed in this version, for your team and support. Shown to admins, not end users." rows={3} value={notes} onChange={setNotes} />
    </div>
  </Modal>;
}

function ResourcePanel({ id, onUpdated }: { id: string; onUpdated: (resource: Resource) => void }) {
  const query = useQuery<Resource>(`/admin/v1/language-resources/${id}`);
  const { run, busy } = useAction();
  const [publishing, setPublishing] = useState<Resource | null>(null);
  const [retiring, setRetiring] = useState(false);

  async function act(resource: Resource, action: "stage" | "stable-approval" | "retire", message: string) {
    const result = await run((call) => call<Resource>(`/admin/v1/language-resources/${resource.id}/${action}`, "POST"), message);
    if (result.ok) { onUpdated(result.value); query.reload(); }
    setRetiring(false);
  }

  return <Card>
    <Async query={query} what="this resource" skeleton={<div className="p-5"><div className="skeleton h-48 rounded-lg" /></div>}>{(resource) => <>
      <CardHeader icon={Package} title={`${resource.languageCode} · ${resource.resourceType.replace(/_/g, " ").toLowerCase()}`}
        help="One published unit of language content — for example an Amharic dictionary or a transliteration rule set. The stepper shows where it is in its lifecycle: uploaded (draft), verified and staged, live (published), or withdrawn (retired). The buttons below are the only actions valid for its current state."
        description={<span className="font-mono text-xs">v{resource.version} · {resource.platform.toLowerCase()} · {resource.id}</span>}
        actions={<><StatusBadge value={resource.state} /><Badge>{resource.channel.toLowerCase()} {resource.rolloutPercentage}%</Badge></>} />
      <CardBody className="space-y-6">
        <div className="flex items-center gap-2">
          <div className="min-w-0 flex-1"><Stepper state={resource.state} /></div>
          <InfoTip text="The lifecycle of a pack. Uploaded: verified but invisible to devices. Staged: re-signed and available to staff internally for testing. Published: live for users on the chosen channel. Retired: withdrawn — existing installs keep working, new devices no longer receive it. Publishing to the stable channel additionally requires approval by a second admin." />
        </div>

        <div className="flex flex-wrap gap-2 rounded-xl border border-line bg-surface-2/50 p-3">
          {resource.state === "DRAFT" && <Button icon={ShieldCheck} loading={busy} onClick={() => void act(resource, "stage", "Staged on the internal channel")}>Stage on internal channel</Button>}
          {(resource.state === "STAGED" || resource.state === "PUBLISHED") && <>
            <Button variant="secondary" icon={CheckCheck} loading={busy} onClick={() => void act(resource, "stable-approval", "Approved for STABLE")}>Approve for STABLE</Button>
            <Button icon={Rocket} onClick={() => setPublishing(resource)}>Publish…</Button>
          </>}
          {resource.state === "PUBLISHED" && <Button variant="danger" icon={Archive} onClick={() => setRetiring(true)}>Retire</Button>}
          {(resource.state === "RETIRED" || resource.state === "REVOKED") && <p className="px-1 py-1 text-[13px] text-muted">This resource is {resource.state.toLowerCase()} and can no longer change.</p>}
          {resource.state === "DRAFT" && <p className="self-center px-1 text-[13px] text-muted">Drafts are invisible to devices. Staging re-signs the pack with the server key.</p>}
        </div>

        <Definition items={[
          ["Language", resource.languageCode], ["Type", resource.resourceType], ["Version", `v${resource.version}`], ["Platform", resource.platform],
          ["Licence", resource.licenseCode ?? ""], ["Signing key", resource.signatureKeyId ? <span className="font-mono text-[13px]">{resource.signatureKeyId}</span> : ""],
          ["Artifact size", bytes(resource.sizeBytes)], ["Container size", bytes(resource.containerSizeBytes)],
          ["Minimum app version", resource.minAppVersion ?? ""], ["Published", resource.publishedAt ? when(resource.publishedAt) : ""],
          ["Datasets", resource.datasetCodes.length ? <div className="flex flex-wrap gap-1">{resource.datasetCodes.map((code) => <Badge key={code}>{code}</Badge>)}</div> : ""],
          ["Updated", when(resource.updatedAt)],
        ]} />
        <div>
          <p className="text-xs font-medium tracking-wide text-subtle uppercase">SHA-256</p>
          <div className="mt-1 flex items-center justify-between gap-3 rounded-lg bg-surface-2 px-3 py-2"><code className="min-w-0 truncate font-mono text-xs">{resource.sha256}</code><CopyButton value={resource.sha256} /></div>
        </div>
        {resource.releaseNotes && <div><p className="text-xs font-medium tracking-wide text-subtle uppercase">Release notes</p><p className="mt-1 text-sm leading-6 whitespace-pre-wrap text-fg">{resource.releaseNotes}</p></div>}
      </CardBody>
      {publishing && <PublishModal resource={publishing} onClose={() => setPublishing(null)} onDone={(updated) => { onUpdated(updated); query.reload(); }} />}
      <ConfirmDialog open={retiring} tone="danger" busy={busy} title="Retire this resource?" confirmLabel="Retire" onClose={() => setRetiring(false)} onConfirm={() => void act(resource, "retire", "Resource retired")}
        message="Devices stop being offered this version. Installed copies keep working. This is recorded in the audit log." />
    </>}</Async>
  </Card>;
}

function UploadCard({ onUploaded }: { onUploaded: (resource: Resource) => void }) {
  const { token } = useAuth();
  const { run, busy } = useAction();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [datasets, setDatasets] = useState("");
  const [over, setOver] = useState(false);
  const tooLarge = !!file && file.size > MAX_CONTAINER_BYTES;

  function drop(event: DragEvent) {
    event.preventDefault();
    setOver(false);
    setFile(event.dataTransfer.files[0] ?? null);
  }

  async function upload() {
    if (!file) return;
    const query = csv(datasets).map((code) => `datasetCode=${encodeURIComponent(code)}`).join("&");
    const result = await run(() => uploadBinary<Resource>(token, `/admin/v1/language-resources${query ? `?${query}` : ""}`, file), "Pack uploaded and verified");
    if (result.ok) { setFile(null); setDatasets(""); onUploaded(result.value); }
  }

  return <Card>
    <CardHeader icon={UploadCloud} title="Upload a pack" help="A .pack file is the signed container the build pipeline produces — it bundles a keyboard layout, dictionary or other language data. Uploading only creates a draft: nothing reaches users until you stage and publish it. The server rejects unsigned, unlicensed or oversized containers automatically."
      description="The container is verified (signature, licence, limits) before anything is stored." />
    <CardBody className="space-y-4">
      <div
        onDragOver={(event) => { event.preventDefault(); setOver(true); }} onDragLeave={() => setOver(false)} onDrop={drop}
        className={cn("flex flex-col items-center rounded-xl border-2 border-dashed px-4 py-8 text-center transition", over ? "border-brand bg-brand-soft" : "border-line-strong bg-surface-2/40")}
      >
        <FileUp className="size-7 text-subtle" />
        {file
          ? <p className="mt-3 text-sm font-medium text-fg">{file.name} <span className="font-normal text-muted">· {bytes(file.size)}</span></p>
          : <p className="mt-3 text-sm text-muted">Drag a <span className="font-mono">.pack</span> file here, or</p>}
        <Button className="mt-3" size="sm" variant="secondary" onClick={() => input.current?.click()}>{file ? "Choose another" : "Browse files"}</Button>
        <input ref={input} type="file" accept=".pack,application/octet-stream" className="hidden" onChange={(event) => setFile(event.target.files?.[0] ?? null)} />
      </div>
      {tooLarge && <Alert tone="danger">This file is {bytes(file.size)}. The container limit is {bytes(MAX_CONTAINER_BYTES)}.</Alert>}
      <TextField label="Dataset codes" help="Which source datasets this pack was built from. Recording them matters legally: each dataset carries a licence, and the server blocks the upload if a licence forbids distribution. Register datasets on the Datasets tab before referencing them here." mono value={datasets} onChange={setDatasets} placeholder="am-wordlist-1, am-corpus-2" hint="Comma-separated. Each must be registered on the Datasets tab first." />
      <Button className="w-full" icon={UploadCloud} loading={busy} disabled={!file || tooLarge} onClick={() => void upload()}>Upload and verify</Button>
    </CardBody>
  </Card>;
}

function DatasetsTab() {
  const { run, busy } = useAction();
  const [text, setText] = useState("");
  const [results, setResults] = useState<Row[]>([]);
  const input = useRef<HTMLInputElement>(null);

  let records: unknown[] | null = null;
  let parseError = "";
  if (text.trim()) {
    try {
      const parsed: unknown = JSON.parse(text);
      records = Array.isArray(parsed) ? parsed : (parsed as { datasets?: unknown[] })?.datasets ?? null;
      if (!Array.isArray(records)) { records = null; parseError = "Expected a JSON array or an object with a \"datasets\" array."; }
    } catch (cause) {
      parseError = cause instanceof Error ? cause.message : "Invalid JSON";
    }
  }

  async function register() {
    const result = await run((call) => call<{ items: Row[] }>("/admin/v1/language-datasets", "POST", { datasets: records }), "Datasets registered");
    if (result.ok) setResults(result.value.items);
  }

  return <div className="grid gap-6 lg:grid-cols-2">
    <Card>
      <CardHeader icon={Database} title="Register datasets" help="A dataset is a raw source of language data (a word list, a corpus) with a licence. Before a pack may reference one, it must be registered here so the licence is on record. The pack build pipeline produces the manifest file for you — you rarely type this by hand."
        description="Paste or load a datasets.manifest.json produced by the pack build." actions={<Button size="sm" variant="secondary" onClick={() => input.current?.click()}>Load file</Button>} />
      <input ref={input} type="file" accept=".json,application/json" className="hidden" onChange={(event) => { void event.target.files?.[0]?.text().then(setText); event.target.value = ""; }} />
      <CardBody className="space-y-4">
        <TextArea label="Manifest JSON" help="One entry per dataset: its code, licence and origin. Easiest is the Load file button — the pack build writes this file for you." rows={12} mono invalid={!!parseError} value={text} onChange={setText} />
        {parseError && <p className="text-[13px] text-danger">{parseError}</p>}
        {records && <p className="text-[13px] text-muted">{records.length} dataset{records.length === 1 ? "" : "s"} ready to register.</p>}
        <Button icon={Database} loading={busy} disabled={!records || records.length === 0} onClick={() => void register()}>Register datasets</Button>
      </CardBody>
    </Card>
    <Card>
      <CardHeader title="Result" help="What the server did with each dataset in your manifest. Existing means it was already on record and nothing changed — re-registering is always safe." description="Datasets already registered are left unchanged." />
      {results.length === 0 ? <EmptyState icon={Database} title="Nothing registered yet" description="Registered datasets show up here with their licence review status." />
        : <Table head={[
          { label: "Dataset", help: "The code packs use to reference this dataset." },
          { label: "Licence", help: "The licence the data is distributed under. The server uses it to decide whether packs built from this data may be published." },
          { label: "Review", help: "Whether the licence has been legally reviewed. Packs using unreviewed datasets cannot be published." },
          { label: "Outcome", help: "Created means newly registered; Existing means it was already on record." },
        ]}>{results.map((item) => <tr key={str(item, "datasetCode")}>
          <Td mono>{str(item, "datasetCode")}</Td><Td>{str(item, "licenseCode")}</Td><Td><StatusBadge value={str(item, "reviewStatus", "PENDING")} /></Td>
          <Td>{item.created === true ? <Badge tone="success">Created</Badge> : <Badge>Existing</Badge>}</Td>
        </tr>)}</Table>}
    </Card>
  </div>;
}

function KeysTab() {
  const signer = useQuery<Row>("/admin/v1/pack-signer");
  const { run, busy } = useAction();
  const [form, setForm] = useState({ keyId: "", publicKey: "", endorse: true });
  const [confirm, setConfirm] = useState<{ action: "retire" | "revoke"; keyId: string } | null>(null);
  const [target, setTarget] = useState("");

  async function register(keyId: string, publicKey: string, endorse: boolean) {
    const result = await run((call) => call("/admin/v1/resource-signing-keys", "POST", { keyId, publicKey, endorse }), "Signing key registered");
    if (result.ok) { signer.reload(); setForm({ keyId: "", publicKey: "", endorse: true }); }
  }

  async function lifecycle() {
    if (!confirm) return;
    const result = await run((call) => call(`/admin/v1/resource-signing-keys/${encodeURIComponent(confirm.keyId)}/${confirm.action}`, "POST"), confirm.action === "retire" ? "Key retired" : "Key revoked");
    if (result.ok) { signer.reload(); setTarget(""); }
    setConfirm(null);
  }

  return <div className="grid gap-6 lg:grid-cols-2">
    <Card>
      <CardHeader icon={KeyRound} title="Server signing key" help="Every pack a device downloads carries a cryptographic signature proving it came from us. This is the public half of the server's key — devices use it to verify packs. The private half never leaves the server. You do not need to do anything here unless the key was just rotated."
        description="The key that signs staged and published packs." />
      <Async query={signer} what="the pack signer">{(data) => <CardBody className="space-y-4">
        <Definition items={[["Key id", <span key="k" className="font-mono text-[13px]">{str(data, "keyId")}</span>], ["Algorithm", str(data, "algorithm")], ["Status", str(data, "status") ? <StatusBadge key="s" value={str(data, "status")} /> : "Not registered"], ["Registered", data.registered === true ? <Badge key="r" tone="success" dot>Yes</Badge> : <Badge key="r" tone="warning" dot>No</Badge>]]} />
        <div><p className="text-xs font-medium tracking-wide text-subtle uppercase">Public key (Ed25519, base64)</p>
          <div className="mt-1 flex items-center justify-between gap-3 rounded-lg bg-surface-2 px-3 py-2"><code className="min-w-0 truncate font-mono text-xs">{str(data, "publicKey")}</code><CopyButton value={str(data, "publicKey")} /></div></div>
        {data.registered !== true && <Alert tone="warning" title="This key is not registered yet" action={<Button size="sm" loading={busy} onClick={() => void register(str(data, "keyId"), str(data, "publicKey"), false)}>Register</Button>}>Staging fails until the server key is registered.</Alert>}
      </CardBody>}</Async>
    </Card>

    <div className="space-y-6">
      <Card>
        <CardHeader icon={ShieldCheck} title="Register another key" help="Advanced — rarely needed. If the build pipeline signs .pack files itself, its public key must be registered here or uploads are rejected. Most teams only ever use the server key and never touch this."
          description="For example a build-pipeline key that signs uploads." />
        <CardBody className="space-y-4">
          <TextField label="Key id" help="A unique name for this key, e.g. build-pipeline-2026. It is embedded in signatures, so it must not change once used." mono value={form.keyId} onChange={(value) => setForm({ ...form, keyId: value })} hint="Letters, digits, dot, underscore, hyphen." />
          <TextField label="Public key" help="The public half of the signing key pair, base64-encoded. Whoever generates the key pair (usually the build pipeline) gives you this. The private half stays with them." mono value={form.publicKey} onChange={(value) => setForm({ ...form, publicKey: value })} hint="Base64 of the raw 32-byte Ed25519 public key." />
          <div className="flex items-center justify-between gap-4 rounded-xl border border-line px-4 py-3">
            <div><p className="flex items-center gap-1.5 text-sm font-medium">Endorse with the server key<InfoTip text="Endorsement is the server's signature on this key, vouching for it. Devices trust chains: they trust the server key, and an endorsed key inherits that trust. Without endorsement the key may sign uploads only — packs signed by it will never install on devices." /></p><p className="text-xs text-muted">Off means devices never trust it. It can only sign uploads.</p></div>
            <Switch checked={form.endorse} onChange={(value) => setForm({ ...form, endorse: value })} label="Endorse with the server key" />
          </div>
          <Button loading={busy} disabled={!form.keyId.trim() || !form.publicKey.trim()} onClick={() => void register(form.keyId.trim(), form.publicKey.trim(), form.endorse)}>Register key</Button>
        </CardBody>
      </Card>
      <Card>
        <CardHeader icon={ShieldAlert} title="Retire or revoke a key" help="Use retire for a planned rotation: the key stops signing new packs, but packs it already signed keep working. Use revoke only if a key is compromised: devices immediately distrust everything it signed, which can break installed packs."
          description="Retire phases a key out. Revoke distrusts it immediately." />
        <CardBody className="space-y-4">
          <TextField label="Key id" help="The exact id of the key to act on, as registered above." mono value={target} onChange={setTarget} />
          <div className="flex gap-2">
            <Button variant="secondary" disabled={!target.trim()} onClick={() => setConfirm({ action: "retire", keyId: target.trim() })}>Retire</Button>
            <Button variant="danger" disabled={!target.trim()} onClick={() => setConfirm({ action: "revoke", keyId: target.trim() })}>Revoke</Button>
          </div>
        </CardBody>
      </Card>
    </div>

    <ConfirmDialog open={confirm !== null} tone={confirm?.action === "revoke" ? "danger" : "primary"} busy={busy} title={`${confirm?.action === "revoke" ? "Revoke" : "Retire"} ${confirm?.keyId ?? ""}?`} confirmLabel={confirm?.action === "revoke" ? "Revoke key" : "Retire key"}
      onClose={() => setConfirm(null)} onConfirm={() => void lifecycle()}
      message={confirm?.action === "revoke" ? "Packs signed by this key stop being trusted straight away. This cannot be undone." : "The key stops signing new packs. Packs it already signed stay valid."} />
  </div>;
}

type Tab = "resources" | "datasets" | "keys";

export default function PacksPage() {
  const [tab, setTab] = useState<Tab>("resources");
  const [recent, setRecent] = useState<Recent[]>(loadRecent);
  const [selected, setSelected] = useState<string | null>(() => loadRecent()[0]?.id ?? null);
  const [lookup, setLookup] = useState("");
  const validId = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(lookup.trim());

  function track(resource: Resource) {
    setRecent(remember(resource));
    setSelected(resource.id);
  }

  return <>
    <PageHeader title="Language packs" help="Language packs are how the keyboard learns: dictionaries for suggestions, layouts, transliteration rules. They are distributed as signed files so a tampered pack can never reach a device. The path for every pack is the same — upload, stage, (second-admin approval for stable), publish, eventually retire."
      description="Publish keyboard layouts, dictionaries and transliteration rules to devices. Every pack is signed, licence-checked and staged before it can reach users." />
    <Tabs value={tab} onChange={setTab} tabs={[{ id: "resources", label: "Resources" }, { id: "datasets", label: "Datasets" }, { id: "keys", label: "Signing keys" }]} />

    {tab === "resources" && <div className="grid gap-6 xl:grid-cols-[380px_1fr]">
      <div className="space-y-6">
        <UploadCard onUploaded={track} />
        <Card>
          <CardHeader icon={Search} title="Open a resource" help="Resources you upload or open appear in the list below for quick access during this browser session. To manage a pack someone else uploaded, paste its id — you will find it in the audit log or the API."
            description="The API fetches resources by id; recent ones from this session are listed below." />
          <CardBody className="space-y-4">
            <div className="flex gap-2">
              <div className="flex-1"><TextField label="Resource id" help="The unique id of the pack version, in UUID format (8-4-4-4-12 hexadecimal groups). Copy it from the audit log, the publishing pipeline output, or another admin." mono value={lookup} onChange={setLookup} placeholder="Paste a resource UUID" /></div>
              <Button className="mt-[1.65rem]" variant="secondary" disabled={!validId} onClick={() => { setSelected(lookup.trim().toLowerCase()); setLookup(""); }}>Open</Button>
            </div>
            {recent.length > 0 && <ul className="space-y-1">{recent.map((item) => <li key={item.id}>
              <button onClick={() => setSelected(item.id)} className={cn("flex w-full items-center justify-between rounded-lg px-3 py-2 text-left text-sm transition", selected === item.id ? "bg-brand-soft text-brand" : "hover:bg-surface-2")}>
                <span className="truncate">{item.label}</span><span className="ml-3 shrink-0 font-mono text-[11px] text-subtle">{item.id.slice(0, 8)}</span>
              </button>
            </li>)}</ul>}
          </CardBody>
        </Card>
      </div>
      <div className="min-w-0">
        {selected ? <ResourcePanel key={selected} id={selected} onUpdated={track} />
          : <Card><EmptyState icon={Package} title="No resource selected" description="Upload a pack, or open one by its id, to stage, approve and publish it." /></Card>}
      </div>
    </div>}
    {tab === "datasets" && <DatasetsTab />}
    {tab === "keys" && <KeysTab />}
  </>;
}
