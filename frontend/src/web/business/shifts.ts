import type { Person } from "./records";
import { requireThat } from "../ui/work";
import type { PreviewKiosks } from "../preview/kiosksPreview";

export const weekdays = [..."一二三四五六日"].map((x) => "周" + x);
export interface Shift {
  id: number;
  weekday: number;
  startTime: string;
  endTime: string;
  enabled: boolean;
  title: string;
  location: string;
  note: string;
  people: number[];
  revision: number;
  webRevision?: string;
}
export function seedShifts(): Shift[] {
  return [
    [2, 3],
    [6, 16],
    [2, 19, 3],
    [14, 15],
    [3, 6, 16],
  ].map((people, i) => ({
    id: i + 1,
    weekday: i + 1,
    startTime: "14:00",
    endTime: "18:00",
    title: "日常值班",
    location: "",
    note: "",
    enabled: true,
    people,
    revision: 1,
  }));
}
type ScheduledPerson = Pick<Person, "id" | "name" | "role" | "status">;
export const candidate = (m: ScheduledPerson) => m.status === "ACTIVE" && m.role !== "MEMBER";
export const slotKey = (s: Pick<Shift, "startTime" | "endTime">) => s.startTime + "–" + s.endTime;
export function checkShift(source: PreviewKiosks, row: Shift) {
  const { state, workspace: w } = source;
  w.manager();
  requireThat(row.title.trim(),"排班标题不能为空。");
  requireThat(state.weekdays.includes(row.weekday), "该星期未开启，请先设置值班日。");
  requireThat(
    state.periods.some((p) => p.enabled && slotKey(p) === slotKey(row)),
    "请选择已启用的值班时段。",
  );
  requireThat(
    row.people.every((id) => [...w.data.members,...w.data.recordPeople].some((m) => m.id === id && candidate(m))),
    "请选择启用中的部长、会长或管理员。",
  );
}
export function names(people: number[], users: ScheduledPerson[]) {
  return people
    .map((id) => users.find((m) => m.id === id))
    .filter((m): m is ScheduledPerson => !!m && candidate(m))
    .map((m) => m.name);
}
export function weekSlots(shifts: Shift[], users: Person[]) {
  return weekdays.map((_, i) =>
    shifts
      .filter((s) => s.enabled && s.weekday === i + 1)
      .sort((a, b) => a.startTime.localeCompare(b.startTime))
      .map((s) => ({ id: s.id, start: s.startTime, end: s.endTime, names: names(s.people, users) }))
      .filter((s) => s.names.length),
  );
}
