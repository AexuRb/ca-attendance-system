import type { DutyPeriod } from "../../features/settings/dutyPeriods";
import { dayKey } from "../ui/work";
import { eligible, type Session } from "./records";
import { weekdays } from "./shifts";

export interface DutyRules {
  weekdays: number[];
  periods: DutyPeriod[];
}

type Course = Pick<Session, "id" | "trainingDate" | "startTime" | "endTime" | "title" | "location" | "status">;
export interface AgendaEntry {
  date: string;
  start: string;
  end: string;
  course?: Course;
}

// Work on a sorted copy so the rule editor keeps its original order and individual slots.
export function dutyRanges(periods: DutyPeriod[]) {
  const ranges: { start: string; end: string }[] = [];
  const enabled = periods.filter((p) => p.enabled).sort((a, b) => a.startTime.localeCompare(b.startTime));
  for (const p of enabled) {
    const start = p.startTime.slice(0, 5);
    const end = p.endTime.slice(0, 5);
    const last = ranges.at(-1);
    if (last && start <= last.end) {
      if (end > last.end) last.end = end;
    } else ranges.push({ start, end });
  }
  return ranges;
}

export function buildWeek(today: string, rules: DutyRules, courses: Course[]) {
  const dateStamp = Date.parse(today);
  const mondayOffset = 1 - (new Date(dateStamp).getUTCDay() || 7);
  const ranges = dutyRanges(rules.periods);
  return weekdays.map((label, index) => {
    const date = dayKey(mondayOffset + index, dateStamp);
    const duty = rules.weekdays.includes(index + 1) ? ranges : [];
    const training = courses.filter((c) => c.trainingDate === date && eligible(c));
    const entries: AgendaEntry[] = [
      ...duty.map((range) => ({ ...range, date })),
      ...training.map((course) => ({
        date,
        course,
        start: course.startTime?.slice(0, 5) || "",
        end: course.endTime?.slice(0, 5) || "",
      })),
    ];
    entries.sort((a, b) => (a.start || "24:00").localeCompare(b.start || "24:00"));
    return { label, date, entries, hasDuty: !!duty.length, trainingCount: training.length };
  });
}

export type AgendaDay = ReturnType<typeof buildWeek>[number];

export function preferredDay(week: AgendaDay[], today: string) {
  return week.find((day) => day.date >= today && day.entries.length)?.date ?? today;
}

export function phase(item: AgendaEntry, today: string, time: string) {
  if (item.course?.status === "COMPLETED" || item.date < today) return "已结束";
  if (item.date > today) return "未开始";
  if (item.end && time >= item.end) return "已结束";
  if (!item.start) return "";
  if (time < item.start) return "未开始";
  return item.end ? "进行中" : "已开始";
}
