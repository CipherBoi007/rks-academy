"use client";

import Link from "next/link";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Check, ChevronDown, TriangleAlert } from "lucide-react";
import { receiptHref } from "@/components/domain/sheets/RecordPaymentSheet";
import { Button } from "@/components/ui/Button";
import { Card } from "@/components/ui/Card";
import { ErrorState, Skeleton } from "@/components/ui/States";
import { useToast } from "@/components/ui/Toast";
import { api, errorMessage } from "@/lib/api";
import { cn } from "@/lib/cn";
import type { OnlineOrder } from "@/lib/family";
import { formatDate, formatMobile, inr, paidFor } from "@/lib/format";
import { keys, useOnlinePayments } from "@/lib/queries";

/**
 * The Requests tab's online payments. They record themselves once the gateway confirms them, so there is nothing
 * to confirm; only a payment the app couldn't record (the fee was collected at the desk meanwhile, a different
 * amount) is flagged, for the owner to refund in Cashfree or record by hand, then mark as sorted.
 * Shows nothing while online payment is off and none were taken.
 */
export function OnlinePaymentsPanel() {
  const orders = useOnlinePayments();
  const [showAll, setShowAll] = useState(false);

  if (orders.isError) {
    return (
      <Card className="p-4">
        <ErrorState error={orders.error} onRetry={() => orders.refetch()} />
      </Card>
    );
  }
  if (!orders.data) return <Skeleton className="h-24 rounded-2xl" />;
  if (orders.data.length === 0) return null;
  const flagged = orders.data.filter((o) => o.status === "NEEDS_REVIEW");
  const rest = orders.data.filter((o) => o.status !== "NEEDS_REVIEW");

  return (
    <Card className={cn("p-4", flagged.length > 0 && "border-alert/40")}>
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <p className="font-semibold">
            Online payments
            {flagged.length > 0 && (
              <span className="ml-2 rounded-full bg-alert px-2 py-0.5 text-xs text-white">{flagged.length} to sort out</span>
            )}
          </p>
          <p className="text-sm text-muted">
            {flagged.length > 0
              ? "Paid online but not recorded. Refund it in Cashfree, or record it from the player's page, then mark it sorted."
              : "Recorded automatically, with receipts. Nothing to do."}
          </p>
        </div>
        {rest.length > 0 && (
          <Button
            variant="ghost"
            aria-expanded={showAll}
            trailingIcon={<ChevronDown className={cn("h-4 w-4 transition-transform", showAll && "rotate-180")} aria-hidden />}
            onClick={() => setShowAll((s) => !s)}
            className="shrink-0 self-start sm:self-auto"
          >
            Last 30 days ({rest.length})
          </Button>
        )}
      </div>
      {(flagged.length > 0 || showAll) && (
        <ul className="mt-4 divide-y divide-line border-t border-line">
          {flagged.map((o) => (
            <OrderRow key={o.orderId} order={o} />
          ))}
          {showAll && rest.map((o) => <OrderRow key={o.orderId} order={o} />)}
        </ul>
      )}
    </Card>
  );
}

/** The calendar day in India of a timestamp (the API sends UTC). */
const istDate = (at: string) => new Date(at).toLocaleDateString("en-CA", { timeZone: "Asia/Kolkata" });

function OrderRow({ order: o }: { order: OnlineOrder }) {
  const toast = useToast();
  const queryClient = useQueryClient();
  const resolve = useMutation({
    mutationFn: () => api<OnlineOrder>(`/online-payments/${encodeURIComponent(o.orderId)}/resolve`, { method: "POST" }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: keys.onlinePayments });
      toast({ title: "Marked as sorted" });
    },
    onError: (e) => toast({ tone: "error", title: "Couldn't update it", description: errorMessage(e) }),
  });

  return (
    <li className="flex flex-col gap-3 py-4 sm:flex-row sm:items-start sm:justify-between">
      <div className="min-w-0 space-y-1">
        <p className="font-semibold">
          {inr(o.amount)}
          {o.paymentMethod && <span className="font-normal text-muted"> · {o.paymentMethod.toUpperCase()}</span>}
          {o.cfPaymentId && (
            <>
              <span className="font-normal text-muted"> · Cashfree ID</span>{" "}
              <span className="select-all font-mono tracking-wide">{o.cfPaymentId}</span>
            </>
          )}
        </p>
        <p className="text-sm text-muted">
          {o.holderName ?? "Family"}
          {o.holderMobile && ` · ${formatMobile(o.holderMobile)}`}
          {o.paidAt && ` · paid ${formatDate(istDate(o.paidAt))}`}
        </p>
        <ul className="text-sm">
          {o.items.map((i) => (
            <li key={`${i.player.id}-${i.kind}`}>
              {i.player.name} <span className="text-muted">({i.player.code})</span> ·{" "}
              {paidFor({ kind: i.kind, periodFrom: i.periodFrom, periodTo: i.periodFrom })} · {inr(i.amount)}
              {i.receiptNo && (
                <>
                  {" · "}
                  <Link href={receiptHref(i.receiptNo)} target="_blank" className="font-medium text-primary hover:underline">
                    {i.receiptNo}
                  </Link>
                </>
              )}
            </li>
          ))}
        </ul>
        {o.note && (o.status === "NEEDS_REVIEW" || o.status === "RESOLVED") && (
          <p className={cn("flex items-start gap-1.5 text-sm", o.status === "NEEDS_REVIEW" ? "font-medium text-alert-700" : "text-muted")}>
            {o.status === "NEEDS_REVIEW" && <TriangleAlert className="mt-0.5 h-4 w-4 shrink-0" aria-hidden />}
            {o.note}
          </p>
        )}
      </div>
      {o.status === "NEEDS_REVIEW" ? (
        <Button
          variant="secondary"
          className="shrink-0 self-start px-3"
          icon={<Check className="h-4 w-4" aria-hidden />}
          loading={resolve.isPending}
          onClick={() => resolve.mutate()}
        >
          Mark as sorted
        </Button>
      ) : (
        <span
          className={cn(
            "shrink-0 self-start rounded-full px-2.5 py-1 text-xs font-semibold",
            o.status === "PAID" ? "bg-primary-50 text-primary" : "bg-chip text-ink",
          )}
        >
          {o.status === "PAID" ? "Recorded" : "Sorted"}
        </span>
      )}
    </li>
  );
}
