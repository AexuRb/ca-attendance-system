import { eligible, onSite } from "../business/records";
import type { Workspace } from "./workspace";
import { reactive } from "vue";
import { validateDutyPeriods, type DutyPeriod } from "../../features/settings/dutyPeriods";
import { canManageAttendancePolicy, normalizeAttendancePolicy, type AttendancePolicy } from "../../features/settings/attendancePolicy";
import type { Role } from "../../shared/types";
import type { PreviewDevice, PreviewDevices } from "./devicesPreview";

// The preview shares one roster count and one total per session across all stations.
export function previewKiosks(role: () => Role, devices: PreviewDevices, workspace: Workspace) {
  const { data } = workspace;
  const state = reactive({
    get present() { return data.duties.filter(onSite).length; },
    get sessions() { return data.sessions.filter(eligible); },
    weekdays: [1, 2, 3, 4, 5],
    periods: [{ startTime: "14:00", endTime: "18:00", enabled: true }] as DutyPeriod[],
    policy: normalizeAttendancePolicy(),
  });
  function manager() {
    workspace.write();
    if (role() !== "PRESIDENT" && role() !== "ADMIN") throw new Error("当前角色无权管理签到台。");
  }
  function update(snapshot: PreviewDevice, mode: PreviewDevice["mode"], paused: boolean, trainingId?: number) {
    const session = state.sessions.find(item => item.id === trainingId);
    if (mode === "TRAINING" && !session) throw new Error("请选择可用的培训场次。");
    devices.task(snapshot, mode, paused, session);
    workspace.audit("签到台管理","配置任务",snapshot.name);
  }
  function saveWeekdays(days: number[]) {
    manager();
    if (days.some(day => !Number.isInteger(day) || day < 1 || day > 7)) throw new Error("请核对值班日。");
    if (data.shifts.some(s=>!days.includes(s.weekday))) throw new Error("该值班日仍有排班，请先调整或归档关联排班。");
    workspace.audit("签到台管理","修改值班日",days.join("、"));
    state.weekdays = [...new Set(days)].sort();
  }
  function savePeriods(periods: DutyPeriod[]) {
    manager();
    const error = validateDutyPeriods(periods);
    if (error) throw new Error(error);
    if(data.shifts.some(s=>!periods.some(p=>p.enabled&&p.startTime===s.startTime&&p.endTime===s.endTime))) throw new Error("时段仍被排班使用，请先调整或归档关联排班。");
    workspace.audit("签到台管理","修改时段",periods.length+" 个时段");
    state.periods = periods.map(period => ({ ...period }));
  }
  function savePolicy(policy: AttendancePolicy) {
    workspace.write();
    if (!canManageAttendancePolicy(role())) throw new Error("只有管理员可以修改有效时长规则。");
    workspace.audit("签到台管理","修改计时规则","已更新规则");
    state.policy = normalizeAttendancePolicy(policy);
  }
  return { workspace, devices, state, update, saveWeekdays, savePeriods, savePolicy };
}
export type PreviewKiosks = ReturnType<typeof previewKiosks>;
