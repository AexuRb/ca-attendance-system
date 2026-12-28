import { attendanceActionAccess } from "../../features/attendance/attendanceRecords";
import type { Workspace } from "../preview/workspace";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import { dayKey, localDate, requireThat } from "../ui/work";
import { createDuty, type Duty, type Review } from "./records";

export const statuses = { VALID: "有效", INVALID: "无效", INCOMPLETE: "未签退", PENDING: "待审核" };
export const reviewed = {
  PENDING: "待审核",
  APPROVED: "已通过",
  AUTO_APPROVED: "自动通过",
  REJECTED: "已驳回",
  NOT_SUBMITTED: "未提交",
};
export const parts = { checkInStatus: "签到", checkOutStatus: "签退" };
export type Part = keyof typeof parts;
export const keys = Object.keys(parts) as Part[];
export const start = (r: Duty) => r.dutyDate + "T" + r.checkInTime;
export const end = (r: Duty) => (r.checkOutTime ? (r.checkOutDate || r.dutyDate) + "T" + r.checkOutTime : "");
// 表单按分钟编辑，未改变的端点保留数据库精度，避免重新计时跨过半小时边界。
export function submittedTime(input: string, original?: string | null) {
  const exact = original?.replace(" ", "T");
  return exact && exact.slice(0, 16) === input ? exact : input;
}
export function result(r: Duty) {
  const invalid = keys.some((k) => r[k] === "REJECTED")
    ? "审核驳回"
    : r.requireDutyDay && !r.dutyDay
      ? "非值班日"
      : r.requireDutyPeriod && !r.withinDutyPeriod
        ? "不在值班时段"
        : "";
  if (r.storedState) {
    const state = r.storedState;
    return {
      state,
      minutes: r.storedMinutes ?? 0,
      hours: r.storedHours ?? 0,
      label: state === "INVALID" && invalid ? invalid : statuses[state],
    };
  }
  const diff = (localDate(end(r)) - localDate(start(r))) / 60000;
  const state: keyof typeof statuses = invalid
    ? "INVALID"
    : !r.checkOutTime || r.checkOutStatus === "NOT_SUBMITTED"
      ? "INCOMPLETE"
      : keys.some((k) => r[k] === "PENDING")
        ? "PENDING"
        : diff > 0
          ? "VALID"
          : "INVALID";
  const minutes = state === "VALID" ? diff : 0;
  return {
    state,
    minutes,
    hours: Math.round(minutes / 60),
    label: invalid || (state === "INVALID" ? "签退未晚于签到" : statuses[state]),
  };
}
export function permitted(w: Workspace, r: Duty, date = r.dutyDate) {
  return attendanceActionAccess(
    w.role(),
    w.data.members.find((m) => m.id === r.userId)?.role ?? r.userRole,
    date,
    new Date(dayKey() + "T12:00"),
  ).allowed;
}
export function pending(w: Workspace, r: Duty) {
  return (
    w.role() !== "MEMBER" &&
    (w.role() !== "MINISTER" ||
      (r.userId !== w.who().id && (w.data.members.find((m) => m.id === r.userId)?.role ?? r.userRole) === "MEMBER")) &&
    keys.some((k) => r[k] === "PENDING")
  );
}
export function review(w: Workspace, rows: Duty[], part: Part | "ALL", reject: boolean, reason: string) {
  w.write();
  requireThat(!reject || reason.trim(), "驳回时请填写原因。");
  const current = rows.map((row) => w.data.duties.find((r) => r.id === row.id && r.revision === row.revision));
  requireThat(
    current.length && current.every((r) => r && pending(w, r) && (part === "ALL" || r[part] === "PENDING")),
    "待审核记录已变化，请重新选择。",
  );
  for (const r of current as Duty[]) {
    for (const k of keys)
      if ((part === "ALL" || part === k) && r[k] === "PENDING") {
        r[k] = reject ? "REJECTED" : "APPROVED";
        r[k === "checkInStatus" ? "checkInRejectReason" : "checkOutRejectReason"] = reject ? reason.trim() : "";
      }
    r.revision++;
  }
  w.saved(
    "签到审核",
    reject ? "驳回" : "通过审核",
    (part === "ALL" ? "签到和签退" : parts[part]) + " · " + rows.map((r) => "#" + r.id).join("、") + " " + reason,
  );
}
export interface Change {
  id: number;
  revision: number;
  userId: number;
  from: string;
  to: string;
  reason: string;
  recompute: boolean;
  input: Review;
  output: Review;
}
export function changeDuty(source: PreviewKiosks, d: Change, remove = false) {
  const { workspace: w, state } = source;
  w.write();
  const { duties, members } = w.data;
  const old = duties.find((r) => r.id === d.id);
  if (!d.id) w.manager();
  else requireThat(old && old.revision === d.revision && permitted(w, old), "记录已变化或无权修改。");
  requireThat(d.reason.trim(), "请填写操作原因。");
  if (remove && old) {
    duties.splice(duties.indexOf(old), 1);
    w.saved("值班记录", "删除记录", old.name + " · " + d.reason);
    return;
  }
  const m = members.find((m) => m.id === (old?.userId ?? d.userId));
  requireThat(m && (old || m.status === "ACTIVE"), "请选择启用中的成员。");
  const a = localDate(d.from),
    b = d.to ? localDate(d.to) : Infinity;
  requireThat(Number.isFinite(a) && b > a, "签到时间必填，签退必须晚于签到。");
  requireThat((d.to ? b : a) <= Date.now() + 300000, "时间不能超过当前时间 5 分钟。");
  const row = createDuty(old?.id ?? w.data.nextId, m, d.from.slice(0, 10), d.from.slice(11, 16), d.to.slice(11, 16));
  row.checkOutDate = d.to.slice(0, 10);
  requireThat(
    permitted(w, row) && (!d.recompute || w.role() !== "MINISTER"),
    "部长只能修改本周普通成员和部长的记录，不可重新评估规则。",
  );
  requireThat(
    !duties.some(
      (r) =>
        r !== old &&
        r.userId === m.id &&
        localDate(start(r)) < b &&
        (end(r) ? localDate(end(r)) : Date.parse(r.dutyDate + "T00:00+08:00") + 86400000) > a &&
        (d.to || r.dutyDate === row.dutyDate),
    ),
    "与已有记录时间重叠，请调整后重试。",
  );
  row.revision = (old?.revision ?? 0) + 1;
  row.source = old?.source ?? "MANUAL";
  row.manualReason = d.reason.trim();
  const manual = !old || w.role() === "MINISTER";
  row.checkInStatus = manual ? "AUTO_APPROVED" : d.input;
  row.checkOutStatus = !d.to ? "NOT_SUBMITTED" : manual ? "AUTO_APPROVED" : d.output;
  if (old && !d.recompute) {
    const { dutyDay, withinDutyPeriod, requireDutyDay, requireDutyPeriod } = old;
    Object.assign(row, { dutyDay, withinDutyPeriod, requireDutyDay, requireDutyPeriod });
  } else {
    Object.assign(row, state.policy);
    row.dutyDay = state.weekdays.includes(new Date(row.dutyDate).getUTCDay() || 7);
    row.withinDutyPeriod = state.periods.some(
      (p) => p.enabled && p.startTime <= row.checkInTime && p.endTime > row.checkInTime,
    );
  }
  if (old) Object.assign(old, row);
  else {
    w.data.nextId++;
    duties.unshift(row);
  }
  w.saved("值班记录", old ? "修改记录" : "补录", m.name + " · " + d.reason);
}
