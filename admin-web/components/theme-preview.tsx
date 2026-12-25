import type { CSSProperties } from "react";
import { cn } from "@/lib/cn";

export type Tokens = Record<string, unknown>;

/** Parses a theme manifest and returns its token map, or null when the JSON is invalid or has no tokens. */
export function manifestTokens(text: string): Tokens | null {
  try {
    const parsed: unknown = JSON.parse(text);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) return null;
    const tokens = (parsed as { tokens?: unknown }).tokens;
    return typeof tokens === "object" && tokens !== null && !Array.isArray(tokens) ? tokens as Tokens : null;
  } catch {
    return null;
  }
}

/** Android theme tokens are AARRGGBB; this returns a CSS colour, honouring the alpha channel. */
function colour(tokens: Tokens, key: string, fallback: string): string {
  const value = tokens[key];
  if (typeof value !== "string" || !/^[0-9a-fA-F]{8}$/.test(value)) return fallback;
  const alpha = parseInt(value.slice(0, 2), 16) / 255;
  const red = parseInt(value.slice(2, 4), 16);
  const green = parseInt(value.slice(4, 6), 16);
  const blue = parseInt(value.slice(6, 8), 16);
  return `rgb(${red} ${green} ${blue} / ${alpha.toFixed(3)})`;
}

function px(tokens: Tokens, key: string, fallback: number): number {
  const value = tokens[key];
  return typeof value === "number" && Number.isFinite(value) ? value : fallback;
}

const rows = ["qwertyuiop", "asdfghjkl", "zxcvbnm"];

export function ThemePreview({ tokens, compact, className }: { tokens: Tokens; compact?: boolean; className?: string }) {
  const radius = Math.min(px(tokens, "cornerRadiusDp", 6), 14);
  const borderWidth = Math.min(px(tokens, "borderWidthDp", 0), 3);
  const keyStyle = (special?: boolean): CSSProperties => ({
    background: colour(tokens, special ? "special" : "key", special ? "#374151" : "#1f2937"),
    color: colour(tokens, special ? "specialText" : "keyText", "#ffffff"),
    border: `${borderWidth}px solid ${colour(tokens, "border", "transparent")}`,
    borderRadius: radius,
    boxShadow: tokens.shadowDyDp ? `0 ${px(tokens, "shadowDyDp", 0)}px 0 ${colour(tokens, "shadow", "transparent")}` : undefined,
  });
  const keyHeight = compact ? "h-4 text-[7px] leading-4" : "h-9 text-[13px] leading-9";

  return <div className={cn("overflow-hidden rounded-xl ring-1 ring-black/10", className)} style={{ background: `linear-gradient(${colour(tokens, "bgTop", "#111827")}, ${colour(tokens, "bgBottom", "#030712")})` }}>
    <div className={cn("flex items-center gap-2", compact ? "h-4 px-2 text-[6px]" : "h-9 px-3 text-xs")} style={{ background: colour(tokens, "stripBg", "#111827"), color: colour(tokens, "stripText", "#e5e7eb") }}>
      <span>hello</span>
      <span style={{ borderLeft: `1px solid ${colour(tokens, "stripDivider", "#374151")}` }} className="pl-2">hi</span>
      <span style={{ borderLeft: `1px solid ${colour(tokens, "stripDivider", "#374151")}` }} className="pl-2">hey</span>
    </div>
    <div className={cn("space-y-1", compact ? "p-1" : "p-2.5")}>
      {rows.map((letters, index) => <div key={letters} className="flex justify-center gap-1" style={{ paddingInline: index === 1 ? (compact ? 4 : 12) : 0 }}>
        {index === 2 && <div className={cn("w-[13%] text-center", keyHeight)} style={keyStyle(true)}>⇧</div>}
        {letters.split("").map((letter) => <div key={letter} className={cn("min-w-0 flex-1 text-center font-medium", keyHeight)} style={keyStyle()}>{letter}</div>)}
        {index === 2 && <div className={cn("w-[13%] text-center", keyHeight)} style={keyStyle(true)}>⌫</div>}
      </div>)}
      <div className="flex gap-1">
        <div className={cn("w-[14%] text-center", keyHeight)} style={keyStyle(true)}>?123</div>
        <div className={cn("flex-1 text-center", keyHeight)} style={keyStyle()}>space</div>
        <div className={cn("w-[18%] text-center font-semibold", keyHeight)} style={{ ...keyStyle(), background: colour(tokens, "accent", "#7c3aed"), color: colour(tokens, "onAccent", "#ffffff") }}>↵</div>
      </div>
    </div>
    {!compact && <p className="px-3 pb-2.5 text-[11px]" style={{ color: colour(tokens, "hintText", "#9ca3af") }}>Preview of manifest schema version 1</p>}
  </div>;
}
