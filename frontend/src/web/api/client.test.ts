import { describe, it, expect, vi, afterEach } from "vitest";
import { sessionClient, StaleSession } from "./client";
import { operationsApi } from "./operations";
import { affairsApi } from "./affairs";
import { repairForm } from "../business/affairs";

afterEach(() => vi.unstubAllGlobals());
describe("4.0 请求边界", () => {
  it.each([200, 401])("换号后丢弃原请求的 %i，既不退出新账号也不重放写请求", async (status) => {
    let version = "a";
    const request = sessionClient(version, () => version);
    const fetcher = vi.fn(async () => {
      version = "b";
      return new Response("{}", { status });
    });
    vi.stubGlobal("fetch", fetcher);
    await expect(request("users", { method: "POST", body: {} })).rejects.toBeInstanceOf(StaleSession);
    await expect(request("users")).rejects.toBeInstanceOf(StaleSession);
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
  it("维修建单绑定请求标识，编辑绑定记录版本", async () => {
    const fetcher = vi.fn(async () => new Response("{}"));
    vi.stubGlobal("fetch", fetcher);
    const api = affairsApi(sessionClient("session", () => "session"));
    await api.save(repairForm(), 1, { requestId: "preview-123" });
    expect(fetcher).toHaveBeenCalledWith(
      "/api/repairs",
      expect.objectContaining({
        method: "POST",
        headers: expect.objectContaining({ "X-Session-Version": "session", "Idempotency-Key": "preview-123" }),
      }),
    );
    await api.save({ ...repairForm(), id: 3 }, 1, { revision: "v3" });
    expect(fetcher).toHaveBeenCalledWith(
      "/api/repairs/3",
      expect.objectContaining({ method: "PUT", headers: expect.objectContaining({ "X-Record-Version": "v3" }) }),
    );
  });
  it("维护保存完整策略及版本，重新验证异常不回显服务端内容", async () => {
    const fetcher = vi.fn(async () => new Response("不可回显", { status: 428 }));
    vi.stubGlobal("fetch", fetcher);
    const body = { revision: "r1", value: { enabled: false, message: "", backupHours: 12, logDays: 30, businessDays: 1095 } };
    const api = operationsApi(sessionClient("a", () => "a"));
    await expect(api.update(body)).rejects.toMatchObject({ status: 428, message: "请重新验证身份。" });
    expect(fetcher).toHaveBeenCalledWith(
      "/api/settings/maintenance",
      expect.objectContaining({ body: JSON.stringify(body) }),
    );
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
});
