import type { Workspace } from "../preview/workspace";

import { between, contains } from "../ui/work";
import type { Cell } from "../ui/sheet";
import { defaultHours } from "./records";
import { reviewed, result, statuses } from "./duty";

import { repairStates } from "./affairs";
import { repairAgreementLabel } from "../../features/repairs/repairDisplay";
import { roleLabel } from "../../app/adminNavigation";
import { weekdays, slotKey } from "./shifts";

export const sources = {
  members: "成员名册",
  attendance: "值班记录",
  training: "培训记录",
  schedule: "固定排班",
  repairs: "维修事务",
  logs: "操作日志",
};
export type Source = keyof typeof sources;
const yes = (v: boolean) => (v ? "是" : "否");
export function table(w: Workspace, key: Source, from: string, to: string, search: string) {
  w.manager();
  const d = w.data,
    range = (date: string) => between(date.slice(0, 10), from, to);
  let rows: Cell[][];
  switch (key) {
    case "members":
      rows = d.members
        .filter((m) => w.role() === "ADMIN" || m.role !== "ADMIN")
        .map((m) => [
          m.studentNo,
          m.name,
          roleLabel(m.role),
          m.status === "ACTIVE" ? "启用" : "停用",
          m.phone,
          m.major,
          m.grade,
          m.qq,
          w.role() === "ADMIN" ? w.data.history.find((h) => h.userId === m.id && h.action === "登录")?.time : "",
          m.createdAt,
          m.id,
          m.disassemblyAssessment === "PASSED" ? "通过" : "未通过",
          m.osReinstallAssessment === "PASSED" ? "通过" : "未通过",
        ]);
      break;
    case "attendance":
      rows = d.duties
        .filter((r) => range(r.dutyDate))
        .map((r) => [
          r.dutyDate,
          r.studentNo,
          r.name,
          r.dutyDate + " " + r.checkInTime,
          r.checkOutTime ? (r.checkOutDate || r.dutyDate) + " " + r.checkOutTime : "",
          reviewed[r.checkInStatus],
          r.checkOutStatus === "NOT_SUBMITTED" ? "未签退" : reviewed[r.checkOutStatus],
          statuses[result(r).state],
          result(r).minutes,
          result(r).hours,
          yes(r.dutyDay),
          yes(r.withinDutyPeriod),
          r.source === "KIOSK" ? "签到台" : "后台补录",
          r.manualReason,
          r.userId,
          d.members.find((m) => m.id === r.userId)?.grade,
          result(r).state,
          result(r).hours,
        ]);
      break;

    case "training":
      rows = d.sessions
        .filter((s) => s.status !== "ARCHIVED" && range(s.trainingDate))
        .flatMap((s) =>
          (s.roster.length ? s.roster : [undefined]).map((p) => [
            s.trainingDate,
            s.title,
            s.startTime,
            s.endTime,
            s.location,
            s.speaker,
            p?.studentNo,
            p?.name,
            p?.durationHours,
            p?.remark,
            s.id,
            p?.userId,
            d.members.find((m) => m.id === p?.userId)?.grade,
            p?.signedAt,
            p?.signedAt ? "现场签退" : "后台补录",
            defaultHours(s),
          ]),
        );
      break;
    case "schedule":
      rows = d.shifts.flatMap((s) =>
        (s.people.length ? s.people : [undefined]).map((id, i) => {
          const m = d.members.find((m) => m.id === id);
          return [
            weekdays[s.weekday - 1]?.replace("周", "星期"),
            slotKey(s).replace("–", "-"),
            s.title,
            s.location,
            s.note,
            s.enabled ? "显示" : "隐藏",
            m?.studentNo,
            m?.name,
            id ? i + 1 : null,
            id,
            id ? (Date.parse("2000-01-01T" + s.endTime) - Date.parse("2000-01-01T" + s.startTime)) / 3600000 : null,
            s.id,
            m ? roleLabel(m.role) : "",
          ];
        }),
      );
      break;
    case "repairs":
      rows = d.repairs
        .filter((r) => !r.deletedAt && range(r.receivedAt))
        .map((r) => [
          r.caseNo,
          r.status === "REPAIRING" ? "进行中" : repairStates[r.status],
          repairAgreementLabel(r.agreementType),
          r.receivedAt,
          r.completedAt,
          r.ownerName,
          r.ownerPhone,
          r.deviceType,
          r.deviceBrand,
          r.deviceModel,
          r.accessories,
          r.faultDescription,
          r.serviceDescription,
          yes(r.dataBackupConfirmed),
          yes(r.riskAcknowledged),
          yes(r.privacyAcknowledged),
          r.handlerName,
          r.remark,
        ]);
      break;
    case "logs":
      w.admin();
      rows = d.logs
        .filter((r) => range(r.time))
        .map((r) => [r.time, r.account, r.actor, r.action, r.area, r.id, r.detail, r.before, r.after]);
      break;
  }
  return rows.filter((row) => contains(search, row.join(" ")));
}
// Date inputs are calendar dates. Use UTC throughout to avoid local midnight and DST shifts.
export function ledgerRange(mode: "weekly" | "monthly", input: string) {
  if (!input) return { from: "", to: "" };
  const first = new Date(mode === "monthly" ? input + "-01" : input);
  if (!Number.isFinite(first.getTime()) || first.toISOString().slice(0, input.length) !== input)
    return { from: "", to: "" };
  if (mode === "weekly") first.setUTCDate(first.getUTCDate() - ((first.getUTCDay() + 6) % 7));
  const last = new Date(first);
  if (mode === "weekly") last.setUTCDate(last.getUTCDate() + 6);
  else last.setUTCMonth(last.getUTCMonth() + 1, 0);
  return { from: first.toISOString().slice(0, 10), to: last.toISOString().slice(0, 10) };
}
