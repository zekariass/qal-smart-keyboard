"use client";

import { useState } from "react";
import { ArrowDown, ArrowUp, Coins, CreditCard, Globe2, Pencil, Plus, Route, Save, Tag, Trash2 } from "lucide-react";
import { Async } from "@/components/query";
import { Alert, Badge, Button, Card, CardBody, CardHeader, Code, EmptyState, IconButton, InfoTip, Modal, NumberField, PageHeader, SelectField, StatusBadge, SwitchRow, Table, Tabs, Td, TextArea, TextField } from "@/components/ui";
import type { Row } from "@/lib/api";
import { money, titleCase, when } from "@/lib/data";
import { useAction, useQuery } from "@/lib/hooks";

type Price = {
  priceId: string; marketCountry: string; salesChannel: string; amount: { amountMinor: number; currency: string; exponent: number }; taxBehavior: string;
  taxRateBasisPoints?: number; billingPeriod: string; renewalModel: string; priceVersion: number; active: boolean; validFrom: string; validUntil?: string;
};
type Product = {
  productCode: string; productType: string; displayName: string; description?: string; productStatus: string; planCode?: string; creditUnits?: number; creditValidityDays?: number; prices: Price[];
};

const channels = ["WEB", "ANDROID_GOOGLE_PLAY", "ANDROID_DIRECT", "IOS_APP_STORE", "IOS_DIRECT", "ADMIN", "PARTNER"];
const periods = ["ONE_TIME", "WEEKLY", "MONTHLY", "QUARTERLY", "SEMIANNUAL", "ANNUAL", "LIFETIME"];
const renewals = ["NONE", "MANUAL_RENEW", "AUTO_RENEW", "STORE_MANAGED"];
const country = (value: string) => value.toUpperCase().replace(/[^A-Z]/g, "").slice(0, 2);

