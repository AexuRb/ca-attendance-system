import type { Client } from "../api/client";
import { operations } from "./operations";
import { seedRepairs, seedNotices } from "../business/affairs";
import { seedShifts } from "../business/shifts";
import { inject, reactive, type InjectionKey } from "vue";
import { type Role } from "../../shared/types";
import { type Person, type Session, type Duty, createDuty, addParticipant, defaultHours } from "../business/records";
import type { PreviewDevices } from "./devicesPreview";
import { dayKey, stamp, timeKey, requireThat } from "../ui/work";
import type { Term } from "../settings/settings";
import type { Destination } from "../navigation";

const aliases = [
  "沈知夏",
  "顾言",
  "许星河",
  "苏雨桐",
  "周宁",
  "夏青",
  "陈远",
  "陆晴",
  "林悦",
  "李华",
  "李华",
  "方舟",
  "唐新月",
  "李云",
  "陆晨",
  "韩舟",
  "蒋航",
  "华泽",
  "杨阳",
  "余文",
  "白雨",
  "高铭",
  "季宁",
  "易晓",
  "朱语",
  "方明",
  "付然",
  "夏荷",
  "左嘉",
  "田源",
  "黄鑫",
  "俞欣",
  "曾齐",
  "丁依",
  "余夕",
  "何安",
  "简越",
  "张辰",
  "安越",
  "曹岩",
  "罗宁",
  "魏苒",
];
export const actors = { MEMBER: 9, MINISTER: 3, PRESIDENT: 14, ADMIN: 15 };
export function seedMembers(): Person[] {
  return aliases.map((name, i) => {
    const id = i + 1;
    const role: Role =
      id === 15 ? "ADMIN" : id === 14 ? "PRESIDENT" : [2, 3, 6, 16, 19].includes(id) ? "MINISTER" : "MEMBER";
    return {
      id,
      name,
      studentNo: String(990000204000 + id),
      role,
      grade: 2025 - (i % 3) + "级",
      major: ["计算机学院", "信息工程学院", "理学院"][i % 3],
      phone: "",
      qq: "",
      disassemblyAssessment: role !== "MEMBER" || i % 3 !== 0 ? "PASSED" : "NOT_PASSED",
      osReinstallAssessment: role !== "MEMBER" || i % 2 ? "PASSED" : "NOT_PASSED",
      status: id === 42 ? "DISABLED" : "ACTIVE",
      locked: id === 12,
      revision: 1,
    };
  });
}
function seedSessions(members: Person[]) {
  return ["电脑拆装基础", "系统安装与维护", "网络故障排查", "硬件故障诊断"].map((title, i) => {
    const session: Session = {
      id: i + 1,
      title,
      trainingDate: dayKey(i === 3 ? -8 : 0),
      startTime: ["14:00", "16:00", "18:00", "14:00"][i]!,
      endTime: ["16:00", "17:30", "19:00", "17:00"][i]!,
      location: "综合楼 " + (302 + i),
      speaker: "技术部",
      description: "",
      durationHours: null,
      status: i === 3 ? "COMPLETED" : "PLANNED",
      revision: 1,
      roster: [],
    };
    const people = i === 3 ? members.slice(0, 10) : members.slice(11, 11 + [26, 12, 0][i]!);
    for (const person of people) addParticipant(session, person, defaultHours(session));
    return session;
  });
}
function seedDuties(members: Person[]) {
  const rows: Duty[] = [];
  for (const person of members.slice(0, 8)) {
    rows.push(
      createDuty(
        person.id,
        person,
        dayKey(),
        timeKey(Date.now() - Math.min(20 + person.id, Number(timeKey().slice(0, 2)) * 60) * 60000),
      ),
    );
  }
  for (let i = 0; i < 28; i++) {
    const row = createDuty(
      9 + i,
      members[i % 15]!,
      dayKey(-1 - Math.floor(i / 10)),
      "14:00",
      i % 2 ? "16:30" : "17:00",
    );
    if (i > 4) row.checkInStatus = row.checkOutStatus = "APPROVED";
    rows.push(row);
  }
  return rows;
}
export interface Entry {
  account?: string;
  before?: string;
  after?: string;
  id: number;
  time: string;
  actor: string;
  action: string;
  detail: string;
  area: string;
}
export interface DatabaseWorkspace {
  modules: string[];
  queueRevision?: string;
  queueCount?: number;
  weekdays?: number[];
  periods?: import("../../features/settings/dutyPeriods").DutyPeriod[];
  policy?: import("../../features/settings/attendancePolicy").AttendancePolicy;
  userId: number;
  members: Person[];
  recordPeople?: Pick<Person, "id" | "studentNo" | "name" | "role" | "grade" | "status">[];
  duties: Duty[];
  sessions: Session[];
  repairs?: ReturnType<typeof seedRepairs>;
  shifts?: ReturnType<typeof seedShifts>;
  logs?: Entry[];
  logCount?: number;
}
export function createWorkspace(role: () => Role, devices: PreviewDevices, navigate: (target: Destination) => void, database?: DatabaseWorkspace, server?: Client) {
  const readOnly = !!database;
  const members = database ? database.members : seedMembers();
  const data = reactive({
    ...operations(readOnly),
    selectedCourse: 0,
    openSecurityEvents: false,
    queueRevision: database?.queueRevision,
    queueCount: database?.queueCount,
    recordPeople: database?.recordPeople ?? [],
    members,
    now: Date.now(),
    repairs: database ? (database.repairs ?? []) : seedRepairs(),
    notices: database ? [] : seedNotices(),
    shifts: database ? (database.shifts ?? []) : seedShifts(),
    sessions: database ? database.sessions : seedSessions(members),
    duties: database ? database.duties : seedDuties(members),
    logCount: database?.logCount,
    logs: database?.logs ?? [] as Entry[],
    terms: [] as Term[],
    nextId: 100,
    notice: "",
  });
  const who = () => data.members.find((user) => user.id === (database?.userId ?? actors[role()]))!;
  let afterVerify: (() => void) | undefined;
  function write() {
    requireThat(!readOnly, "当前数据库仅供查看。");
    requireThat(!data.policy.enabled, data.policy.message);
  }
  function verify(action: string, next: () => void) {
    if (data.verifiedUntil > Date.now()) return next();
    data.verification = action;
    afterVerify = next;
  }
  function answer(ok: boolean) {
    const run = afterVerify;
    afterVerify = undefined;
    data.verification = "";
    if (ok) {
      data.verifiedUntil = Date.now() + data.rules.verifyMinutes * 60000;
      audit("账号安全", "重新验证", "预览身份验证");
      run?.();
    }
  }
  function manager() {
    requireThat(role() === "ADMIN" || role() === "PRESIDENT", "当前账号无权执行此操作。");
  }
  function admin() {
    requireThat(role() === "ADMIN", "此操作仅限管理员。");
  }
  let toast: ReturnType<typeof setTimeout>;
  function notify(text: string) {
    clearTimeout(toast);
    data.notice = text;
    toast = setTimeout(() => (data.notice = ""), 2500);
  }
  function audit(area: string, action: string, detail: string, actor = who().name, before = "", after = "") {
    if (readOnly) return;
    data.logs.unshift({
      id: data.nextId++,
      actor,
      account: actor === who().name ? who().studentNo : "",
      before,
      after,
      time: stamp(),
      area,
      action,
      detail,
    });
  }
  function saved(area: string, action: string, detail: string) {
    audit(area, action, detail);
    notify(action + "成功");
  }
  function syncSession(session: Session) {
    session.revision++;
    for (const device of devices.state.devices.filter((d) => d.trainingId === session.id)) {
      device.trainingTitle = session.title;
      device.revision++;
    }
  }
  let refreshId=0;
  async function refresh() {
    if(!server)return;
    const id=++refreshId;
    try{
      const latest=await server<DatabaseWorkspace>("me/workspace");
      if(id!==refreshId)return;
      if(!latest.members.some(m=>m.id===database?.userId && m.role===role()))throw new Error();
      data.queueRevision=latest.queueRevision;
      data.queueCount=latest.queueCount;
      data.members=latest.members;
      data.recordPeople=latest.recordPeople??[];
      data.duties=latest.duties;
      data.sessions=latest.sessions;
      data.shifts=latest.shifts??[];
      data.repairs=latest.repairs??[];
      data.logCount=latest.logCount;
      data.logs=latest.logs??[];
    }catch{
      if(id===refreshId)notify("重新读取数据失败，请刷新页面核对，勿重复提交。");
    }
  }
  const protect = { beforeDelete: () => {} };
  return {
    readOnly,
    server,
    refresh,
    protect,
    verify,
    answer,
    write,
    role,
    data,
    who,
    devices,
    admin,
    manager,
    audit,
    notify,
    saved,
    navigate,
    syncSession,
  };
}
export type Workspace = ReturnType<typeof createWorkspace>;
export const workspaceKey: InjectionKey<Workspace> = Symbol("workspace");
export function useWorkspace() {
  return inject(workspaceKey)!;
}
