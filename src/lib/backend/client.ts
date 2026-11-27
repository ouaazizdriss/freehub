import "server-only";
import { auth } from "@/auth";
import { clientIp } from "@/lib/rate-limit";
import { bearerFor } from "./token";
import { serviceBearer } from "./service";

/**
 * Client HTTP du backend Spring, appelé côté serveur uniquement (le navigateur ne parle qu'à Next.js).
 * L'utilisateur est celui de la session Auth.js ; Spring relit rôle et état en base à chaque appel.
 */

/** Erreur RFC 9457 renvoyée par Spring (contrat 2.4, § 4.2). */
export class BackendError extends Error {
  constructor(
    readonly status: number,
    readonly type: string,
    readonly detail: string,
    readonly errors: { pointer: string; message: string }[] = [],
    /** Corps complet du problème (extensions propres à un endpoint, ex. `issues` du CRA). */
    readonly body: Record<string, unknown> = {},
  ) {
    super(detail);
  }
}

export type BackendResponse<T> = { data: T; etag: string | null; status: number };

function baseUrl(): string {
  const url = process.env.BACKEND_URL ?? "http://localhost:8080";
  return url.replace(/\/$/, "");
}

/** Utilisateur de la session (identifiant + version), sans relecture en base. */
export async function sessionActor(): Promise<{ id: string; sessionVersion: number } | null> {
  const session = await auth();
  const id = session?.user?.id;
  const sv = (session as (typeof session & { sv?: number }) | null)?.sv;
  return id && typeof sv === "number" ? { id, sessionVersion: sv } : null;
}

type Init = {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  json?: unknown;
  form?: FormData;
  ifMatch?: number | string;
  actor?: { id: string; sessionVersion: number } | null;
  /** Appel sans utilisateur (vérification publique d'un code). */
  anonymous?: boolean;
  /** Jeton déjà connu (connexion Entra, événement de déconnexion : la requête ne porte pas encore ou plus la session). */
  bearer?: string;
  /** Canal service (ADR-0030) : jeton de service de Next.js, sans utilisateur (`/api/internal/**`, connexion de démo). */
  service?: boolean;
};

/** Adresse du visiteur ; hors d'une requête (aucun en-tête à lire), rien. */
async function visitorIp(): Promise<string | null> {
  try {
    return await clientIp();
  } catch {
    return null;
  }
}

async function call(path: string, init: Init = {}): Promise<Response> {
  const headers = new Headers({ Accept: "application/json, application/problem+json" });
  if (!init.anonymous) {
    const token = init.service
      ? await serviceBearer()
      : (init.bearer ?? (await bearerFor(init.actor !== undefined ? init.actor : await sessionActor())));
    if (!token) throw new BackendError(401, "/problems/unauthenticated", "Authentification requise");
    headers.set("Authorization", `Bearer ${token}`);
  }
  const ip = await visitorIp();
  if (ip) headers.set("X-Client-IP", ip);
  if (init.ifMatch !== undefined) headers.set("If-Match", `"${init.ifMatch}"`);
  let body: BodyInit | undefined;
  if (init.form) body = init.form;
  else if (init.json !== undefined) {
    headers.set("Content-Type", "application/json");
    body = JSON.stringify(init.json);
  }
  const res = await fetch(`${baseUrl()}${path}`, { method: init.method ?? "GET", headers, body, cache: "no-store" });
  if (!res.ok) {
    let problem: { type?: string; detail?: string; errors?: { pointer: string; message: string }[] } = {};
    try {
      problem = await res.json();
    } catch {
      /* corps non JSON */
    }
    throw new BackendError(
      res.status,
      problem.type ?? "/problems/internal",
      problem.detail ?? res.statusText,
      problem.errors ?? [],
      problem as Record<string, unknown>,
    );
  }
  return res;
}

function etagOf(res: Response): string | null {
  return res.headers.get("ETag")?.replace(/^W\//, "").replace(/"/g, "") ?? null;
}

/** Appel JSON. */
export async function backend<T>(path: string, init: Init = {}): Promise<BackendResponse<T>> {
  const res = await call(path, init);
  const data = res.status === 204 ? (undefined as T) : ((await res.json()) as T);
  return { data, etag: etagOf(res), status: res.status };
}

/** Appel renvoyant un fichier (PDF, Excel, image) : le corps et les en-têtes utiles sont repris tels quels. */
export async function backendFile(path: string, init: Init = {}): Promise<Response> {
  const res = await call(path, init);
  const out = new Headers();
  for (const h of ["Content-Type", "Content-Disposition", "Cache-Control", "X-Content-Type-Options", "Content-Security-Policy"]) {
    const v = res.headers.get(h);
    if (v) out.set(h, v);
  }
  return new Response(res.body, { status: res.status, headers: out });
}

/** Une 404 du backend (inexistant ou hors périmètre) devient null. */
export async function orNull<T>(p: Promise<T>): Promise<T | null> {
  try {
    return await p;
  } catch (e) {
    if (e instanceof BackendError && e.status === 404) return null;
    throw e;
  }
}