function ProductModal({ product, onClose, onSaved }: { product: Product; onClose: () => void; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [form, setForm] = useState({ displayName: product.displayName, description: product.description ?? "", productStatus: product.productStatus, creditUnits: product.creditUnits ?? 0, creditValidityDays: product.creditValidityDays ?? 0 });
  const pack = product.productType === "AI_CREDIT_PACK";

  async function save() {
    const body: Row = {};
    if (form.displayName !== product.displayName) body.displayName = form.displayName;
    if (form.description !== (product.description ?? "")) body.description = form.description;
    if (form.productStatus !== product.productStatus) body.productStatus = form.productStatus;
    if (pack && form.creditUnits !== (product.creditUnits ?? 0)) body.creditUnits = form.creditUnits;
    if (pack && form.creditValidityDays !== (product.creditValidityDays ?? 0)) body.creditValidityDays = form.creditValidityDays;
    if (Object.keys(body).length === 0) { onClose(); return; }
    const result = await run((call) => call(`/admin/v1/billing/products/${product.productCode}`, "PATCH", body), "Product updated");
    if (result.ok) { onSaved(); onClose(); }
  }

  return <Modal open onClose={onClose} title={`Edit ${product.displayName}`} description={product.productCode}
    footer={<><Button variant="secondary" onClick={onClose}>Cancel</Button><Button icon={Save} loading={busy} disabled={!form.displayName.trim()} onClick={() => void save()}>Save product</Button></>}>
    <div className="space-y-4">
      {form.productStatus !== product.productStatus && <Alert tone="warning" title="Status changes need approval rights">Changing the status requires the <Code>prices:approve</Code> permission, which is separate from editing.</Alert>}
      <TextField label="Display name" help="The product name users see at checkout and on receipts." value={form.displayName} onChange={(value) => setForm({ ...form, displayName: value })} />
      <TextArea label="Description" help="Shown under the product name at checkout. Explain what the buyer gets in one or two sentences." rows={3} value={form.description} onChange={(value) => setForm({ ...form, description: value })} />
      <SelectField label="Status" help="DRAFT: invisible at checkout while being prepared. ACTIVE: on sale. RETIRED: no longer sold, but existing purchases and subscriptions are unaffected. Changing status requires the separate prices:approve permission — that is intentional, so no single admin can both change and approve." value={form.productStatus} options={["DRAFT", "ACTIVE", "RETIRED"]} onChange={(value) => setForm({ ...form, productStatus: value })} hint="Only active products are sold." />
      {pack && <div className="grid gap-4 sm:grid-cols-2">
        <NumberField label="Credit units" help="How many AI credits the buyer receives. Changing this affects only future orders — anyone who already bought keeps what they paid for." min={1} value={form.creditUnits} onChange={(value) => setForm({ ...form, creditUnits: value })} hint="Orders already placed keep their original units." />
        <NumberField label="Validity (days)" help="How long the purchased credits last before expiring. 365 means a year. Existing purchases keep their original validity." min={1} value={form.creditValidityDays} onChange={(value) => setForm({ ...form, creditValidityDays: value })} />
      </div>}
    </div>
  </Modal>;
}

function PriceModal({ product, initial, onClose, onSaved }: { product: Product; initial?: Price; onClose: () => void; onSaved: () => void }) {
  const { run, busy } = useAction();
  const pack = product.productType === "AI_CREDIT_PACK";
  const [form, setForm] = useState({
    marketCountry: initial?.marketCountry ?? "ZZ", salesChannel: initial?.salesChannel ?? "WEB", currency: initial?.amount.currency ?? "ETB", amountMinor: initial?.amount.amountMinor ?? 0,
    taxBehavior: initial?.taxBehavior ?? "INCLUSIVE", taxRate: initial?.taxRateBasisPoints ?? 0, billingPeriod: initial?.billingPeriod ?? (pack ? "ONE_TIME" : "MONTHLY"),
    renewalModel: initial?.renewalModel ?? (pack ? "NONE" : "MANUAL_RENEW"), active: initial?.active ?? true,
  });
  const valid = /^[A-Z]{2}$/.test(form.marketCountry) && /^[A-Z]{3}$/.test(form.currency);

  async function save() {
    const body: Row = { currency: form.currency, amountMinor: form.amountMinor, taxBehavior: form.taxBehavior, billingPeriod: form.billingPeriod, renewalModel: form.renewalModel, active: form.active };
    if (form.taxBehavior === "EXCLUSIVE") body.taxRateBasisPoints = form.taxRate;
    const result = await run((call) => call(`/admin/v1/billing/products/${product.productCode}/prices/${form.marketCountry}/${form.salesChannel}`, "PUT", body), "Price saved");
    if (result.ok) { onSaved(); onClose(); }
  }

  return <Modal open onClose={onClose} size="lg" title={initial ? "Edit price" : "Set a price"} description={`${product.displayName} · ${product.productCode}`}
    footer={<><Button variant="secondary" onClick={onClose}>Cancel</Button><Button icon={Save} loading={busy} disabled={!valid} onClick={() => void save()}>Save price</Button></>}>
    <div className="space-y-4">
      <Alert tone="info">Orders already placed keep the price they were created with. Changing a price that is in use closes the current version and starts a new one.</Alert>
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label="Market" help="Which country this price applies to, as a two-letter code. ZZ is the global fallback used when a country has no specific price. Market and channel together form the price's identity and cannot be changed — editing creates a new price version instead." mono value={form.marketCountry} disabled={!!initial} onChange={(value) => setForm({ ...form, marketCountry: country(value) })} hint="Two-letter country, or ZZ for the global market." />
        <SelectField label="Sales channel" help="Where the purchase happens: Google Play or the App Store for in-app purchases, WEB for the website, DIRECT for payments handled outside the stores. A product can have different prices per channel — store prices are usually higher to cover store fees." value={form.salesChannel} disabled={!!initial} options={channels} onChange={(value) => setForm({ ...form, salesChannel: value })} />
        <TextField label="Currency" help="The three-letter ISO currency the user pays in — ETB Ethiopian birr, USD US dollar. Payment providers settle in specific currencies, so check the provider supports it." mono value={form.currency} onChange={(value) => setForm({ ...form, currency: value.toUpperCase().slice(0, 3) })} hint="ISO 4217, e.g. ETB or USD." />
        <NumberField label="Amount (minor units)" help="The price in the currency's smallest unit — cents, not dollars. 1500 with USD means $15.00. The preview below shows exactly what users will see." value={form.amountMinor} onChange={(value) => setForm({ ...form, amountMinor: Math.round(value) })}
          hint={<>Shown to users as <b className="text-fg">{/^[A-Z]{3}$/.test(form.currency) ? money(form.amountMinor, form.currency) : "—"}</b></>} />
        <SelectField label="Billing period" help="How often the price is charged. ONE_TIME for credit packs, MONTHLY or ANNUAL for subscriptions, LIFETIME for a permanent purchase." value={form.billingPeriod} options={periods} onChange={(value) => setForm({ ...form, billingPeriod: value })} />
        <SelectField label="Renewal model" help="What happens at the end of a period. NONE: nothing (one-time purchases). MANUAL_RENEW: the user must actively buy again. AUTO_RENEW: charged automatically until cancelled. STORE_MANAGED: Google Play or the App Store handles renewal — use it for in-app subscriptions." value={form.renewalModel} options={renewals} onChange={(value) => setForm({ ...form, renewalModel: value })} />
        <SelectField label="Tax" help="Inclusive: the displayed amount already contains tax. Exclusive: tax is added on top at the rate below. Not applicable: no tax is charged. Follow your finance team's guidance per market." value={form.taxBehavior} options={[{ value: "INCLUSIVE", label: "Inclusive" }, { value: "EXCLUSIVE", label: "Exclusive" }, { value: "NOT_APPLICABLE", label: "Not applicable" }]} onChange={(value) => setForm({ ...form, taxBehavior: value })} />
        {form.taxBehavior === "EXCLUSIVE" && <NumberField label="Tax rate (basis points)" help="Basis points are hundredths of a percent: 1500 means 15%, 750 means 7.5%." max={10000} value={form.taxRate} onChange={(value) => setForm({ ...form, taxRate: value })} hint="1500 is 15%." />}
      </div>
      <SwitchRow label="Price active" description="Turn off to stop selling in this market and channel." help="An inactive price is no longer offered to new buyers. Existing subscribers are unaffected. Prefer this over deleting — the price history stays intact for accounting." checked={form.active} onChange={(value) => setForm({ ...form, active: value })} />
    </div>
  </Modal>;
}

function ProductsTab() {
  const [market, setMarket] = useState("");
  const query = useQuery<{ items: Product[] }>(`/admin/v1/billing/products${market.length === 2 ? `?marketCountry=${market}` : ""}`);
  const [editing, setEditing] = useState<Product | null>(null);
  const [pricing, setPricing] = useState<{ product: Product; price?: Price } | null>(null);

  return <>
    <div className="mb-5 flex flex-wrap items-end justify-between gap-4">
      <div className="w-56"><TextField label="Filter prices by market" help="Narrow the price tables to one country's prices. Leave empty to see every market at once." mono value={market} onChange={(value) => setMarket(country(value))} placeholder="All markets" hint="Two letters, e.g. ET or ZZ." /></div>
      <p className="text-[13px] text-muted">{"Price edits need "}<Code>prices:edit</Code>{", status changes need "}<Code>prices:approve</Code>{"."}</p>
    </div>
    <Async query={query} what="billing products">{({ items }) => items.length === 0
      ? <Card><EmptyState icon={Tag} title="No products" description="Products are created by backend migrations." /></Card>
      : <div className="space-y-6">{items.map((product) => <Card key={product.productCode}>
        <CardHeader icon={product.productType === "AI_CREDIT_PACK" ? Coins : CreditCard} title={product.displayName}
          help={product.productType === "AI_CREDIT_PACK" ? "A prepaid bundle of AI credits users buy once. Credits are spent on AI features and expire after the validity period." : "A subscription plan granting ongoing premium access while it is active. The actual prices per market and channel are in the table below."}
          description={<span className="font-mono text-xs">{product.productCode}{product.planCode ? ` · plan ${product.planCode}` : ""}</span>}
          actions={<>
            <Badge>{titleCase(product.productType)}</Badge><StatusBadge value={product.productStatus} />
            <Button size="sm" variant="secondary" icon={Pencil} onClick={() => setEditing(product)}>Edit</Button>
            <Button size="sm" icon={Plus} onClick={() => setPricing({ product })}>Set price</Button>
          </>} />
        {product.productType === "AI_CREDIT_PACK" && <p className="border-b border-line px-5 py-3 text-[13px] text-muted">{product.creditUnits?.toLocaleString()} credits, valid for {product.creditValidityDays} days.</p>}
        {product.prices.length === 0 ? <EmptyState icon={Tag} title="No prices" description={market ? `Nothing is priced in ${market}.` : "Add a price to sell this product."} />
          : <Table head={[
            { label: "Market", help: "The country this price applies to. ZZ is the global fallback." },
            { label: "Channel", help: "Where the purchase happens — app stores, web or direct payment." },
            { label: "Amount", help: "What the user pays, in their currency." },
            { label: "Billing", help: "How often it is charged and how it renews." },
            { label: "Tax", help: "Whether tax is included in the amount or added on top." },
            { label: "Version", help: "Prices are versioned: editing creates a new version rather than rewriting history. Orders always keep the version they were placed with — essential for accounting and refunds." },
            "Status",
            { label: "", className: "w-12" },
          ]}>
            {product.prices.map((price) => <tr key={price.priceId} className="transition hover:bg-surface-2/50">
              <Td mono className="font-semibold">{price.marketCountry}</Td>
              <Td className="text-muted">{titleCase(price.salesChannel)}</Td>
              <Td className="font-medium tabular-nums">{money(price.amount.amountMinor, price.amount.currency)}</Td>
              <Td className="text-muted">{titleCase(price.billingPeriod)} · {titleCase(price.renewalModel)}</Td>
              <Td className="text-muted">{titleCase(price.taxBehavior)}{price.taxRateBasisPoints ? ` ${price.taxRateBasisPoints / 100}%` : ""}</Td>
              <Td className="tabular-nums text-muted" >v{price.priceVersion}<span className="ml-2 text-xs text-subtle">{when(price.validFrom)}</span></Td>
              <Td><StatusBadge value={price.active ? "ACTIVE" : "INACTIVE"} /></Td>
              <Td><IconButton label="Edit price" icon={Pencil} onClick={() => setPricing({ product, price })} /></Td>
            </tr>)}
          </Table>}
      </Card>)}</div>}
    </Async>
    {editing && <ProductModal product={editing} onClose={() => setEditing(null)} onSaved={query.reload} />}
    {pricing && <PriceModal product={pricing.product} initial={pricing.price} onClose={() => setPricing(null)} onSaved={query.reload} />}
  </>;
}

type Offering = { offering: string; enabled: boolean; source: string; notes?: string };
const offeringInfo: Record<string, string> = { SUBSCRIPTIONS: "Recurring plans (Premium and above).", AI_CREDITS: "One-off prepaid AI credit packs." };

function OfferingsEditor({ countryCode, revision, offerings, onSaved }: { countryCode: string; revision: number; offerings: Offering[]; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [state, setState] = useState(() => Object.fromEntries(offerings.map((item) => [item.offering, { enabled: item.enabled, notes: item.notes ?? "" }])));
  const sourceLabel = (source: string) => source === "MARKET" ? <Badge tone="brand">Set for this market</Badge> : source === "DEFAULT" ? <Badge tone="info">Inherited from ZZ</Badge> : <Badge>Not set (off)</Badge>;

  async function save() {
    const body = { expectedRevision: revision, offerings: Object.entries(state).map(([offering, value]) => ({ offering, enabled: value.enabled, notes: value.notes })) };
    const result = await run((call) => call(`/admin/v1/billing/market-offerings/${countryCode}`, "PUT", body), "Market offerings saved");
    if (result.ok) onSaved();
  }

  return <CardBody className="space-y-4">
    {offerings.map((item) => <div key={item.offering} className="rounded-xl border border-line p-4">
      <div className="flex items-start justify-between gap-4">
        <div><p className="flex items-center gap-1.5 text-sm font-semibold">{titleCase(item.offering)}<InfoTip text={item.offering === "SUBSCRIPTIONS" ? "Recurring premium plans. When off in this market, users there cannot buy or renew a subscription — existing subscribers keep what they paid for until it ends." : "Prepaid AI credit packs. When off in this market, users there cannot buy credits — but they can still spend credits they already have."} /></p><p className="mt-0.5 text-[13px] text-muted">{offeringInfo[item.offering]}</p><div className="mt-2">{sourceLabel(item.source)}</div></div>
        <SwitchRow label={state[item.offering]?.enabled ? "On" : "Off"} checked={state[item.offering]?.enabled ?? false} onChange={(value) => setState({ ...state, [item.offering]: { ...state[item.offering], enabled: value } })} />
      </div>
      <div className="mt-3"><TextField label="Notes" help="Why this market differs — e.g. 'disabled pending local payment licence'. Recorded in the audit log with your name." value={state[item.offering]?.notes ?? ""} onChange={(value) => setState({ ...state, [item.offering]: { ...state[item.offering], notes: value } })} /></div>
    </div>)}
    <div className="flex items-center justify-between"><p className="text-xs text-subtle">Revision {revision}. Saving fails if someone else changed this market first.</p><Button icon={Save} loading={busy} onClick={() => void save()}>Save offerings</Button></div>
  </CardBody>;
}

function OfferingsTab() {
  const [code, setCode] = useState("ZZ");
  const query = useQuery<{ countryCode: string; revision: number; offerings: Offering[] }>(code.length === 2 ? `/admin/v1/billing/market-offerings/${code}` : null);
  return <Card>
    <CardHeader icon={Globe2} title="Market offerings" help="The commercial switchboard per country: what may be sold there at all. Markets inherit the ZZ default unless you override them — so configure ZZ first, then carve out exceptions. Note the reverse is also true: a market with nothing set sells nothing, even if prices exist."
      description="What can be sold in each country. ZZ is the default market that others inherit from." actions={<div className="w-28"><TextField label="Market" help="The country to configure — two letters, or ZZ for the default every other market inherits." mono value={code} onChange={(value) => setCode(country(value))} /></div>} />
    {code.length < 2 ? <EmptyState icon={Globe2} title="Enter a market" description="Use a two-letter country code, or ZZ for the default." />
      : <Async query={query} what="market offerings">{(data) => <OfferingsEditor key={`${data.countryCode}:${data.revision}`} countryCode={data.countryCode} revision={data.revision} offerings={data.offerings} onSaved={query.reload} />}</Async>}
  </Card>;
}

type Route = { providerCode: string; enabled: boolean; notes?: string; providerActive?: boolean; adapterRegistered?: boolean };

function RoutesEditor({ path, revision, routes, onSaved }: { path: string; revision: number; routes: Route[]; onSaved: () => void }) {
  const { run, busy } = useAction();
  const [items, setItems] = useState<Route[]>(routes);
  const [added, setAdded] = useState("");
  const move = (index: number, by: number) => setItems((current) => {
    const next = [...current];
    [next[index], next[index + by]] = [next[index + by], next[index]];
    return next;
  });
  const patch = (index: number, change: Partial<Route>) => setItems((current) => current.map((item, i) => i === index ? { ...item, ...change } : item));

  async function save() {
    const body = { expectedRevision: revision, routes: items.map((item) => ({ providerCode: item.providerCode, enabled: item.enabled, notes: item.notes ?? "" })) };
    const result = await run((call) => call(path, "PUT", body), "Provider routes saved");
    if (result.ok) onSaved();
  }

  const validAdd = /^[A-Z][A-Z0-9_]*$/.test(added) && !items.some((item) => item.providerCode === added);

  return <CardBody className="space-y-4">
    {items.length === 0 ? <p className="rounded-xl border border-dashed border-line-strong p-6 text-center text-[13px] text-muted">No providers routed here yet. Checkout is unavailable until you add one.</p>
      : <ol className="space-y-3">{items.map((item, index) => <li key={item.providerCode} className="rounded-xl border border-line p-4">
        <div className="flex flex-wrap items-center gap-3">
          <span className="flex size-7 shrink-0 items-center justify-center rounded-full bg-brand-soft text-xs font-semibold text-brand">{index + 1}</span>
          <div className="min-w-0 flex-1">
            <p className="font-mono text-sm font-semibold">{item.providerCode}{index === 0 && <span className="ml-2 font-sans text-[11px] font-normal text-subtle">default</span>}</p>
            <div className="mt-1 flex flex-wrap gap-1.5">
              {item.providerActive === false && <Badge tone="warning" dot>Provider inactive</Badge>}
              {item.adapterRegistered === false && <Badge tone="danger" dot>No adapter running</Badge>}
              {item.providerActive && item.adapterRegistered && <Badge tone="success" dot>Ready</Badge>}
            </div>
          </div>
          <SwitchRow label={item.enabled ? "Enabled" : "Disabled"} checked={item.enabled} onChange={(value) => patch(index, { enabled: value })} />
          <div className="flex">
            <IconButton label="Move up" icon={ArrowUp} disabled={index === 0} onClick={() => move(index, -1)} />
            <IconButton label="Move down" icon={ArrowDown} disabled={index === items.length - 1} onClick={() => move(index, 1)} />
            <IconButton label="Remove" icon={Trash2} className="hover:text-danger" onClick={() => setItems((current) => current.filter((_, i) => i !== index))} />
          </div>
        </div>
        <div className="mt-3"><TextField label="Notes" help="Why this provider is ordered or disabled this way — recorded in the audit log. For example 'primary since ArifPay contract signed'." value={item.notes ?? ""} onChange={(value) => patch(index, { notes: value })} /></div>
      </li>)}</ol>}
    <div className="flex items-end gap-2">
      <div className="flex-1"><TextField label="Add a provider" help="The uppercase code of a payment provider integrated in the backend. Adding it here does not activate it — the provider must also be configured and have a running adapter, as the badges above show." mono value={added} onChange={(value) => setAdded(value.toUpperCase().replace(/[^A-Z0-9_]/g, ""))} placeholder="ARIFPAY" hint="The provider code, e.g. ARIFPAY, CHAPA or REVENUECAT." /></div>
      <Button className="mb-[1.35rem]" variant="secondary" icon={Plus} disabled={!validAdd} onClick={() => { setItems((current) => [...current, { providerCode: added, enabled: true }]); setAdded(""); }}>Add</Button>
    </div>
    <div className="flex items-center justify-between border-t border-line pt-4"><p className="text-xs text-subtle">Revision {revision}. The first enabled provider is the default at checkout.</p><Button icon={Save} loading={busy} onClick={() => void save()}>Save routes</Button></div>
  </CardBody>;
}

function RoutesTab() {
  const [code, setCode] = useState("ET");
  const [platform, setPlatform] = useState("ANDROID");
  const [channel, setChannel] = useState("DIRECT_DOWNLOAD");
  const path = `/admin/v1/billing/provider-routes/${code}/${platform}/${channel}`;
  const query = useQuery<{ revision: number; routes: Route[] }>(code.length === 2 ? path : null);
  return <Card>
    <CardHeader icon={Route} title="Payment provider routes" help="When a user checks out, the backend picks the first enabled provider in this list. If it fails, the next one is tried — so order is your fallback chain. The combination of market, platform and channel means you can route Ethiopian Android users through ArifPay while web users go through a card processor."
      description="Which payment providers a market, platform and channel can use, in priority order." />
    <div className="grid gap-4 border-b border-line p-5 sm:grid-cols-3">
      <TextField label="Market" help="The country this route applies to — two letters, or ZZ for the fallback used when no country-specific route exists." mono value={code} onChange={(value) => setCode(country(value))} hint="Two letters, or ZZ." />
      <SelectField label="Client platform" help="The operating system the user is on. Routes are separate per platform because store rules differ — Apple, for example, requires in-app purchase for digital goods." value={platform} options={["ANDROID", "IOS", "WEB"]} onChange={setPlatform} />
      <SelectField label="Distribution channel" help="How the user installed the app. DIRECT_DOWNLOAD means the APK from your website, where alternative payment providers are allowed; GOOGLE_PLAY must use Google billing for digital goods." value={channel} options={["GOOGLE_PLAY", "APPLE_APP_STORE", "DIRECT_DOWNLOAD", "WEB"]} onChange={setChannel} />
    </div>
    {code.length < 2 ? <EmptyState icon={Route} title="Enter a market" description="Use a two-letter country code, or ZZ for the default." />
      : <Async query={query} what="provider routes">{(data) => <RoutesEditor key={`${path}:${data.revision}`} path={path} revision={data.revision} routes={data.routes} onSaved={query.reload} />}</Async>}
  </Card>;
}

type Tab = "products" | "offerings" | "routes";

export default function BillingPage() {
  const [tab, setTab] = useState<Tab>("products");
  return <>
    <PageHeader title="Billing catalogue" help="Everything money-related. Products & prices: what is sold and for how much. Market offerings: what may be sold in each country. Provider routes: which payment provider processes checkout. All three must line up for a purchase to work — a price without an enabled offering, or an offering without a working provider route, means checkout fails for that market."
      description="Products and prices, what each market may buy, and which payment providers serve checkout. Prices are versioned so existing orders never change." />
    <Tabs value={tab} onChange={setTab} tabs={[{ id: "products", label: "Products & prices" }, { id: "offerings", label: "Market offerings" }, { id: "routes", label: "Provider routes" }]} />
    {tab === "products" && <ProductsTab />}
    {tab === "offerings" && <OfferingsTab />}
    {tab === "routes" && <RoutesTab />}
  </>;
}
