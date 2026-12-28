import {deviceApi} from "../api/device";
import type {Client} from "../api/client";
import { reactive } from "vue";
import type { Role } from "../../shared/types";

export interface PreviewDevice {
  id: string;
  name: string;
  state: "ACTIVE" | "SUSPENDED";
  mode: "DUTY" | "TRAINING" | "UNASSIGNED";
  paused: boolean;
  trainingId?: number;
  trainingTitle?: string;
  expiresAt: number | null;
  lastSeen: number | null;
  revision: number;
}
export type DeviceAction = "edit" | "pause" | "resume" | "revoke";
export const actionLabel = { edit: "编辑授权", pause: "暂停授权", resume: "恢复授权", revoke: "撤销授权" };
type PairTicket = { deviceId: string; code: string; description: string; createdAt: number; expiresAt: number };
type Grant = { name: string; expiresAt: number | null };
type HistoryItem = { time: number; action: string; name: string; actor: string };

const day = 86400000;
function ticket(now: number, first = false): PairTicket {
  return {
    deviceId: first ? "00000000-0000-4000-8000-000000000001" : crypto.randomUUID(),
    code: first ? "246810" : String(100000 + Math.floor(Math.random() * 900000)),
    description: "活动室电脑", createdAt: now, expiresAt: now + 300000,
  };
}

// Isolated display fixtures. Never use this source for authenticated device operations.
export function previewDevices(role: () => Role, readOnly = false, server?:Client) {
  const now = Date.now();
  const state = reactive({
    limit: 2,
    devices: readOnly ? [] : [
      { id: "desk", name: "值班室主机", state: "ACTIVE", mode: "DUTY", paused: false, expiresAt: null, lastSeen: now - 12000, revision: 1 },
      { id: "portable", name: "培训笔记本", state: "ACTIVE", mode: "TRAINING", paused: false, trainingId: 1, trainingTitle: "电脑拆装基础",
        expiresAt: now + 7 * day, lastSeen: now - 12 * 60000, revision: 1 },
    ] as PreviewDevice[],
    pending: readOnly ? null : ticket(now, true) as PairTicket | null,
    history: readOnly ? [] : [
      { time: now - 2 * day, action: "批准临时授权", name: "培训笔记本", actor: "会长" },
      { time: now - 16 * day, action: "批准长期授权", name: "值班室主机", actor: "管理员" },
    ] as HistoryItem[],
  });
  const remote=server && deviceApi(server);
  let sequence=0;
  async function reload(){
    if(!remote)return;
    const id=++sequence;
    const inventory=await remote.list();
    if(id!==sequence)return;
    state.limit=inventory.limit;
    state.devices=inventory.devices.flatMap(d=>d.state==="ACTIVE"||d.state==="SUSPENDED"?
      [{...d,state:d.state,trainingId:d.trainingId??undefined,trainingTitle:d.trainingTitle??undefined}]:[]);
  }
  const hooks={write:()=>{},audit:(_a:string,_n:string)=>{}};
  function manager() {
    hooks.write();
    if (role() !== "ADMIN" && role() !== "PRESIDENT") throw new Error("当前角色无权管理设备。");
  }
  function log(action: string, name: string, time = Date.now(), actor = role() === "ADMIN" ? "管理员" : "会长") {
    hooks.audit(action,name);
    state.history.unshift({ time, action, name, actor });
  }
  function refresh() {
    if(remote)return;
    const current = Date.now();
    if (state.pending && state.pending.expiresAt <= current) state.pending = null;
    for (const device of [...state.devices]) {
      if (device.expiresAt !== null && device.expiresAt <= current) {
        log("授权到期", device.name, device.expiresAt, "系统");
        state.devices.splice(state.devices.indexOf(device), 1);
      }
    }
  }
  function generate() {
    manager();
    refresh();
    state.pending ??= ticket(Date.now());
  }
  function review(input: string) {
    manager();
    refresh();
    const request = state.pending;
    if (!request || (input !== request.code && input !== `ca-pair:1:${request.code}:${request.deviceId}`)) {
      throw new Error("配对码无效或已过期，请核对当前预览申请。");
    }
    return { ...request };
  }
  function validate(grant: Grant) {
    if (!grant.name.trim() || grant.name.length > 64) throw new Error("请填写设备名称，最多 64 字。");
    if (grant.expiresAt !== null && (!Number.isFinite(grant.expiresAt) || grant.expiresAt <= Date.now())) {
      throw new Error("请选择将来的授权截止时间。");
    }
  }
  function current(snapshot: PreviewDevice) {
    const found = state.devices.find(d => d.id === snapshot.id && d.revision === snapshot.revision);
    if (!found) throw new Error("设备状态已变化，请返回列表重新选择。");
    return found;
  }
  function approve(request: PairTicket, grant: Grant, replace?: PreviewDevice) {
    const checked = review(request.code);
    if (checked.deviceId !== request.deviceId) throw new Error("申请已变更，请重新核对。");
    validate(grant);
    const old = replace && current(replace);
    if (!old && state.devices.length >= state.limit) throw new Error("名额已满，请选择要替换的设备。");
    const device: PreviewDevice = { ...grant, id: checked.deviceId, revision: 1, state: "ACTIVE", mode: "UNASSIGNED", paused: false, lastSeen: null };
    if (old) {
      state.devices.splice(state.devices.indexOf(old), 1, device);
      log("替换设备", old.name + " → " + grant.name);
    } else {
      state.devices.push(device);
      log(grant.expiresAt ? "批准临时授权" : "批准长期授权", grant.name);
    }
    state.pending = null;
  }
  function change(snapshot: PreviewDevice, action: DeviceAction, grant: Grant) {
    manager();
    refresh();
    const device = current(snapshot);
    if (action === "revoke") state.devices.splice(state.devices.indexOf(device), 1);
    else {
      if (action === "edit") {
        validate(grant);
        Object.assign(device, grant);
      } else device.state = action === "pause" ? "SUSPENDED" : "ACTIVE";
      device.revision++;
    }
    log(actionLabel[action], device.name);
  }
  function setLimit(value: number) {
    hooks.write();
    if (role() !== "ADMIN") throw new Error("仅管理员可以更改上限。");
    refresh();
    if (!Number.isInteger(value) || value < 1 || value > 2147483647) throw new Error("请填写有效的正整数。");
    if (value < state.devices.length) throw new Error("上限不能低于已占用的名额，请先撤销多余授权。");
    if (value === state.limit) return;
    log("调整设备上限", state.limit + " 台 → " + value + " 台");
    state.limit = value;
  }
  function task(snapshot: PreviewDevice, mode: PreviewDevice["mode"], paused: boolean, training?: { id: number; title: string }) {
    manager();
    refresh();
    const device = current(snapshot);
    if (device.state !== "ACTIVE") throw new Error("请先在设备管理中恢复授权。");
    if ((mode === "TRAINING") !== !!training) throw new Error("请核对签到模式和培训场次。");
    Object.assign(device, { mode, paused, trainingId: training?.id, trainingTitle: training?.title });
    device.revision++;
  }
  let requested=state.pending?.deviceId;
  function apply(){
    hooks.write();refresh();
    state.pending??=ticket(Date.now());
    requested=state.pending.deviceId;
  }
  function paired(){return state.devices.find(d=>d.id===requested);}
  return {remote,reload,apply,paired,hooks,state,refresh, generate, review, approve, change, setLimit, task };
}
export type PreviewDevices = ReturnType<typeof previewDevices>;
