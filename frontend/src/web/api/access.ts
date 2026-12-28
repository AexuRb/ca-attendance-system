import type { Role } from "../../shared/types";
import type { AppearanceId } from "../../appearance/appearanceTypes";
import type { MemberSummary } from "../../features/members/memberDirectory";
import type { WebModule } from "../navigation";
import type { AcademicRanges } from "../settings/settings";
import { ApiError, type Client, type Query } from "./client";

export interface Identity {
  id: number;
  role: Role;
  mustChangePassword: boolean;
  sessionVersion: string;
  expiresAt: string;
  minimumPasswordLength: number;
}
type Session = {
  id: string;
  userId: number;
  name: string;
  agent: string;
  started: string;
  expiresAt: string;
  current: boolean;
};
type Preferences = { theme: AppearanceId | null; animations: boolean | null; effectiveTheme: AppearanceId };
type News = { id: number; title: string; content: string; pinned: boolean; startsAt: number; endsAt: number | null };
type Home = {
  member: MemberSummary;
  from: string;
  to: string;
  dutyHours: number;
  trainingHours: number;
  totalHours: number;
  preferences: Preferences;
  announcements: News[];
};

// Not mounted by the standalone JAR. Only login/session use the account cookie before the session version is known.
export async function entry<T>(path: string, body?: unknown, cookie = false, signal?: AbortSignal): Promise<T> {
  if (location.protocol !== "https:") throw new ApiError(0);
  try {
    const response = await fetch("/api/" + path, {
      method: body ? "POST" : "GET",
      signal,
      credentials: cookie ? "same-origin" : "omit",
      headers: body ? { "Content-Type": "application/json" } : undefined,
      body: body ? JSON.stringify(body) : undefined,
      redirect: "error",
      cache: "no-store",
    });
    if (!response.ok) throw new ApiError(response.status);
    return await response.json();
  } catch (e) {
    if (e instanceof ApiError) throw e;
    throw new ApiError(0);
  }
}
export const publicApi = {
  login: (studentNo: string, password: string) => entry<Identity>("auth/login", { studentNo, password }, true),
  session: () => entry<Identity>("auth/session", undefined, true),
  brand: () => entry<{ systemName: string; associationName: string; logoPng: string | null }>("public/brand"),
  news: (page = 1) => entry<News[]>("public/announcements?page=" + page),
  maintenance: () => entry<{ enabled: boolean; message: string }>("public/maintenance"),
};
export function accountApi(send: Client) {
  return {
    ranges: () => send<AcademicRanges>("settings/date-ranges"),
    modules: () => send<WebModule[]>("me/modules"),
    me: () => send<MemberSummary>("auth/me"),
    logout: () => send<void>("auth/logout", { method: "POST" }),
    verify: (password: string) => send<void>("auth/verify", { method: "POST", body: { password } }),
    change: (oldPassword: string, newPassword: string) =>
      send<void>("auth/change-password", { method: "POST", body: { oldPassword, newPassword } }),
    history: (userId?: number) => send<Record<string, unknown>[]>("auth/history", { params: { userId } }),
    sessions: (all = false) => send<Session[]>("auth/sessions", { params: { all } }),
    revoke: (id: string) => send<void>("auth/sessions/" + encodeURIComponent(id), { method: "DELETE" }),
    home: (params: Query) => send<Home>("me/home", { params }),
    profile: ({ phone, major, qq }: Pick<MemberSummary, "phone" | "major" | "qq">) =>
      send<void>("me/profile", { method: "PUT", body: { phone, major, qq } }),
    prefs: () => send<Preferences>("me/preferences"),
    preferences: (body: Partial<Pick<Preferences, "theme" | "animations">>) =>
      send<Preferences>("me/preferences", { method: "PUT", body }),
    courses: (params: Query) => send<unknown[]>("trainings/me", { params }),
    skillSummary: () => send<Record<string, unknown>>("skill-assessments/overview"),
  };
}
