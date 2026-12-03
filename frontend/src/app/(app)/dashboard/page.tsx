"use client";

import Link from "next/link";
import { ArrowRight, CalendarCheck, Clock, IndianRupee, MapPin, TriangleAlert, Users, Wallet } from "lucide-react";
import { DueRow, PaymentRow } from "@/components/domain/PlayerRows";
import { ButtonLink } from "@/components/ui/Button";
import { Card, CardTitle } from "@/components/ui/Card";
import { SlotChip } from "@/components/ui/Chip";
import { KpiCard } from "@/components/ui/KpiCard";
import { PageHeader } from "@/components/ui/PageHeader";
import { EmptyState, ErrorState, LoadingRegion, Skeleton } from "@/components/ui/States";
import { cn } from "@/lib/cn";
import { formatMonth, formatTimeRange, inr } from "@/lib/format";
import { useCanSeeFees, useDashboardSummary, useDues, useMe, useRecentPayments, useTodayBatches } from "@/lib/queries";
import type { TodaySlot } from "@/lib/types";

export default function DashboardPage() {
  const canSeeFees = useCanSeeFees();
  const { data: me } = useMe();
  const summary = useDashboardSummary();
  const s = summary.data;

  return (
    <>
      <p className="mb-4 text-base text-muted md:hidden">
        Vanakkam, <span className="text-lg font-bold text-primary">{me?.displayName}</span>
      </p>
      <PageHeader
        title="Academy overview"
        actions={
          <ButtonLink href="/attendance" icon={<CalendarCheck className="h-5 w-5" aria-hidden />} className="w-full sm:w-auto">
            Take attendance
          </ButtonLink>
        }
      />

      {summary.isError ? (
        <Card className="mb-6">
          <ErrorState error={summary.error} onRetry={() => summary.refetch()} />
        </Card>
      ) : (
        <div className={cn("grid grid-cols-2 gap-3 sm:gap-4", canSeeFees && "lg:grid-cols-4")}>
          <KpiCard
            label="Active players"
            icon={<Users className="h-5 w-5" />}
            loading={!s}
            value={s?.activePlayers}
            meta={s && `+${s.newThisMonth} this month`}
          />
          <KpiCard
            label="Today's attendance"
            icon={<CalendarCheck className="h-5 w-5" />}
            loading={!s}
            value={s && (s.markedToday ? `${s.attendancePct}%` : "—")}
            meta={s && (s.markedToday ? `${s.presentToday} of ${s.markedToday} checked in` : "Not marked yet")}
          />
          {canSeeFees && (
            <>
              <KpiCard
                label="Fees collected"
                icon={<Wallet className="h-5 w-5" />}
                loading={!s}
                value={s?.collectedThisMonth != null && inr(s.collectedThisMonth)}
                meta={s && `${formatMonth(s.date)} · ${s.paymentsThisMonth} payments`}
              />
              <KpiCard
                label="Pending dues"
                tone="alert"
                icon={<IndianRupee className="h-5 w-5" />}
                loading={!s}
                value={s?.pendingDues != null && inr(s.pendingDues)}
                meta={s && `${s.duePlayers} players`}
              />
            </>
          )}
        </div>
      )}

      <TodayBatches />

      {canSeeFees && (
        <div className="mt-6 grid grid-cols-1 gap-6 lg:grid-cols-5">
          <DuesAlert className="lg:order-2 lg:col-span-2" />
          <RecentPayments className="lg:order-1 lg:col-span-3" />
        </div>
      )}
    </>
  );
}

/** Today's batches in time order. Batches use every court, so each shows how many of its players are on each. */
function TodayBatches() {
  const today = useTodayBatches();
  return (
    <section className="mt-6 md:rounded-2xl md:border md:border-line md:bg-white md:p-6 md:shadow-card">
      <CardTitle
        action={
          <span className="inline-flex items-center gap-2 text-sm font-medium text-ink/80">
            <span className="h-2 w-2 rounded-full bg-alert" aria-hidden /> Live status
          </span>
        }
      >
        Today&apos;s batches
      </CardTitle>
      {today.isError ? (
        <ErrorState error={today.error} onRetry={() => today.refetch()} />
      ) : !today.data ? (
        <LoadingRegion label="Loading today's batches">
          <div className="mt-5 grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {[0, 1, 2].map((i) => (
              <Skeleton key={i} className="h-36 rounded-xl" />
            ))}
          </div>
        </LoadingRegion>
      ) : today.data.length === 0 ? (
        <EmptyState title="No batches today" message="Nothing is scheduled for today." />
      ) : (
        <ul className="mt-4 grid grid-cols-1 gap-3 sm:grid-cols-2 md:mt-5 xl:grid-cols-3">
          {today.data.map((slot) => (
            <BatchSlot key={slot.batchId} slot={slot} />
          ))}
        </ul>
      )}
    </section>
  );
}

