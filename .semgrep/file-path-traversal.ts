import { readFile, readdir } from "node:fs/promises";
import path from "node:path";
import { getFile, newKey, putFile } from "@/lib/storage";
import { isStorageKey } from "@/lib/storage-keys";

export async function GET(request: Request, { params }: { params: Promise<{ name: string }> }) {
  const name = new URL(request.url).searchParams.get("file") ?? "";
  // ruleid: storage-path-from-user-input
  const a = await getFile(name);
  // ruleid: storage-path-from-user-input, fs-outside-storage-module
  const b = await readFile(path.join("storage", (await params).name));

  if (!isStorageKey(name)) return new Response("Clé invalide", { status: 400 });
  // ok: storage-path-from-user-input
  const c = await getFile(name);
  return new Response(new Uint8Array(Buffer.concat([a ?? Buffer.alloc(0), b, c ?? Buffer.alloc(0)])));
}

export async function upload(data: FormData, png: Buffer) {
  const key = newKey("signatures", "png");
  // ok: storage-path-from-user-input
  await putFile(key, png);
  // ruleid: storage-path-from-user-input
  await putFile(String(data.get("key")), png);
}

export async function scan(root: string) {
  // ruleid: fs-outside-storage-module
  const entries = await readdir(root);
  // ok: fs-outside-storage-module
  const fixed = await readFile("package.json");
  return [entries, fixed];
}
