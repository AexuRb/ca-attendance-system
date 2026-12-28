import type { Workspace } from "../preview/workspace";
import { result } from "./duty";
import { between, roundHours } from "../ui/work";
export function trainingRows(w: Workspace, userId?: number, from = "", to = "") {
  return w.data.sessions
    .filter((s) => s.status !== "ARCHIVED" && between(s.trainingDate, from, to))
    .flatMap((s) =>
      s.roster
        .filter((p) => userId === undefined || p.userId === userId)
        .map((p) => ({
          id: s.id,
          userId: p.userId,
          date: s.trainingDate,
          title: s.title,
          location: s.location,
          hours: p.durationHours,
          remark: p.remark,
        })),
    )
    .sort((a, b) => b.date.localeCompare(a.date));
}
export function summary(w: Workspace, from = "", to = "", userId?: number) {
  const lessons = trainingRows(w, userId, from, to).filter((r) => r.hours > 0);
  const records = w.data.duties.filter(
    (r) =>
      (userId === undefined || r.userId === userId) && between(r.dutyDate, from, to) && result(r).state === "VALID",
  );
  return [...w.data.members, ...w.data.recordPeople]
    .filter((m) => userId === undefined || m.id === userId)
    .map(({ id, name, studentNo, role, grade }) => {
      const duties = records
        .filter((r) => r.userId === id)
        .map((r) => ({ date: r.dutyDate, hours: result(r).hours, start: r.checkInTime, end: r.checkOutTime }));
      const training = lessons.filter((r) => r.userId === id);
      const attendanceHours = duties.reduce((a, b) => a + b.hours, 0);
      const trainingHours = roundHours(training.reduce((a, b) => a + b.hours, 0));
      return {
        id,
        name,
        role,
        grade,
        studentNo,
        duties,
        training,
        attendanceHours,
        trainingHours,
        attendanceCount: duties.length,
        trainingCount: training.length,
        totalHours: roundHours(attendanceHours + trainingHours),
      };
    })
    .filter((s) => s.attendanceCount || s.trainingCount)
    .sort(
      (a, b) =>
        b.totalHours - a.totalHours ||
        b.attendanceCount - a.attendanceCount ||
        a.studentNo.localeCompare(b.studentNo),
    );
}
export type Statistic = ReturnType<typeof summary>[number];
export function calendar(from: string, to: string) {
  const dates: string[] = [];
  for (let d = Date.parse(from); d <= Date.parse(to) && dates.length <= 3660; d += 86400000)
    dates.push(new Date(d).toISOString().slice(0, 10));
  return dates;
}
