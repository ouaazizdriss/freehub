import type { Metadata } from "next";
import { Suspense } from "react";
import { UploadDocumentForm } from "@/components/referential/forms";
import { ConsumptionBar, DocumentStatePill, formatIsoDate } from "@/components/referential/ui";
import { PageHeader } from "@/components/shell/page-header";
import { PageSkeleton } from "@/components/shell/skeletons";
import { requireRole } from "@/lib/auth/dal";
import { DOCUMENT_LABELS, documentStates, poHealth, REQUIRED_DOCUMENTS, type DocumentKind } from "@/lib/domain/alerts";
import { todayIso, type IsoDate } from "@/lib/domain/calendar";
import { formatDays, formatEur } from "@/lib/domain/timesheet";
import { ROUTES } from "@/lib/navigation";
import { backend, orNull } from "@/lib/backend/client";

export const metadata: Metadata = { title: ROUTES.missions.head.title };

export default function MissionsPage() {
  return (
    <>
      <PageHeader route="missions" />
      <Suspense fallback={<PageSkeleton />}>
        <Content />
      </Suspense>
    </>
  );
}

const card = "rounded-card border border-line bg-surface p-5 shadow-card";

/** Contrat du freelance connecté (`GET /api/referential/me/contracts`), consommation de chaque bon de commande comprise. */
type MyContract = {
  id: string;
  startDate: IsoDate;
  endDate: IsoDate;
  dailyRateCents: number;
  overtimeHourlyRateCents: number;
  onCallRateCents: number;
  currency: string;
  mission: {
    name: string;
    manager: { name: string };
    purchaseOrders: { id: string; number: string; budgetHalfDays: number; endDate: IsoDate; consumedHalfDays: number }[];
  };
};
/** Pièce du freelance connecté (`GET /api/compliance/documents/mine`) : la clé de stockage ne sort jamais de Spring. */
type MyDocument = { id: string; kind: DocumentKind; expiresAt: IsoDate | null; fileName: string | null; hasFile: boolean };

/** Contrats (module referential) et pièces (module compliance) du freelance connecté ; null sans fiche freelance. */
async function loadMyMissions(): Promise<{ contracts: MyContract[]; documents: MyDocument[] } | null> {
  const [contracts, documents] = await Promise.all([
    orNull(backend<MyContract[]>("/api/referential/me/contracts")),
    orNull(backend<MyDocument[]>("/api/compliance/documents/mine")),
  ]);
  return contracts && documents ? { contracts: contracts.data, documents: documents.data } : null;
}

