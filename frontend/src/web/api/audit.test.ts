import { afterEach, expect, it, vi } from "vitest";
import { auditApi, sessionDuration, type AuditRow } from "./audit";
import { sessionClient } from "./client";

afterEach(() => vi.unstubAllGlobals());

it("个人登录历史与管理日志走各自的分页接口，导出绑定筛选和快照", async () => {
  const fetcher = vi.fn(async (_path: string, _init: RequestInit) => Response.json({}));
  vi.stubGlobal("fetch", fetcher);
  const api = auditApi(sessionClient("session", () => "session"));
  await api.page(true, { page: 2 });
  await api.page(false, { tab: "LOGIN", result: "FAILURE", page: 3 });
  await api.download({ tab: "LOGIN", result: "FAILURE", snapshot: 250, expected: 63 });
  expect(fetcher.mock.calls.map(([path, init]) => [init.method, path])).toEqual([
    ["GET", "/api/auth/login-history?page=2"],
    ["GET", "/api/logs/page?tab=LOGIN&result=FAILURE&page=3"],
    ["POST", "/api/logs/export-filtered?tab=LOGIN&result=FAILURE&snapshot=250&expected=63"],
  ]);
});

it("会话时长按上海时间跨日计算，历史缺失结束时间不推算", () => {
  const ended = "2026-12-28 00:30:00";
  const row = { time: "2026-12-27 23:15:00", state: "已退出", ended } as AuditRow;
  expect(sessionDuration(row, 0)).toBe("1 小时 15 分钟");
  expect(sessionDuration({ ...row, ended: null }, Date.now())).toBe("");
  expect(sessionDuration({ ...row, state: "在线", ended: null }, Date.parse("2026-12-27T15:15:45Z"))).toBe("45 秒");
});
