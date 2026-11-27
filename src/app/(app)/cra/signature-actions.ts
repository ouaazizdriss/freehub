"use server";

import { refresh } from "next/cache";
import { z } from "zod";
import { requireRole } from "@/lib/auth/dal";
import { backend, BackendError } from "@/lib/backend/client";

export type SignatureResult = { ok: true } | { ok: false; message: string };

const MAX_SIGNATURE_BYTES = 1024 * 1024;

const SignatureInput = z.object({
  signature: z
    .instanceof(File, { error: "Choisissez une image." })
    .refine((f) => f.size > 0, { error: "Choisissez une image." })
    .refine((f) => f.size <= MAX_SIGNATURE_BYTES, { error: "Image trop lourde (1 Mo maximum)." }),
});

/**
 * Dépôt de la signature du freelance (PNG/JPG ≤ 1 Mo), par le module compliance de Spring : limite de dépôts, format
 * vérifié sur le contenu (pas sur l'extension ni le type MIME déclaré), image réencodée en PNG (métadonnées et contenu
 * parasite supprimés), rognée de ses marges blanches et réduite. La signature est réutilisée d'un mois sur l'autre.
 */
export async function uploadSignature(formData: FormData): Promise<SignatureResult> {
  await requireRole(["FREELANCE"]);
  const parsed = SignatureInput.safeParse({ signature: formData.get("signature") });
  if (!parsed.success) return { ok: false, message: parsed.error.issues[0]?.message ?? "Choisissez une image." };
  const form = new FormData();
  form.set("signature", parsed.data.signature, parsed.data.signature.name);
  try {
    await backend("/api/compliance/signature", { method: "PUT", form });
  } catch (e) {
    // 400 : image refusée (format, taille, dimensions) ; 503 : traitements d'image saturés, à réessayer (E8-SEC-05) ;
    // 429 : limite de débit. Message de Spring affiché tel quel.
    if (e instanceof BackendError && [400, 429, 503].includes(e.status)) return { ok: false, message: e.detail };
    throw e;
  }
  refresh();
  return { ok: true };
}