function BatchSlot({ slot }: { slot: TodaySlot }) {
  return (
    <li className="rounded-xl border border-line bg-white p-3.5 shadow-card md:bg-surface/60 md:shadow-none">
      <div className="flex flex-wrap items-center justify-between gap-x-2 gap-y-1">
        <span className="inline-flex items-center gap-1.5 whitespace-nowrap text-[13px] font-semibold text-primary">
          <Clock className="h-4 w-4" aria-hidden />
          {formatTimeRange(slot.startTime, slot.endTime)}
        </span>
        <SlotChip status={slot.status} />
      </div>
      <p className="mt-1.5 font-semibold">{slot.batchName}</p>
      <p className="text-sm text-muted">
        Coach {slot.coachName} · {slot.playerCount} {slot.playerCount === 1 ? "player" : "players"}
      </p>
      {slot.courts.length > 0 && (
        <ul className="mt-2.5 flex flex-wrap gap-1.5" aria-label="Players per court">
          {slot.courts.map(({ court, players }) => (
            <li key={court.id} className="inline-flex items-center gap-1 rounded-full bg-chip px-2.5 py-1 text-xs font-semibold text-ink/80">
              <MapPin className="h-3 w-3" aria-hidden /> {court.name} · {players}
            </li>
          ))}
        </ul>
      )}
    </li>
  );
}

function RecentPayments({ className }: { className?: string }) {
  const payments = useRecentPayments(true);
  return (
    <Card className={cn("p-4 sm:p-6", className)}>
      <CardTitle
        action={
          <Link href="/fees" className="inline-flex min-h-11 items-center gap-1 font-semibold text-primary">
            View all <ArrowRight className="h-4 w-4" aria-hidden />
          </Link>
        }
      >
        Recent payments
      </CardTitle>
      {payments.isError ? (
        <ErrorState error={payments.error} onRetry={() => payments.refetch()} />
      ) : !payments.data ? (
        <LoadingRegion label="Loading payments">
          <div className="mt-3 space-y-3">
            {[0, 1, 2, 3].map((i) => (
              <Skeleton key={i} className="h-14" />
            ))}
          </div>
        </LoadingRegion>
      ) : payments.data.content.length === 0 ? (
        <EmptyState title="No payments yet" message="Recorded fees will appear here." />
      ) : (
        <ul className="mt-2 divide-y divide-line">
          {payments.data.content.map((p) => (
            <PaymentRow key={p.id} payment={p} />
          ))}
        </ul>
      )}
    </Card>
  );
}

function DuesAlert({ className }: { className?: string }) {
  const dues = useDues();
  const count = dues.data?.totalElements ?? 0;
  return (
    <Card className={cn("p-4 sm:p-6", className)}>
      <CardTitle
        action={
          count > 0 && (
            <span className="inline-flex items-center gap-1.5 rounded-full bg-alert-50 px-3 py-1.5 text-sm font-semibold text-alert-700">
              <TriangleAlert className="h-4 w-4" aria-hidden /> {count} due
            </span>
          )
        }
      >
        Dues alert
      </CardTitle>
      {dues.isError ? (
        <ErrorState error={dues.error} onRetry={() => dues.refetch()} />
      ) : !dues.data ? (
        <LoadingRegion label="Loading dues">
          <div className="mt-4 space-y-3">
            {[0, 1, 2].map((i) => (
              <Skeleton key={i} className="h-16" />
            ))}
          </div>
        </LoadingRegion>
      ) : count === 0 ? (
        <EmptyState title="All paid up" message="No player has an unpaid fee period." />
      ) : (
        <>
          <ul className="mt-4 space-y-3">
            {dues.data.content.slice(0, 5).map((d) => (
              <DueRow key={d.player.id} due={d} />
            ))}
          </ul>
          {count > 5 && (
            <Link href="/fees?tab=pending" className="mt-4 inline-flex min-h-11 items-center gap-1 font-semibold text-primary">
              See all {count} <ArrowRight className="h-4 w-4" aria-hidden />
            </Link>
          )}
        </>
      )}
    </Card>
  );
}
