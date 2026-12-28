import { describe, it, expect, vi, afterEach } from "vitest";
import { previewDevices } from "../preview/devicesPreview";
import { previewKiosks } from "../preview/kiosksPreview";
import { createWorkspace } from "../preview/workspace";
import { result, review, changeDuty, pending, submittedTime } from "./duty";
import { checkShift } from "./shifts";
import { summary } from "./statistics";
import { createDuty } from "./records";
import { validateImport, template } from "./imports";
import { peopleCommands } from "./people";
import { ledgerRange, table } from "./exports";
import { bulletins, seedNotices } from "./affairs";
import type { Role } from "../../shared/types";

function fixture(actor: Role = "ADMIN") {
  vi.useFakeTimers();
  vi.setSystemTime(new Date("2026-12-25T17:00:00+08:00"));
  const role = () => actor;
  const devices = previewDevices(role);
  const w = createWorkspace(role, devices, () => {});
  const source = previewKiosks(role, devices, w);
  return { source, w, d: w.data, as: (r: Role) => (actor = r) };
}
afterEach(() => {
  vi.clearAllTimers();
  vi.useRealTimers();
});
describe("Web 规则的本机预览", () => {
  it("周台账按周一至周日跨年，月台账包含闰日", () => {
    expect(ledgerRange("weekly", "2027-01-03")).toEqual({ from: "2026-12-28", to: "2027-01-03" });
    expect(ledgerRange("weekly", "2027-01-04")).toEqual({ from: "2027-01-04", to: "2027-01-10" });
    expect(ledgerRange("monthly", "2024-02")).toEqual({ from: "2024-02-01", to: "2024-02-29" });
    expect(ledgerRange("monthly", "")).toEqual({ from: "", to: "" });
  });
  it("编辑单端时间只重设改动端点的秒数，不改变原始舍入边界", () => {
    const at = "2026-12-01 14:00:45";
    expect(submittedTime("2026-12-01T14:00", at)).toBe("2026-12-01T14:00:45");
    expect(submittedTime("2026-12-01T14:01", at)).toBe("2026-12-01T14:01");
    expect(submittedTime("2026-12-02T14:00", at)).toBe("2026-12-02T14:00");
    expect(submittedTime("2026-12-01T14:30", null)).toBe("2026-12-01T14:30");
  });
  it("不同签到段独立舍入，快照不随策略重算", () => {
    const { d, source, w } = fixture();
    const p = d.members[2]!;
    const r = createDuty(100, p, "2026-12-01", "14:00", "14:29");
    expect(result(r).hours).toBe(0);
    r.checkOutTime = "14:30";
    expect(result(r).hours).toBe(1);
    r.checkOutTime = "15:29";
    expect(result(r).hours).toBe(1);
    r.checkOutTime = "15:30";
    expect(result(r).hours).toBe(2);
    r.withinDutyPeriod = false;
    d.duties = [r];
    source.savePolicy({ requireDutyDay: false, requireDutyPeriod: true });
    expect(summary(w, "2026-12-01", "2026-12-01")[0]?.attendanceHours).toBe(2);
    r.requireDutyPeriod = true;
    expect(result(r).state).toBe("INVALID");
  });
  it("相邻时段可以补录，重叠或未来时间不写入", () => {
    const { source, d } = fixture();
    const request = {
      id: 0,
      revision: 0,
      userId: 9,
      from: "2026-12-25T13:00",
      to: "2026-12-25T14:00",
      reason: "漏签",
      recompute: false,
      input: "APPROVED",
      output: "APPROVED",
    } as const;
    changeDuty(source, request);
    const before = d.duties.length;
    expect(() => changeDuty(source, { ...request, from: "2026-12-25T13:50" })).toThrow(/重叠/);
    expect(() => changeDuty(source, { ...request, to: "2026-12-25T17:06" })).toThrow(/5 分钟/);
    expect(d.duties.length).toBe(before);
    changeDuty(source, { ...request, from: request.to, to: "2026-12-25T15:00" });
    expect(d.duties.length).toBe(before + 1);
  });
  it("部长队列不含本人或其他管理人员，批量冲突不改已选项", () => {
    const { w, d } = fixture("MINISTER");
    const [a, b, self] = d.duties;
    b!.checkInStatus = self!.checkInStatus = "PENDING";
    expect(pending(w, b!)).toBe(false);
    expect(pending(w, self!)).toBe(false);
    expect(() => review(w, [a!, b!], "ALL", false, "")).toThrow();
    expect(a!.checkInStatus).toBe("PENDING");
    expect(() => review(w, [a!], "checkInStatus", true, "")).toThrow();
  });
  it("会长不得导出或更改管理员档案，重导保留空值字段", () => {
    const { source, w, d } = fixture("PRESIDENT");
    const admin = d.members.find((m) => m.role === "ADMIN")!;
    expect(table(w, "members", "", "", "").some((r) => r[0] === admin.studentNo)).toBe(false);
    expect(() => peopleCommands(w).save({ ...admin, role: "MEMBER" })).toThrow();
    const p = d.members[0]!;
    validateImport(
      source,
      "members",
      [...template(source, "members"), [admin.studentNo, "不能修改"], [p.studentNo, "资料更新"]],
      0,
    ).apply();
    expect(admin.name).not.toBe("不能修改");
    expect(d.members[0]!.major).toBe(p.major);
  });
  it("培训有未建档行时整批不写入，留空时使用统一时长", () => {
    const { source, d } = fixture();
    const course = d.sessions[2]!;
    course.durationHours = 2.25;
    const rows = [...template(source, "training"), ["", "林悦"]];
    const invalid = validateImport(source, "training", [...rows, ["", "未建档"]], course.id);
    expect(invalid.errors[0]?.index).toBe(3);
    expect(() => invalid.apply()).toThrow();
    expect(course.roster.length).toBe(0);
    validateImport(source, "training", rows, course.id).apply();
    expect(course.roster[0]!.durationHours).toBe(2.25);
    expect(() =>
      validateImport(source, "training", [...template(source, "training"), ["", "李华"]], course.id).apply(),
    ).toThrow();
  });
  it("可先建空排班，同一时段的多组排班在导入时合并替换", () => {
    const { source, d } = fixture();
    const first = d.shifts[0]!;
    const extra = { ...first, id: d.nextId++, people: [], title: "加班" };
    checkShift(source, extra);
    d.shifts.unshift(extra);
    const member = d.members[1]!;
    const rows = [template(source, "schedule")[0]!, ["周一", "14:00-18:00", member.studentNo, member.name]];
    const stale = validateImport(source, "schedule", rows, 0);
    first.enabled = false;
    first.revision++;
    expect(() => stale.apply()).toThrow();
    expect(d.shifts).toHaveLength(6);
    validateImport(source, "schedule", rows, 0).apply();
    expect(d.shifts.filter(s => s.weekday === 1)).toEqual([
      expect.objectContaining({ id: first.id, enabled: true, people: [member.id] }),
    ]);
    expect(d.shifts).toHaveLength(5);
  });
  it("排班只替换所列组，校验后换号拒绝写入", () => {
    const { source, d, as } = fixture();
    const head = template(source, "schedule")[0]!;
    const p = d.members[1]!;
    const rows = [head, ["周一", "14:00-18:00", p.studentNo, p.name]];
    const result = validateImport(source, "schedule", rows, 0);
    as("MINISTER");
    expect(() => result.apply()).toThrow();
    as("ADMIN");
    validateImport(source, "schedule", rows, 0).apply();
    expect(d.shifts.find((s) => s.weekday === 1)?.people).toEqual([p.id]);
    expect(d.shifts.length).toBe(5);
  });
  it("公告只在发布区间可见，公开接口不显示内部通知", () => {
    const rows = seedNotices();
    const publicItem = rows[0]!;
    publicItem.endsAt = publicItem.startsAt + 100;
    expect(bulletins(rows, publicItem.startsAt - 1, true)).toHaveLength(0);
    expect(bulletins(rows, publicItem.startsAt, true)).toEqual([publicItem]);
    expect(bulletins(rows, publicItem.endsAt, true)).toHaveLength(0);
    publicItem.state = "WITHDRAWN";
    expect(bulletins(rows, publicItem.startsAt, false)).toEqual([rows[1]]);
  });
});