async function Content() {
  await requireRole(ROUTES.missions.roles);
  const today = todayIso();
  const freelancer = await loadMyMissions();
  if (!freelancer)
    return (
      <p className={`mt-6 ${card} text-[13.5px] text-ink-muted`}>Aucune fiche freelance n&apos;est rattachée à votre compte.</p>
    );
  const states = documentStates(
    freelancer.documents.map((d) => ({ kind: d.kind, expiresAt: d.expiresAt })),
    today,
  );

  return (
    <div className="mt-5 grid items-start gap-4 min-[1100px]:grid-cols-[minmax(0,1fr)_360px]">
      <section aria-labelledby="mes-contrats" className="flex flex-col gap-3">
        <h2 id="mes-contrats" className="sr-only">
          Mes contrats
        </h2>
        {freelancer.contracts.length === 0 ? <p className={`${card} text-[13.5px] text-ink-muted`}>Aucun contrat.</p> : null}
        {freelancer.contracts.map((c) => {
          const start = c.startDate;
          const end = c.endDate;
          const current = start <= today && end >= today;
          return (
            <article key={c.id} className={card}>
              <div className="flex flex-wrap items-baseline justify-between gap-2">
                <h3 className="text-[15.5px] font-bold">
                  {c.mission.name}
                  {current ? (
                    <span className="ml-2 rounded-pill bg-success-bg px-2 py-0.5 text-[11px] font-bold text-success">
                      En cours
                    </span>
                  ) : null}
                </h3>
                <span className="text-[12.5px] text-ink-subtle">
                  {formatIsoDate(start)} → {formatIsoDate(end)} · manager {c.mission.manager.name}
                </span>
              </div>
              <dl className="mt-3 grid grid-cols-3 gap-2">
                {[
                  ["TJM", formatEur(c.dailyRateCents, c.currency)],
                  ["Heure sup.", formatEur(c.overtimeHourlyRateCents, c.currency)],
                  ["Astreinte", formatEur(c.onCallRateCents, c.currency)],
                ].map(([label, value]) => (
                  <div key={label} className="rounded-cell bg-surface-soft px-3 py-2">
                    <dt className="text-[10.5px] font-semibold tracking-[0.06em] text-ink-subtle uppercase">{label}</dt>
                    <dd className="text-[15px] font-bold tabular-nums">{value}</dd>
                  </div>
                ))}
              </dl>
              <ul className="mt-3 flex flex-col gap-2">
                {c.mission.purchaseOrders.map((p) => {
                  const h = poHealth(p.budgetHalfDays, p.consumedHalfDays);
                  return (
                    <li key={p.id} className="flex flex-col gap-1 text-[12.5px]">
                      <div className="flex justify-between gap-2">
                        <span className="font-semibold">Bon de commande {p.number}</span>
                        <span className="tabular-nums">
                          {formatDays(p.consumedHalfDays)} / {formatDays(p.budgetHalfDays)} j consommés
                        </span>
                      </div>
                      <ConsumptionBar ratio={h.ratio} level={h.level} />
                    </li>
                  );
                })}
              </ul>
            </article>
          );
        })}
      </section>

      <aside className={card} aria-labelledby="mes-pieces">
        <h2 id="mes-pieces" className="text-[15.5px] font-bold">
          Mes pièces justificatives
        </h2>
        <p className="mt-1 text-[12.5px] text-ink-muted">Pièces exigées pour être payé : tenez-les à jour.</p>
        <ul className="mt-3 flex flex-col gap-2">
          {REQUIRED_DOCUMENTS.map((kind) => (
            <li key={kind} className="flex items-center justify-between gap-2 text-[13px]">
              {DOCUMENT_LABELS[kind]}
              <DocumentStatePill state={states[kind]} />
            </li>
          ))}
        </ul>
        {freelancer.documents.length > 0 ? (
          <ul className="mt-4 flex flex-col gap-1.5 border-t border-line-soft pt-3 text-[12.5px]">
            {freelancer.documents.map((d) => (
              <li key={d.id} className="flex flex-wrap justify-between gap-2">
                {d.hasFile ? (
                  <a
                    href={`/api/documents/${encodeURIComponent(d.id)}`}
                    className="font-semibold text-purple underline-offset-2 hover:underline"
                  >
                    {DOCUMENT_LABELS[d.kind]}
                    <span className="sr-only"> — {d.fileName}</span>
                  </a>
                ) : (
                  <span className="font-semibold">{DOCUMENT_LABELS[d.kind]}</span>
                )}
                <span className="text-ink-subtle">expire le {formatIsoDate(d.expiresAt)}</span>
              </li>
            ))}
          </ul>
        ) : null}
        <div className="mt-4 border-t border-line-soft pt-3">
          <h3 className="mb-2 text-[13px] font-bold">Déposer une pièce</h3>
          <UploadDocumentForm />
        </div>
        <p className="mt-4 border-t border-line-soft pt-3 text-[12px] text-ink-muted">
          Vos données personnelles :{" "}
          <a href="/api/rgpd/export" className="font-semibold text-purple underline-offset-2 hover:underline">
            télécharger l&apos;export (JSON)
          </a>
          .
        </p>
      </aside>
    </div>
  );
}
