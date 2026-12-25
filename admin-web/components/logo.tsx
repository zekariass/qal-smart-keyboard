import { cn } from "@/lib/cn";

export function Logo({ light, compact }: { light?: boolean; compact?: boolean }) {
  return <div className="flex items-center gap-2.5">
    <span className="flex size-8 items-center justify-center rounded-lg bg-gradient-to-br from-[#8b7cf6] to-[#4a3bbd] text-[15px] font-bold text-white shadow-sm ring-1 ring-white/20">Z</span>
    {!compact && <div className="leading-tight">
      <p className={cn("text-[15px] font-semibold tracking-tight", light ? "text-white" : "text-fg")}>Zekey</p>
      <p className={cn("text-[11px] font-medium tracking-wider uppercase", light ? "text-white/55" : "text-subtle")}>Admin console</p>
    </div>}
  </div>;
}
