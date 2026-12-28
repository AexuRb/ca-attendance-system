import type { AppearanceResponse } from "../../appearance/appearanceTypes";
import type { CreditsSetting } from "../../shared/config/acknowledgements";
import type { Role } from "../../shared/types";

export interface Brand { systemName: string; associationName: string; logoPng: string | null }
export interface Term { name: string; year: number; from: string; to: string }
type Dates = Pick<Term, "from" | "to">;
export interface AcademicRanges {
  currentTerm: Dates | null;
  previousTerm: Dates | null;
  schoolYear: Dates | null;
}

// 与后端 AcademicCalendar.ranges 一致，假期沿用最近已开始的学期。
export function academicRanges(terms: Term[], today: string): AcademicRanges {
  const ordered = [...terms].sort((a, b) => a.from.localeCompare(b.from));
  const started = ordered.filter(term => term.from <= today);
  const current = started.at(-1);
  const year = ordered.filter(term => term.year === current?.year);
  const dates = (term?: Term) => term ? { from: term.from, to: term.to } : null;
  return {
    currentTerm: dates(current),
    previousTerm: dates(started.at(-2)),
    schoolYear: year.length ? { from: year[0]!.from, to: year.at(-1)!.to } : null,
  };
}
export interface Versioned<T> { value: T; revision: string }
export const limits = [
  ["passwordLength", "新密码最短长度", 8, 32, "位"],
  ["maxFailures", "连续失败上限", 3, 10, "次"],
  ["lockMinutes", "账号锁定时长", 1, 60, "分钟"],
  ["verifyMinutes", "敏感操作验证有效期", 1, 15, "分钟"],
  ["sessionHours", "登录有效期", 1, 12, "小时"],
  ["maxSessions", "同时登录设备上限", 1, 10, "台"],
] as const;
export type Rules = Record<typeof limits[number][0], number>;
export interface Settings {
  brand: Versioned<Brand>;
  calendar: Versioned<{ terms: Term[] }>;
  appearance: AppearanceResponse;
  security: Versioned<Rules>;
  about: { version: string; developer: string; changes: string[]; help: string; feedback: string };
  credits: CreditsSetting;
}
export type Writable = Exclude<keyof Settings, "about">;
export interface SettingsSource {
  preview: boolean;
  get<K extends keyof Settings>(key: K): Promise<Settings[K]>;
  save<K extends Writable>(key: K, data: Settings[K]): Promise<Settings[K]>;
  verify(password: string): Promise<void>;
}

export class SettingsError extends Error {
  constructor(message: string, readonly status = 0) { super(message); }
}

export function checkPermission(role: Role, key: keyof Settings, write = false) {
  if (role === "ADMIN" || (role === "PRESIDENT" && key !== "security" && (!write || key === "calendar"))) return;
  throw new SettingsError("当前账号无权执行此操作。", 403);
}

// The authenticated shell supplies the session version captured at login.
// A stale form must never be retried under a newly issued session.
export function webSettings(role: Role, sessionVersion: string): SettingsSource {
  async function request<T>(path: string, method: string, body?: unknown): Promise<T> {
    const response = await fetch(path, {
      credentials: "same-origin", cache: "no-store", method, redirect: "error",
      headers: { "X-Session-Version": sessionVersion, ...(body ? { "Content-Type": "application/json" } : {}) },
      body: body ? JSON.stringify(body) : undefined,
    });
    if (!response.ok) {
      const messages: Record<number, string> = {
        400: "请核对填写内容后重试。", 401: "请重新登录或核对身份验证信息。",
        403: "当前账号无权执行此操作。", 409: "设置已被更新，请保留输入并重新加载后核对。",
        428: "请验证当前密码。", 429: "操作过于频繁，请稍后再试。", 503: "系统维护中，请稍后再试。",
      };
      throw new SettingsError(messages[response.status] ?? "请求失败，请稍后重试。", response.status);
    }
    return method === "POST" ? undefined as T : response.json();
  }
  return {
    preview: false,
    async get<K extends keyof Settings>(key: K) {
      checkPermission(role, key);
      return request<Settings[K]>(key === "appearance" ? "/api/public/appearance" : "/api/settings/" + key, "GET");
    },
    async save<K extends Writable>(key: K, data: Settings[K]) {
      checkPermission(role, key, true);
      const payload = key === "appearance" ? { appearance: (data as AppearanceResponse).appearance } : data;
      return request<Settings[K]>("/api/settings/" + key, "PUT", payload);
    },
    verify: password => request<void>("/api/auth/verify", "POST", { password }),
  };
}

export function sortedTerms(list: Term[]): Term[] {
  if (list.length > 200) throw new SettingsError("最多可保存 200 个学期。");
  const terms = list.map(term => ({ ...term, name: term.name.trim() })).sort((a,b) => a.from.localeCompare(b.from));
  let first = "";
  for (const [i, term] of terms.entries()) {
    const previous = terms[i - 1];
    if (!term.name || term.name.length > 50 || !Number.isInteger(term.year) || term.year < 1900 || term.year > 9998
      || !term.from || !term.to || term.from > term.to || term.from < term.year + "-01-01"
      || term.to > (term.year + 1) + "-12-31") {
      throw new SettingsError("请填写学期名称，并将起止日期设在学年起始年和次年内。");
    }
    if (previous && term.from <= previous.to) throw new SettingsError("学期日期不能重叠，起止日期均计入学期。");
    if (previous && term.year < previous.year) throw new SettingsError("学年须依次排列，请核对学年起始年份。");
    if (previous?.year !== term.year) first = term.from;
    if (Date.parse(term.to) - Date.parse(first) >= 366 * 86400000) throw new SettingsError("同一学年的首尾日期跨度不能超过 366 天。");
  }
  return terms;
}
