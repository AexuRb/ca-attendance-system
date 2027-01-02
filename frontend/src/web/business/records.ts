import type { MemberSummary } from "../../features/members/memberDirectory";
import type { TrainingParticipant, TrainingSessionForm } from "../../features/training/trainingTypes";
import type { Role } from "../../shared/types";
import { dayKey, requireThat, roundHours, timeKey } from "../ui/work";

export interface Person extends MemberSummary {
  webRevision?: string;
  createdAt?: string;
  locked?: boolean;
  revision: number;
}
export type TrainingState = "PLANNED" | "COMPLETED" | "CANCELED" | "ARCHIVED";
export const trainingStatus: Record<TrainingState, string> = {
  PLANNED: "计划中",
  COMPLETED: "已完成",
  CANCELED: "已取消",
  ARCHIVED: "已归档",
};
export interface Session extends TrainingSessionForm {
  webRevision?: string;
  durationRevision?: number;
  id: number;
  status: TrainingState;
  revision: number;
  durationHours: number | null;
  roster: TrainingParticipant[];
}
export function eligible(session: Pick<Session, "status">) {
  return session.status === "PLANNED" || session.status === "COMPLETED";
}
export function defaultHours(session: Session) {
  if (session.durationHours !== null) return session.durationHours;
  const minutes = (text: string) => Number(text.slice(0, 2)) * 60 + Number(text.slice(3, 5));
  return session.startTime && session.endTime
    ? roundHours((minutes(session.endTime) - minutes(session.startTime)) / 60)
    : 0;
}
export function checkHours(hours: number) {
  requireThat(
    Number.isFinite(hours) && hours >= 0 && hours <= 999.99 && roundHours(hours) === hours,
    "请填写 0 至 999.99 小时，最多保留两位小数。",
  );
}
export function addParticipant(session: Session, member: Person, hours: number, remark = "") {
  requireThat(eligible(session), "此场次已停止登记。");
  requireThat(member.status === "ACTIVE", "请选用已建档且启用的成员。");
  checkHours(hours);
  requireThat(
    !session.roster.some((p) => p.userId === member.id || p.studentNo === member.studentNo),
    "本场培训已登记，请勿重复添加。",
  );
  session.roster.unshift({
    id: session.revision++,
    userId: member.id,
    sessionId: session.id,
    studentNo: member.studentNo,
    name: member.name,
    durationHours: hours,
    remark,
  });
}
export function normalizePerson(input: Person): Person {
  const user = { ...input, name: input.name.trim(), studentNo: input.studentNo.trim() };
  requireThat(/^\d{6,32}$/.test(user.studentNo), "学号应为 6 至 32 位数字。");
  requireThat(user.name && user.name.length <= 64, "请填写姓名，最多 64 字。");
  requireThat(!user.phone || /^1[3-9]\d{9}$/.test(user.phone), "请填写正确的 11 位手机号或留空。");
  requireThat(!user.qq || /^[1-9]\d{4,19}$/.test(user.qq), "QQ 应为 5 至 20 位数字，首位不能为零。");
  requireThat(!user.major || user.major.length <= 128, "学院名称过长。");
  if (user.grade) {
    const year = Number(user.grade.replace(/级$/, ""));
    const today = Number(dayKey().slice(0, 4));
    requireThat(
      /^\d{4}级?$/.test(user.grade) && year >= today - 30 && year <= today + 2,
      "请核对年级，使用四位入学年份。",
    );
    user.grade = year + "级";
  }
  if (user.role !== "MEMBER") user.disassemblyAssessment = user.osReinstallAssessment = "PASSED";
  return user;
}

export type Review = "AUTO_APPROVED" | "PENDING" | "APPROVED" | "REJECTED" | "NOT_SUBMITTED";
export interface Duty {
  webRevision?: string;
  exactIn?: string;
  exactOut?: string | null;
  storedState?: "VALID" | "INVALID" | "PENDING" | "INCOMPLETE";
  storedHours?: number;
  storedMinutes?: number;
  id: number;
  userId: number;
  name: string;
  studentNo: string;
  userRole: Role;
  checkOutDate?: string;
  dutyDate: string;
  checkInTime: string;
  checkOutTime: string;
  checkInStatus: Review;
  checkOutStatus: Review;
  checkInRejectReason: string;
  checkOutRejectReason: string;
  dutyDay: boolean;
  withinDutyPeriod: boolean;
  requireDutyDay: boolean;
  requireDutyPeriod: boolean;
  source: "KIOSK" | "MANUAL";
  manualReason: string;
  revision: number;
}
export function createDuty(id: number, p: Person, date = dayKey(), start = timeKey(), end = ""): Duty {
  const status = p.role === "MEMBER" ? "PENDING" : "AUTO_APPROVED";
  return {
    id,
    userId: p.id,
    name: p.name,
    studentNo: p.studentNo,
    userRole: p.role,
    dutyDate: date,
    checkInTime: start,
    checkOutTime: end,
    checkInStatus: status,
    checkOutStatus: end ? status : "NOT_SUBMITTED",
    checkInRejectReason: "",
    checkOutRejectReason: "",
    source: "KIOSK",
    manualReason: "",
    revision: 1,
    dutyDay: true,
    withinDutyPeriod: true,
    requireDutyDay: false,
    requireDutyPeriod: false,
  };
}
export function onSite(record: Duty) {
  return record.dutyDate === dayKey() && !record.checkOutTime && record.checkInStatus !== "REJECTED";
}
export function skillEligible(person: Person, duties: Duty[]) {
  return (
    person.status === "ACTIVE" &&
    person.role === "MEMBER" &&
    duties.some(
      (row) =>
        row.userId === person.id &&
        row.dutyDate === dayKey() &&
        row.source === "KIOSK" &&
        row.checkInStatus !== "REJECTED",
    )
  );
}
