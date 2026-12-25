const TOKEN_KEY = "ca_attendance_token";
export type SessionEndReason = "expired" | "session-changed";
type UnauthorizedHandler = (reason: SessionEndReason) => void;
type TokenStorageMode = "LOCAL" | "REMOTE_ADMIN";

let unauthorizedHandler: UnauthorizedHandler | null = null;
let tokenStorageMode: TokenStorageMode = "REMOTE_ADMIN";
let sessionToken = "";

export class ApiError extends Error {
  status: number;
  network: boolean;

  constructor(message: string, status = 0, network = false) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.network = network;
  }
}

export function getToken() {
  return sessionToken;
}

export function configureTokenStorage(mode: TokenStorageMode) {
  tokenStorageMode = mode;
  inactiveTokenStorage().removeItem(TOKEN_KEY);
  sessionToken = activeTokenStorage().getItem(TOKEN_KEY) || "";
}

export function setToken(token: string) {
  if (token) {
    activeTokenStorage().setItem(TOKEN_KEY, token);
    inactiveTokenStorage().removeItem(TOKEN_KEY);
  } else if (sessionToken && activeTokenStorage().getItem(TOKEN_KEY) === sessionToken) {
    activeTokenStorage().removeItem(TOKEN_KEY);
  }
  sessionToken = token;
}

function activeTokenStorage(): Storage {
  return tokenStorageMode === "LOCAL" ? localStorage : sessionStorage;
}

function inactiveTokenStorage(): Storage {
  return tokenStorageMode === "LOCAL" ? sessionStorage : localStorage;
}

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null) {
  unauthorizedHandler = handler;
}

export function checkStoredSession() {
  if (!sessionToken || activeTokenStorage().getItem(TOKEN_KEY) === sessionToken) return true;
  sessionToken = "";
  unauthorizedHandler?.("session-changed");
  return false;
}

function requireCurrentSession(token: string) {
  if (!checkStoredSession() || token !== sessionToken) {
    throw new ApiError("登录状态已变更，请重新登录", 401);
  }
}

function isPublicRequest(path: string) {
  return path.startsWith("/api/public/") || path === "/api/access/context"
    || path.startsWith("/api/setup/") || path === "/api/auth/login";
}

export async function api<T = unknown>(
  path: string,
  options: RequestInit = {},
): Promise<T> {
  const isFormData =
    typeof FormData !== "undefined" && options.body instanceof FormData;
  const headers = new Headers(options.headers);
  if (options.body && !isFormData && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }
  const token = isPublicRequest(path) ? "" : getToken();
  if (token) requireCurrentSession(token);
  if (token) headers.set("Authorization", `Bearer ${token}`);

  let response: Response;
  try {
    response = await fetch(path, { ...options, headers });
  } catch (cause) {
    throw new ApiError(
      "本机服务暂时无法连接，已保留当前输入，请稍后重试",
      0,
      true,
    );
  }
  if (token) requireCurrentSession(token);
  if (!response.ok) {
    if (response.status === 401 && token) {
      setToken("");
      unauthorizedHandler?.("expired");
    }
    let message = `请求失败（${response.status}）`;
    try {
      const payload = await response.json();
      message = payload.message || message;
    } catch {
      // Keep the status-based message for non-JSON failures.
    }
    throw new ApiError(message, response.status);
  }
  if (response.status === 204) return null as T;
  const type = response.headers.get("content-type") || "";
  const payload = type.includes("application/json") ? await response.json() : await response.blob();
  if (token) requireCurrentSession(token);
  return payload as T;
}

export const get = <T = unknown>(path: string, options: RequestInit = {}) =>
  api<T>(path, options);
export const post = <T = unknown>(path: string, body?: unknown, options: Pick<RequestInit, "signal" | "headers"> = {}) =>
  api<T>(path, {
    ...options,
    method: "POST",
    body: body instanceof FormData ? body : JSON.stringify(body ?? {}),
  });
export const put = <T = unknown>(path: string, body?: unknown) =>
  api<T>(path, {
    method: "PUT",
    body: body instanceof FormData ? body : JSON.stringify(body ?? {}),
  });

export const patch = <T = unknown>(path: string, body: unknown) =>
  api<T>(path, { method: "PATCH", body: JSON.stringify(body) });
export const del = <T = unknown>(path: string, body?: unknown) =>
  api<T>(path, {
    method: "DELETE",
    body: body === undefined ? undefined : JSON.stringify(body),
  });

export function safeDownloadFilename(filename: string) {
  const cleaned = filename
    .replace(/[\u0000-\u001f<>:"/\\|?*]/g, "_")
    .replace(/\s+/g, "_")
    .replace(/_+/g, "_")
    .replace(/^[._]+|[._]+$/g, "");
  const fallback = cleaned || "download";
  const extensionIndex = fallback.lastIndexOf(".");
  const hasExtension =
    extensionIndex > 0 && fallback.length - extensionIndex <= 10;
  const extension = hasExtension ? fallback.slice(extensionIndex) : "";
  const stem = (
    hasExtension ? fallback.slice(0, extensionIndex) : fallback
  ).slice(0, 80);
  return `${stem || "download"}${extension}`;
}

export function downloadBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement("a");
  anchor.href = url;
  anchor.download = safeDownloadFilename(filename);
  anchor.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
