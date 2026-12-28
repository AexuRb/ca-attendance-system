import { entry } from "./access";
import type { Client } from "./client";
import { requireThat } from "../ui/work";
export interface Ticket {
  deviceId: string;
  code: string;
  description: string;
  qrPayload: string;
  createdAt: number;
  expiresAt: number;
}
type Grant = { name: string; expiresAt: number | null };
type Task = { mode: "UNASSIGNED" | "DUTY" | "TRAINING"; trainingId: number | null; paused: boolean };
export type Device = Task &
  Grant & {
    id: string;
    revision: number;
    state: "ACTIVE" | "SUSPENDED" | "EXPIRED" | "REVOKED";
    createdAt: number;
    lastSeen: number | null;
    trainingTitle: string | null;
    trainingStatus: string | null;
  };
type Inventory = { limit: number; occupied: number; devices: Device[] };
export function deviceApi(send: Client) {
  return {
    list: () => send<Inventory>("devices"),
    preview: (code: string) => send<Ticket>("devices/preview", { method: "POST", body: { code } }),
    approve: (
      { code, deviceId }: Pick<Ticket, "code" | "deviceId">,
      grant: Grant,
      old?: Pick<Device, "id" | "revision">,
    ) =>
      send<Device>("devices", {
        method: "POST",
        body: { code, deviceId, ...grant, replaceId: old?.id, replaceRevision: old?.revision },
      }),
    limit: (limit: number) => send<Inventory>("devices/limit", { method: "PUT", body: { limit } }),
    edit: (
      { id, revision }: Pick<Device, "id" | "revision">,
      state: "ACTIVE" | "SUSPENDED" | "REVOKED",
      grant?: Grant,
    ) => send<Device>("devices/" + id, { method: "PUT", body: { revision, state, ...grant } }),
    task: ({ id, revision }: Pick<Device, "id" | "revision">, task: Task) =>
      send<Device>("devices/" + id + "/task", { method: "PUT", body: { revision, ...task } }),
  };
}
function encoded(bytes: ArrayBuffer) {
  return btoa(String.fromCharCode(...new Uint8Array(bytes)))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replace(/=+$/, "");
}
// Persistence of the non-exportable CryptoKey is the caller's responsibility. No account cookie on kiosk operations.
export async function pair(description: string) {
  const keys = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, false, ["sign", "verify"]);
  const publicKey = encoded(await crypto.subtle.exportKey("spki", keys.publicKey));
  const ticket = await entry<Ticket>("kiosk/pair", { publicKey, description });
  return { ticket, privateKey: keys.privateKey };
}
type Challenge = { deviceId: string; nonce: string; expiresAt: number; revision: number; generation: string };
type Command = (
  | { op: "VERIFY" | "ACQUIRE" | "TAKEOVER" }
  | ({ lease: string } & (
      | { op: "STATUS" | "BOARD" | "RELEASE" }
      | { op: "LOOKUP"; query: string }
      | { op: "SUBMIT"; selection: string; action: string; requestId: string }
    ))
) & { revision: number };
export async function execute<T>(deviceId: string, key: CryptoKey, command: Command) {
  const signal = command.op === "VERIFY" ? AbortSignal.timeout(6000) : undefined;
  const { nonce, expiresAt, revision, deviceId: id } = await entry<Challenge>("kiosk/challenge", { deviceId }, false, signal);
  const control = ["VERIFY", "ACQUIRE", "TAKEOVER", "STATUS", "RELEASE"].includes(command.op);
  requireThat(id === deviceId && (control || revision === command.revision), "设备任务已更改，请重新获取任务。");
  const payload = JSON.stringify({ ...command, revision });
  const bytes = new TextEncoder().encode([location.origin, deviceId, nonce, expiresAt, payload].join("\n"));
  const signature = encoded(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, key, bytes));
  return entry<T>("kiosk/execute", { deviceId, nonce, payload, signature }, false, signal);
}
