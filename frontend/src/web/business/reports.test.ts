import { describe, it, expect, vi, afterEach } from "vitest";
import { sessionClient } from "../api/client";
import { reportGateway } from "./reportGateway";
import { serverImport } from "./imports";
import { dates, initial, reportPeriods, type Options } from "./reports";

const options: Options = {
  layouts: [
    {
      source: "stats",
      group: "detail",
      fields: [{ id: "name", type: "text", selected: true, additive: false, label: "姓名" }],
    },
  ],
  sessions: [],
  terms: [
    { name: "秋季", year: 2026, from: "2026-09-01", to: "2027-01-31" },
    { name: "春季", year: 2026, from: "2027-02-15", to: "2027-06-30" },
  ],
};
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});
describe("数据中心正式请求", () => {
  it("只有未来学期时不启用相对日期，假期沿用上一段已开始的学期", () => {
    const terms = [...options.terms].reverse();
    expect(reportPeriods(terms, "2026-08-31")).toEqual({
      CURRENT_TERM: null, PREVIOUS_TERM: null, SCHOOL_YEAR: null,
    });
    const fall = { from: "2026-09-01", to: "2027-01-31" };
    expect(reportPeriods(terms, "2027-02-14")).toEqual({
      CURRENT_TERM: fall, PREVIOUS_TERM: null, SCHOOL_YEAR: { from: fall.from, to: "2027-06-30" },
    });
    expect(reportPeriods(terms, "2027-02-15").PREVIOUS_TERM).toEqual(fall);
  });
  it("重新打开相对日期时按当前学期和学年计算", () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-12-01T12:00:00Z"));
    const c = initial(options, "stats");
    c.range = "CURRENT_TERM";
    expect(dates(c, options.terms).from).toBe("2026-09-01");
    vi.setSystemTime(new Date("2027-03-01T00:00:00Z"));
    expect(dates(c, options.terms).from).toBe("2027-02-15");
    c.range = "SCHOOL_YEAR";
    expect(dates(c, options.terms)).toEqual({ from: "2026-09-01", to: "2027-06-30" });
  });
  it("直接下载台账也要先取得版本，已预览时使用原版本", async () => {
    const calls: { path: string; revision?: string }[] = [];
    vi.stubGlobal("fetch", async (path: string, init: RequestInit) => {
      calls.push({ path, revision: JSON.parse(String(init.body)).revision });
      return new Response(JSON.stringify({ revision: "now" }));
    });
    const g = reportGateway(
      undefined,
      sessionClient("v", () => "v"),
    );
    const c = { ...initial(options, "stats"), range: "WEEK" };
    await g.run(c, options, true, undefined, "weekly");
    await g.run(c, options, true, "old", "weekly");
    expect(calls.map((r) => [r.path.split("/").at(-1), r.revision])).toEqual([
      ["preview", undefined],
      ["excel", "now"],
      ["excel", "old"],
    ]);
  });
  it.each(["members", "schedule", "training"] as const)("%s 提交原文件并携带服务端的预览凭据", async (kind) => {
    const calls: { path: string; token: FormDataEntryValue | null }[] = [];
    vi.stubGlobal("fetch", async (path: string, init: RequestInit) => {
      calls.push({ path, token: (init.body as FormData).get("previewToken") });
      return new Response(
        JSON.stringify({
          valid: true,
          token: "checked",
          changes: [{ studentNo: "001", name: "示例", action: "新增", fields: [] }],
        }),
      );
    });
    const g = reportGateway(
      undefined,
      sessionClient("v", () => "v"),
    );
    const pending = await serverImport(g.api!, kind, new File(["sample"], "data.xlsx"), 13);
    await pending.apply();
    expect(calls[0]!.token).toBeNull();
    expect(calls[0]!.path).toBe(calls[1]!.path + "/preview");
    expect(calls[1]!.token).toBe("checked");
    if (kind === "training") expect(calls[1]!.path).toBe("/api/trainings/13/participants/import");
  });
});
