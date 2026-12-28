import { onMounted, onUnmounted, ref } from "vue";
import { ApiError } from "../api/client";
import { execute, type Device } from "../api/device";
import type { PreviewDevice } from "../preview/devicesPreview";
import type { StationChoice } from "../preview/stationPreview";
import { requireThat } from "../ui/work";

export type Credential = { deviceId: string; privateKey: CryptoKey };
type Board = {
  present: { total: number; names: string[] };
  week: { date: string; start: string; end: string; names: string[] }[];
};
type Training = {
  title: string;
  trainingDate: string;
  startTime: string | null;
  endTime: string | null;
  durationHours: number;
  count: number;
};
type Status = { device: Device; lease: string | null; training: Training | null };

export function useConnection(key: Credential) {
  const { deviceId, privateKey } = key;
  const state = ref<"waiting" | "active" | "busy" | "offline">("waiting");
  const device = ref<PreviewDevice>();
  const board = ref<Board>();
  const training = ref<Training>();
  const problem = ref("");
  let lease = "",
    epoch = 0,
    polling = false;
  let timer: ReturnType<typeof setInterval>;
  const reset = () => {
    board.value = undefined;
    training.value = undefined;
    device.value = undefined;
  };
  function unavailable(e: unknown) {
    reset();
    state.value = e instanceof ApiError && e.status === 409 ? "busy" : "offline";
    problem.value =
      e instanceof ApiError && [403, 404].includes(e.status)
        ? "当前授权或使用权已失效，请核对设备状态。"
        : "暂时无法连接签到台，请重试。";
  }
  function install(status: Status) {
    const d = status.device;
    if (device.value?.revision !== d.revision) board.value = undefined;
    requireThat(d.id === deviceId && d.state === "ACTIVE", "设备未授权");
    device.value = {
      ...d,
      state: "ACTIVE",
      trainingId: d.trainingId ?? undefined,
      trainingTitle: d.trainingTitle ?? undefined,
    };
    training.value = status.training ?? undefined;
    if (d.paused || d.mode !== "DUTY") board.value = undefined;
    state.value = "active";
    problem.value = "";
  }
  async function loadBoard(token: number) {
    const d = device.value;
    if (!d || d.paused || d.mode !== "DUTY") return;
    const latest = await execute<Board>(deviceId, privateKey, { op: "BOARD", lease, revision: d.revision });
    if (token === epoch && d.revision === device.value?.revision) board.value = latest;
  }
  async function poll() {
    if (!lease || polling || state.value !== "active") return;
    polling = true;
    const token = epoch;
    try {
      const status = await execute<Status>(deviceId, privateKey, { op: "STATUS", lease, revision: 0 });
      if (token !== epoch) return;
      install(status);
      await loadBoard(token);
    } catch (e) {
      if (token === epoch) unavailable(e);
    } finally {
      polling = false;
    }
  }
  async function acquire(takeover = false) {
    const token = ++epoch;
    state.value = "waiting";
    reset();
    try {
      if (lease && !takeover) {
        try {
          const current = await execute<Status>(deviceId, privateKey, { op: "STATUS", lease, revision: 0 });
          if (token !== epoch) return;
          install(current);
          return await loadBoard(token);
        } catch {
          lease = "";
        }
      }
      if (token !== epoch) return;
      const status = await execute<Status>(deviceId, privateKey, {
        op: takeover ? "TAKEOVER" : "ACQUIRE",
        revision: 0,
      });
      if (token !== epoch) {
        if (status.lease) void release(status.lease);
        return;
      }
      requireThat(status.lease, "未取得使用权");
      lease = status.lease;
      install(status);
    } catch (e) {
      if (token === epoch) unavailable(e);
    }
  }
  async function release(secret: string) {
    try {
      await execute(deviceId, privateKey, { op: "RELEASE", lease: secret, revision: 0 });
    } catch {
      /* Server expires abandoned leases. */
    }
  }
  function leave() {
    epoch++;
    if (lease) void release(lease);
    lease = "";
    reset();
    state.value = "waiting";
  }
  function resume(e: PageTransitionEvent) {
    if (e.persisted) void acquire();
  }
  onMounted(() => {
    void acquire();
    timer = setInterval(poll, 15000);
    window.addEventListener("pagehide", leave);
    window.addEventListener("pageshow", resume);
  });
  onUnmounted(() => {
    clearInterval(timer);
    window.removeEventListener("pagehide", leave);
    window.removeEventListener("pageshow", resume);
    leave();
  });
  function blocked() {
    if (state.value === "offline") return problem.value;
    const d = device.value;
    if (!d) return "";
    if (d.expiresAt !== null && d.expiresAt <= Date.now()) return "设备授权已过期";
    if (d.paused) return "签到台已暂停";
    if (d.mode === "UNASSIGNED") return "等待配置签到任务";
    if (d.mode === "TRAINING" && !training.value) return "培训场次不可用";
    return "";
  }
  async function lookup(d: PreviewDevice, query: string): Promise<StationChoice[]> {
    const revision = d.revision;
    const rows = await execute<Pick<StationChoice, "selection" | "action" | "grade" | "name" | "maskedStudentNo">[]>(
      deviceId,
      privateKey,
      { op: "LOOKUP", lease, revision, query: query.trim() },
    );
    return rows.map((row) => ({ ...row, revision, deviceId, expires: Date.now() + 30000 }));
  }
  async function submit(choice: StationChoice) {
    requireThat(
      typeof choice.selection === "string" && choice.revision === device.value?.revision && choice.expires > Date.now(),
      "请重新查询。",
    );
    await execute(deviceId, privateKey, {
      op: "SUBMIT",
      lease,
      revision: choice.revision,
      selection: choice.selection,
      action: choice.action,
      requestId: crypto.randomUUID(),
    });
    void poll();
  }
  return { state, acquire, device, board, training, blocked, lookup, submit, poll };
}
