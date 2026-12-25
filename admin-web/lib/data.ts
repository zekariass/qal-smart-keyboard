import type { Row } from "./api";

export function str(row: Row | null | undefined, key: string, fallback = ""): string {
  const value = row?.[key];
  return typeof value === "string" ? value : typeof value === "number" ? String(value) : fallback;
}

export function num(row: Row | null | undefined, key: string, fallback = 0): number {
  const value = row?.[key];
  const parsed = typeof value === "number" ? value : typeof value === "string" && value !== "" ? Number(value) : fallback;
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function yes(row: Row | null | undefined, key: string): boolean {
  return row?.[key] === true;
}

export function list(row: Row | null | undefined, key: string): string[] {
  const value = row?.[key];
  return Array.isArray(value) ? value.map(String) : [];
}

export function csv(value: string): string[] {
  return value.split(",").map((part) => part.trim()).filter(Boolean);
}

export function when(value: string | null | undefined): string {
  if (!value) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
}

export function ago(value: string | null | undefined): string {
  if (!value) return "—";
  const seconds = Math.round((Date.now() - new Date(value).getTime()) / 1000);
  if (Number.isNaN(seconds)) return value;
  const units: Array<[number, string]> = [[86400, "d"], [3600, "h"], [60, "m"]];
  for (const [size, label] of units) if (Math.abs(seconds) >= size) return `${Math.floor(Math.abs(seconds) / size)}${label} ${seconds >= 0 ? "ago" : "from now"}`;
  return "just now";
}

export function bytes(value: number | undefined): string {
  if (value === undefined || !Number.isFinite(value)) return "—";
  if (value < 1024) return `${value} B`;
  const units = ["KB", "MB", "GB"];
  let size = value / 1024;
  let unit = 0;
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024;
    unit += 1;
  }
  return `${size.toFixed(size < 10 ? 2 : 1)} ${units[unit]}`;
}

export function money(amountMinor: number, currency: string): string {
  try {
    const format = new Intl.NumberFormat(undefined, { style: "currency", currency });
    const digits = format.resolvedOptions().maximumFractionDigits ?? 2;
    return format.format(amountMinor / 10 ** digits);
  } catch {
    return `${amountMinor} ${currency}`;
  }
}

const acronyms: Record<string, string> = { ai: "AI", ios: "iOS", id: "ID", sha: "SHA", url: "URL" };

/** ANDROID_GOOGLE_PLAY becomes "Android Google Play"; known acronyms keep their casing. */
export function titleCase(value: string): string {
  return value.toLowerCase().split("_").map((word) => acronyms[word] ?? word.charAt(0).toUpperCase() + word.slice(1)).join(" ");
}
