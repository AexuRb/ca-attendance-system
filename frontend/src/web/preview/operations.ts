import { reactive } from "vue";
import { stamp, requireThat } from "../ui/work";
import type { PreviewKiosks } from "./kiosksPreview";
import type { Workspace } from "./workspace";

export interface Online {
  id: string;
  userId: number;
  agent: string;
  started: number;
  expires: number;
  local: boolean;
}
export function seedSessions(ids: number[]): Online[] {
  return ids.flatMap((userId) =>
    ["当前浏览器", "移动端浏览器"].map((agent, i) => ({
      userId,
      id: crypto.randomUUID(),
      agent,
      started: Date.now() - i * 3600000,
      expires: Date.now() + (12 - i) * 3600000,
      local: i === 0,
    })),
  );
}
export function operations(readOnly = false) {
  return {
    prefs: {} as Record<number, { theme: string; motion: string }>,
    policy: { enabled: false, message: "系统维护中，请稍后再试。", backupHours: 0, logDays: 0, businessDays: 0 },
    rules: { sessionHours: 12, maxSessions: 3, passwordLength: 8, verifyMinutes: 5, maxFailures: 5, lockMinutes: 10 },
    online: readOnly ? [] : seedSessions([9, 3, 14, 15]),
    history: [] as { userId: number; time: string; agent: string; action: string }[],
    verifiedUntil: 0,
    verification: "",
    signOut: "",
    securityEvents: [] as string[],
  };
}
export function revoke(w: Workspace, ids: string[], all = false) {
  if (all) w.admin();
  const d = w.data;
  const matches = d.online.filter((item) => ids.includes(item.id) && (all || item.userId === w.who().id));
  requireThat(matches.length && matches.length === ids.length, "会话已变化，请刷新。");
  d.online = d.online.filter((item) => !ids.includes(item.id));
  if (matches.some((item) => item.local && item.userId === w.who().id)) d.signOut = "当前会话已撤销";
  w.saved("会话管理", "撤销登录", matches.length + " 台设备");
}
export function archives(source: PreviewKiosks) {
  const w = source.workspace,
    d = w.data;
  const files = reactive([] as { name: string; time: string; bytes: number; kind: string; payload: string }[]);
  function create(kind = "手动备份") {
    w.manager();
    const { members, duties, sessions, shifts, repairs, notices, terms, policy, nextId, logs } = d;
    const { weekdays, periods, policy: timing } = source.state;
    const payload = JSON.stringify({
      members,
      duties,
      sessions,
      shifts,
      repairs,
      notices,
      terms,
      policy,
      nextId,
      logs,
      weekdays,
      periods,
      timing,
    });
    const entry = {
      name: "preview-" + Date.now() + ".json",
      time: stamp(),
      kind,
      bytes: new Blob([payload]).size,
      payload,
    };
    files.unshift(entry);
    w.saved("备份与恢复", "创建备份", entry.name);
    return entry;
  }
  function restore(name: string) {
    w.admin();
    const row = files.find((f) => f.name === name);
    requireThat(row, "请重新选择快照。");
    const { weekdays, periods, timing, ...snapshot } = JSON.parse(row.payload);
    const safety = create("恢复前快照");
    Object.assign(d, snapshot);
    Object.assign(source.state, { weekdays, periods, policy: timing });
    w.devices.state.devices = [];
    w.devices.state.pending = null;
    d.online = [];
    w.audit("备份与恢复", "恢复预览", name + " · " + safety.name);
    d.signOut = "预览快照已恢复，请重新登录并重新授权设备";
  }
  return { files, create, restore };
}
export type Archives = ReturnType<typeof archives>;
