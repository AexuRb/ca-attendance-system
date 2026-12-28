import { addParticipant, createDuty, defaultHours, onSite } from "../business/records";
import { timeKey, stamp } from "../ui/work";
import type { PreviewKiosks } from "./kiosksPreview";
import type { PreviewDevice } from "./devicesPreview";

export type StationAction = "CHECK_IN" | "CHECK_OUT" | "TRAINING" | "REGISTERED";
export interface StationChoice {
  name: string;
  grade: string;
  maskedStudentNo: string;
  action: StationAction;
  selection: number | string;
  deviceId: string;
  revision: number;
  expires: number;
}


export function stationPreview(kiosks: PreviewKiosks) {
  const { devices, state } = kiosks;
  const { data, audit } = kiosks.workspace;
  const present = (id: number) => data.duties.find(row => row.userId === id && onSite(row));
  function session(device: PreviewDevice) {
    return state.sessions.find(item => item.id === device.trainingId);
  }
  function blocked(device?: PreviewDevice) {
    if(data.policy.enabled)return data.policy.message;
    if (!device || (device.expiresAt !== null && device.expiresAt <= Date.now())) return "设备未授权或授权已过期";
    if (device.state !== "ACTIVE") return "设备授权已暂停";
    if (device.paused) return "签到台已暂停";
    if (device.mode === "UNASSIGNED") return "等待配置签到任务";
    if (device.mode === "TRAINING" && !session(device)) return "培训场次不可用";
    return "";
  }
  function validate(device: PreviewDevice) {
    const current = devices.state.devices.find(item => item.id === device.id);
    if (!current || current.revision !== device.revision || blocked(current)) throw new Error("签到任务已变更，请重新查询。");
  }
  function action(device: PreviewDevice, index: number): StationAction {
    if (device.mode === "TRAINING") return session(device)?.roster.some(row => row.userId === index) ? "REGISTERED" : "TRAINING";
    return present(index) ? "CHECK_OUT" : "CHECK_IN";
  }
  function lookup(device: PreviewDevice, query: string): StationChoice[] {
    validate(device);
    const text = query.trim();
    if (text.length < 2 || text.length > 64) throw new Error("请输入学号或完整姓名。");
    const choices = data.members.filter(person => person.status === "ACTIVE").flatMap(({ id, studentNo: number, name, grade }) =>
      number === text || name === text ? [{
        name, grade: grade || "", maskedStudentNo: "****" + number.slice(number.length >= 8 ? -4 : -2), selection: id,
        action: action(device, id), deviceId: device.id, revision: device.revision, expires: Date.now() + 120000,
      }] : []);
    if (!choices.length) throw new Error("未找到启用的成员，请核对学号或完整姓名。");
    return choices;
  }
  function submit(device: PreviewDevice, selected: StationChoice) {
    validate(device);
    const index = selected.selection;
    if(typeof index!=="number")throw new Error("请重新查询。");
    const member = data.members.find(person => person.id === index && person.status === "ACTIVE");
    if (device.id !== selected.deviceId || device.revision !== selected.revision || selected.expires <= Date.now()
        || !member || member.name !== selected.name || action(device, index) !== selected.action || selected.action === "REGISTERED") {
      throw new Error("登记状态已变化，请重新查询。");
    }
    if (selected.action === "TRAINING") {
      const current = session(device)!;
      addParticipant(current,member,defaultHours(current));
      current.roster[0]!.signedAt=stamp();
      audit("培训记录", "现场登记", current.title + " · " + member.name, device.name);
    } else {
      if (selected.action === "CHECK_IN") {
        const row = createDuty(data.nextId++, member);
        row.dutyDay = state.weekdays.includes(new Date(row.dutyDate).getUTCDay() || 7);
        row.withinDutyPeriod = state.periods.some(p => p.enabled && p.startTime <= row.checkInTime && row.checkInTime < p.endTime);
        Object.assign(row, state.policy);
        data.duties.unshift(row);
      } else {
        const row = present(index)!;
        row.checkOutTime = timeKey();
        row.checkOutStatus = member.role === "MEMBER" ? "PENDING" : "AUTO_APPROVED";
        row.revision++;
      }
      audit("值班记录", selected.action === "CHECK_IN" ? "现场签到" : "现场签退", member.name, device.name);
    }
  }
  return { devices, session, blocked, lookup, submit, names: () => data.duties.filter(onSite).map(row => row.name) };
}
export type StationPreview = ReturnType<typeof stationPreview>;
