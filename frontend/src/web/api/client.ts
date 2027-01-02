import { BusinessError } from "../ui/work";

export type Query = Record<string, string | number | boolean | undefined | null>;
export interface Options {
  method?: "GET" | "POST" | "PUT" | "DELETE" | "PATCH";
  params?: Query;
  body?: unknown;
  revision?: string;
  requestId?: string;
  blob?: boolean;
  signal?: AbortSignal;
}
export class ApiError extends BusinessError {
  constructor(readonly status: number) {
    const messages: Record<number, string> = {
      400: "请检查输入内容。",
      401: "登录已失效，请重新登录。",
      403: "当前账号无权执行此操作。",
      404: "未找到对应记录。",
      409: "数据已变更，请重新核对并提交。",
      428: "请重新验证身份。",
      429: "请求过于频繁，请稍后重试。",
      503: "服务暂时不可用，请稍后重试。",
    };
    super(messages[status] ?? "请求失败，请稍后重试。");
  }
}
// A late response belongs to the abandoned page. It must not trigger logout of the new account.
export class StaleSession extends Error {
  constructor() {
    super("账号已切换，请忽略原页面的请求。");
  }
}
export type Client = <T>(path: string, options?: Options) => Promise<T>;

// Construct one client per authenticated session. Never replay a request after a role/session change.
export function sessionClient(version: string, current: () => string | undefined): Client {
  return async function request<T>(path: string, options: Options = {}): Promise<T> {
    const valid = () => {
      if (!version) throw new ApiError(401);
      if (current() !== version) throw new StaleSession();
    };
    valid();
    const params = new URLSearchParams();
    for (const [key, value] of Object.entries(options.params ?? {})) {
      if (value !== null && value !== undefined && value !== "") params.set(key, String(value));
    }
    const headers: Record<string, string> = { "X-Session-Version": version };
    if (options.revision) headers["X-Record-Version"] = options.revision;
    if (options.requestId) headers["Idempotency-Key"] = options.requestId;
    let body: BodyInit | undefined;
    if (options.body instanceof FormData) body = options.body;
    else if (options.body !== undefined) {
      body = JSON.stringify(options.body);
      headers["Content-Type"] = "application/json";
    }
    try {
      const response = await fetch("/api/" + path + (params.size ? "?" + params : ""), {
        method: options.method ?? "GET",
        credentials: "same-origin",
        redirect: "error",
        cache: "no-store",
        headers,
        body,
        signal: options.signal,
      });
      valid();
      if (!response.ok) throw new ApiError(response.status);
      const payload = options.blob ? await response.blob() : await response.text();
      valid();
      return (typeof payload === "string" ? (payload ? JSON.parse(payload) : undefined) : payload) as T;
    } catch (error) {
      valid();
      if (error instanceof ApiError || options.signal?.aborted) throw error;
      throw new ApiError(0);
    }
  };
}
export type Versioned<T> = T & { revision: string };
export type Page<T> = { items: T[]; total: number; page: number; pageSize: number };
