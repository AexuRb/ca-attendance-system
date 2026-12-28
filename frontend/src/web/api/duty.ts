import type { Client, Page, Query, Versioned } from "./client";
import type { AttendanceRecordItem } from "../../features/attendance/attendanceRecords";
import type { Shift } from "../business/shifts";
type Slot = Omit<Shift, "id" | "people" | "revision"> & { assignees: { studentNo: string; name: string }[] };
type Saved = Versioned<Slot & { id: number }>;
type Row = Versioned<AttendanceRecordItem>;
type Part = "CHECK_IN" | "CHECK_OUT";
type Manual = { checkInTime: string; checkOutTime: string | null; reason: string };
type Candidate = { studentNo: string; name: string; role: string };
type Queue = { items: Row[]; recordCount: number; itemCount: number; truncated: boolean; queueRevision: string };
export function dutyApi(send: Client) {
  const days = "settings/weekdays",
    periods = "settings/duty-periods",
    policy = "settings/attendance-policy";
  type Period = Pick<Shift, "startTime" | "endTime" | "enabled">;
  type Timing = { requireDutyDay: boolean; requireDutyPeriod: boolean };
  return {
    weekdays: () => send<{ weekday: number; enabled: boolean }[]>(days),
    saveWeekdays: (enabledWeekdays: number[]) => send<void>(days, { method: "PUT", body: { enabledWeekdays } }),
    periods: () => send<Period[]>(periods),
    savePeriods: (rows: Period[]) => send<Period[]>(periods, { method: "PUT", body: { periods: rows } }),
    timing: () => send<Timing>(policy),
    saveTiming: (body: Timing) => send<Timing>(policy, { method: "PUT", body }),
    overview: (date: string) => send<unknown[]>("schedules/week", { params: { date } }),
    week: () => send<Saved[]>("schedules"),
    staff: (keyword: string) => send<Candidate[]>("schedules/assignee-candidates", { params: { keyword } }),
    saveSlot: (body: Slot, s?: Pick<Saved, "id" | "revision">) =>
      send<Saved>(s ? "schedules/" + s.id : "schedules", { body, method: s ? "PUT" : "POST", revision: s?.revision }),
    archive: (s: Pick<Saved, "id" | "revision">) =>
      send<void>("schedules/" + s.id, { method: "DELETE", revision: s.revision }),
    records: (params: Query) => send<Page<Row>>("attendance/page", { params }),
    mine: (params: Query) => send<Row[]>("attendance/me", { params }),
    candidates: (keyword: string) => send<Candidate[]>("attendance/manual-candidates", { params: { keyword } }),
    create: (body: Manual & { studentNo: string }) => send<Row>("attendance/manual", { method: "POST", body }),
    edit: (
      r: Pick<Row, "id" | "revision">,
      body: Manual & { checkInStatus: string; checkOutStatus: string; recomputeSnapshot: boolean },
    ) => send<Row>("attendance/" + r.id + "/manual", { method: "PUT", body, revision: r.revision }),
    remove: (r: Pick<Row, "id" | "revision">, reason: string) =>
      send<void>("attendance/" + r.id, { method: "DELETE", params: { reason }, revision: r.revision }),
    pending: () => send<Queue>("attendance/reviews/pending"),
    review: (r: Pick<Row, "id" | "revision">, part: Part, action: "APPROVE" | "REJECT", reason: string) =>
      send<void>("attendance/" + r.id + "/review", {
        method: "POST",
        body: { action, part, reason },
        revision: r.revision,
      }),
    approve: (rows: Pick<Row, "id" | "revision">[], part: Part | "ALL", queueRevision?: string) =>
      send<{ matched: number; reviewed: number; skipped: number; errors: string[] }>("attendance/reviews/bulk", {
        method: "POST",
        body: {
          ids: queueRevision ? [] : rows.map((r) => r.id),
          scope: queueRevision ? "ALL_PENDING" : "SELECTED",
          part,
          revisions: Object.fromEntries(rows.map((r) => [r.id, r.revision])),
          queueRevision,
        },
      }),
  };
}
