import { Gift, LayoutDashboard, Megaphone, Package, Palette, ScrollText, Sparkles, Users, CreditCard, UserRoundPlus, KeyRound, type LucideIcon } from "lucide-react";

export type NavItem = { href: string; label: string; icon: LucideIcon; planned?: string };
export type NavGroup = { title: string; items: NavItem[] };

export const navigation: NavGroup[] = [
  { title: "Console", items: [{ href: "/", label: "Overview", icon: LayoutDashboard }] },
  {
    title: "Monetisation",
    items: [
      { href: "/advertising", label: "Advertising", icon: Megaphone },
      { href: "/rewards", label: "Reward rules", icon: Gift },
      { href: "/themes", label: "Themes", icon: Palette },
    ],
  },
  {
    title: "Platform",
    items: [
      { href: "/packs", label: "Language packs", icon: Package },
      { href: "/billing", label: "Billing catalogue", icon: CreditCard },
      { href: "/guest-trial", label: "Guest trial", icon: UserRoundPlus },
      { href: "/password-vault", label: "Password vault", icon: KeyRound },
      { href: "/users", label: "Users", icon: Users },
    ],
  },
  { title: "Governance", items: [{ href: "/audit", label: "Audit log", icon: ScrollText }] },
  {
    title: "Planned",
    items: [
      { href: "/ai", label: "AI operations", icon: Sparkles, planned: "Coming later: switch AI providers off in an emergency, change routing and budgets. The backend endpoints for this do not exist yet (plan step H3.6e)." },
    ],
  },
];

export const allNavItems = navigation.flatMap((group) => group.items);

export function titleFor(pathname: string): string {
  return allNavItems.find((item) => (item.href === "/" ? pathname === "/" : pathname.startsWith(item.href)))?.label ?? "Console";
}
