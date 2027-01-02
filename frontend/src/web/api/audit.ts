import names from "../../../../backend/src/main/resources/web-audit-labels.json";
import type { Role } from "../../shared/types";
import type { Client, Query } from "./client";
import { auditActionLabel, auditTargetLabel } from "../../features/audit/logDisplay";

export interface AuditRow {
  id: number;
  time: string;
  action: string;
  category: string;
  result: string;
  role: Role | null;
  actor: string | null;
  account: string | null;
  area: string;
  targetId: number | null;
  ip: string | null;
  device: string;
  detail: string | null;
  before: string | null;
  after: string | null;
  state: string;
  ended: string | null;
  endReason: string | null;
  current: boolean;
}
export type AuditPage = { items: AuditRow[]; total: number; page: number; actions: string[]; snapshot: number };
export function auditApi(client: Client) {
  return {
    page: (mine: boolean, params: Query) => client<AuditPage>(mine ? "auth/login-history" : "logs/page", { params }),
    download: (params: Query) => client<Blob>("logs/export-filtered", { params, method: "POST", blob: true }),
  };
}
const labels: Record<string, string> = names.actions;
const areas: Record<string, string> = names.areas;
export function settingName(key: string) {
  return Object.entries(names.settings).find(([pattern]) =>
    pattern.endsWith(".") ? key.startsWith(pattern) : key === pattern,
  )?.[1] ?? "系统设置";
}
export const actionName = (action: string) => labels[action] ?? auditActionLabel(action);
export const areaName = (area: string) => areas[area] ?? auditTargetLabel({ targetType: area });
export function sessionDuration(row: AuditRow, now: number) {
  if (!row.ended && row.state !== "在线") return "";
  const parse = (value: string) => Date.parse(value.replace(" ", "T") + "+08:00");
  const seconds = Math.floor(((row.ended ? parse(row.ended) : now) - parse(row.time)) / 1000);
  if (!Number.isFinite(seconds) || seconds < 0) return "";
  if (seconds < 60) return seconds + " 秒";
  return (seconds >= 3600 ? Math.floor(seconds / 3600) + " 小时 " : "") + Math.floor((seconds % 3600) / 60) + " 分钟";
}
