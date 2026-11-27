import "server-only";
import { cache } from "react";
import type { CurrentUser } from "@/lib/auth/dal";
import { backend } from "@/lib/backend/client";

/** CRA en attente de validation dans le périmètre de l'utilisateur (badge de la sidebar), compté par Spring. */
// Mis en cache par requête : la navigation est rendue deux fois (tiroir mobile + sidebar).
export const pendingValidationCount = cache(async (user: CurrentUser): Promise<number> => {
  if (user.role === "FREELANCE") return 0;
  return (await backend<{ count: number }>("/api/timesheets/pending-count")).data.count;
});
