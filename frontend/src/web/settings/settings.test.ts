import { afterEach, describe, expect, it, vi } from "vitest";
import { sortedTerms, webSettings } from "./settings";

describe("学期日期", () => {
  const fall = { name: "秋季", year: 2023, from: "2023-09-01", to: "2024-01-10" };
  const spring = { name: "春季", year: 2023, from: "2024-02-20", to: "2024-08-31" };

  it("按日期排序，保留 366 天的闰年学年", () => {
    expect(sortedTerms([spring, fall])).toEqual([fall, spring]);
    expect(() => sortedTerms([fall, { ...spring, to: "2024-09-01" }])).toThrow(/366/);
  });
  it("结束日也计入学期，拒绝交叠与学年倒序", () => {
    expect(() => sortedTerms([fall, { ...spring, from: fall.to }])).toThrow(/重叠/);
    expect(() => sortedTerms([{ ...fall, year: 2024, from: "2024-01-01" }, spring])).toThrow(/依次/);
  });
});

describe("Web 设置接口", () => {
  afterEach(() => vi.unstubAllGlobals());
  it("会长可保存学期，但不能读取安全策略或写入全局主题", async () => {
    const calendar = { revision: "current", value: { terms: [] } };
    const fetchMock = vi.fn().mockResolvedValue(Response.json(calendar));
    vi.stubGlobal("fetch", fetchMock);
    const source = webSettings("PRESIDENT", "current-session");
    await expect(source.get("security")).rejects.toMatchObject({ status: 403 });
    await expect(source.save("appearance", { appearance: "PINE", version: 1 })).rejects.toMatchObject({ status: 403 });
    await source.save("calendar", calendar);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledWith("/api/settings/calendar", expect.objectContaining({
      method: "PUT", credentials: "same-origin", body: JSON.stringify(calendar),
      headers: expect.objectContaining({ "X-Session-Version": "current-session" }),
    }));
  });
  it("遇到身份复核或版本冲突不自动重发写请求，不显示原始响应", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response("internal", { status: 428 }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response("internal", { status: 409 }));
    vi.stubGlobal("fetch", fetchMock);
    const source = webSettings("ADMIN", "current-session");
    const rules = { revision: "initial", value: {
      sessionHours: 8, maxSessions: 2, passwordLength: 9, maxFailures: 4, lockMinutes: 12, verifyMinutes: 5,
    } };
    await expect(source.save("security", rules)).rejects.toMatchObject({ status: 428 });
    await source.verify("test-only");
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchMock).toHaveBeenLastCalledWith("/api/auth/verify", expect.objectContaining({ method: "POST" }));
    await expect(source.save("security", rules)).rejects.toMatchObject({ status: 409, message: expect.not.stringContaining("internal") });
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });
});
