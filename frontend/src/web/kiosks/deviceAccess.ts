import { onUnmounted, ref, shallowRef } from "vue";
import { ApiError } from "../api/client";
import { execute, type Ticket } from "../api/device";
import type { Credential } from "./connection";

type Pending = Credential & { pendingUntil?: number };
type Grant = { deviceId: string; expiresAt: number | null };

// Structured clone preserves a non-exportable CryptoKey. An unfinished replacement never destroys a valid grant.
async function credential(
  which: "current" | "pending",
  value?: Pending,
): Promise<Pending | undefined> {
  const db = await new Promise<IDBDatabase>((resolve, reject) => {
    const req = indexedDB.open("ca-kiosk", 1);
    req.onupgradeneeded = () => req.result.createObjectStore("keys");
    req.onerror = () => reject(req.error);
    req.onsuccess = () => resolve(req.result);
  });
  try {
    return await new Promise((resolve, reject) => {
      const tx = db.transaction("keys", value === undefined ? "readonly" : "readwrite");
      const keys = tx.objectStore("keys");
      let result: Pending | undefined;
      if (!value) {
        const req = keys.get(which);
        req.onsuccess = () => { result = req.result; };
      } else if (which === "pending") {
        keys.put(value, "pending");
      } else {
        // 同一事务内核对申请并替换凭证，防止迟到的审批覆盖另一标签页的新申请。
        const pending = keys.get("pending");
        pending.onsuccess = () => {
          if (pending.result?.deviceId !== value.deviceId) return;
          result = { deviceId: value.deviceId, privateKey: value.privateKey };
          keys.put(result, "current");
          keys.delete("pending");
        };
      }
      tx.oncomplete = () => resolve(result);
      tx.onabort = () => reject(tx.error);
    });
  } finally {
    db.close();
  }
}

async function verify(key: Credential) {
  const grant = await execute<Grant>(key.deviceId, key.privateKey, { op: "VERIFY", revision: 0 });
  if (grant.deviceId !== key.deviceId || !(grant.expiresAt === null || grant.expiresAt > Date.now())) {
    throw new ApiError(403);
  }
  return grant;
}

export function useDeviceAccess(enabled: () => boolean) {
  const known = shallowRef<Credential>();
  const ticket = shallowRef<Ticket>();
  const pendingUntil = ref(0);
  const problem = ref("");
  let generation = 0;
  let poll: number | undefined;
  let expiry: number | undefined;

  function pause() {
    ++generation;
    clearTimeout(poll);
    clearTimeout(expiry);
    known.value = undefined;
  }

  async function apply(request: Ticket, privateKey: CryptoKey) {
    await credential("pending", { deviceId: request.deviceId, privateKey, pendingUntil: request.expiresAt });
    ticket.value = request;
    pendingUntil.value = request.expiresAt;
    problem.value = "";
    void refresh();
  }

  async function refresh(): Promise<Credential | undefined> {
    if (!enabled()) return;
    clearTimeout(poll);
    const token = ++generation;
    let delay = 0;
    let verified: Credential | undefined;
    let expiresAt: number | null = null;
    let issue = "";
    try {
      const pending = await credential("pending");
      if (token !== generation) return;
      pendingUntil.value = pending?.pendingUntil ?? 0;
      if (pending) {
        // 即使配对码刚过期也再核验一次，审批可能发生在页面关闭期间。
        if (ticket.value?.deviceId !== pending.deviceId) ticket.value = undefined;
        if (pendingUntil.value > Date.now()) delay = 3000;
        try {
          const grant = await verify(pending);
          if (token !== generation) return;
          const saved = await credential("current", pending);
          if (token !== generation) return;
          if (saved?.deviceId === pending.deviceId) {
            verified = saved;
            expiresAt = grant.expiresAt;
            pendingUntil.value = 0;
            delay = 12000;
          }
        } catch (e) {
          // 待审批时尚未创建设备记录，404 属于正常等待。
          if (!(e instanceof ApiError && e.status === 404)) {
            delay ||= 12000;
            issue = "暂时无法确认授权，正在重试。";
          }
        }
      }
      if (!verified && token === generation) {
        const current = await credential("current");
        if (current) {
          delay ||= 12000;
          const grant = await verify(current);
          verified = current;
          expiresAt = grant.expiresAt;
        }
      }
    } catch (e) {
      if (!pendingUntil.value) issue = e instanceof ApiError && [403, 404].includes(e.status)
        ? "当前授权不可用，请联系会长或管理员。"
        : "无法验证设备，请检查网络和浏览器存储权限。";
    }
    if (token !== generation || !enabled()) return;
    if (verified && !pendingUntil.value && ticket.value?.deviceId !== verified.deviceId) ticket.value = undefined;
    known.value = verified;
    problem.value = issue;
    clearTimeout(expiry);
    if (expiresAt !== null && expiresAt - Date.now() < 2147483647) {
      expiry = window.setTimeout(() => { known.value = undefined; }, Math.max(0, expiresAt - Date.now()));
    }
    if (delay) poll = window.setTimeout(() => {
      if (!document.hidden) void refresh();
    }, delay);
    return verified;
  }

  onUnmounted(pause);
  return { known, ticket, pendingUntil, problem, refresh, pause, apply };
}
