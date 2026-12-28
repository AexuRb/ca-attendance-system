import { describe, expect, it } from "vitest";
import { buildWeek, dutyRanges, phase, preferredDay } from "./weekAgenda";

const slot = (startTime: string, endTime: string, enabled = true) => ({ startTime, endTime, enabled });
const rules = { weekdays: [1, 5], periods: [slot("14:00", "18:00")] };

describe("本周安排", () => {
  it("合并连续时段，保留停用时段造成的间隔，不改动原始规则", () => {
    const periods = [slot("17:00", "18:00"), slot("15:00", "16:00"), slot("14:00", "15:00"), slot("16:00", "17:00", false)];
    const original = structuredClone(periods);
    expect(dutyRanges(periods)).toEqual([
      { start: "14:00", end: "16:00" },
      { start: "17:00", end: "18:00" },
    ]);
    expect(periods).toEqual(original);
    expect(dutyRanges([slot("14:00", "18:00", false)])).toEqual([]);
  });

  it("跨年周从周一算到周日，有安排优先当天，否则定位本周下个安排或回到当天", () => {
    const week = buildWeek("2027-01-03", rules, []);
    expect(week[0].date).toBe("2026-12-28");
    expect(week[6].date).toBe("2027-01-03");
    expect(preferredDay(week, "2026-12-28")).toBe("2026-12-28");
    expect(preferredDay(week, "2026-12-30")).toBe("2027-01-01");
    expect(preferredDay(week, "2027-01-03")).toBe("2027-01-03");
  });

  it("按开始时间混排培训和值班，不计入取消、归档或下周场次", () => {
    const date = "2026-12-28";
    const course = { id: 1, title: "", location: "", trainingDate: date, startTime: "06:43:00", endTime: "", status: "PLANNED" } as const;
    const week = buildWeek(date, rules, [
      { ...course, id: 2, status: "CANCELED" },
      { ...course, id: 3, status: "ARCHIVED" },
      { ...course, id: 4, trainingDate: "2027-01-04" },
      { ...course, id: 5, status: "COMPLETED", startTime: "19:00" },
      course,
    ]);
    const day = week[0];
    expect(day.trainingCount).toBe(2);
    expect(day.entries.map((item) => item.start)).toEqual(["06:43", "14:00", "19:00"]);
    expect(phase(day.entries[0], date, "06:43")).toBe("已开始");
    expect(phase(day.entries[2], date, "20:00")).toBe("已结束");
  });

  it("时段开始即进行中，到结束时间即结束", () => {
    const day = buildWeek("2026-12-28", rules, [])[0];
    const status = (time: string) => phase(day.entries[0], day.date, time);
    expect(status("13:59")).toBe("未开始");
    expect(status("14:00")).toBe("进行中");
    expect(status("18:00")).toBe("已结束");
  });
});
