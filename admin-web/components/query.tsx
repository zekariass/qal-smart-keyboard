"use client";

import type { ReactNode } from "react";
import { RefreshCw } from "lucide-react";
import { isForbidden, type Query } from "@/lib/hooks";
import { AccessDenied, Alert, Button, Skeleton } from "./ui";

export function ListSkeleton({ rows = 4 }: { rows?: number }) {
  return <div className="space-y-3 p-5" aria-busy>
    {Array.from({ length: rows }, (_, index) => <Skeleton key={index} className="h-10 w-full" />)}
  </div>;
}

/** Renders loading, permission-denied and failure states around a query so each screen only handles data. */
export function Async<T>({ query, what, skeleton, children }: { query: Query<T>; what: string; skeleton?: ReactNode; children: (data: T) => ReactNode }) {
  if (query.error) {
    if (isForbidden(query.error)) return <AccessDenied what={what} />;
    return <div className="p-5"><Alert tone="danger" title={`Could not load ${what}`} action={<Button size="sm" variant="secondary" icon={RefreshCw} onClick={query.reload}>Retry</Button>}>{query.error.message}</Alert></div>;
  }
  if (query.data === undefined) return <>{skeleton ?? <ListSkeleton />}</>;
  return <>{children(query.data)}</>;
}
