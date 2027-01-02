import type { Change, Config, Library, Options, Report, LedgerResult } from "../business/reports";
import type { Client, Query } from "./client";
import type { ImportKind } from "../business/imports";
import type { Statistic } from "../business/statistics";
type Summary = Omit<Statistic, "id" | "duties" | "training"> & { userId: number; dutyCount: number };
type Custom = { source: string; fields: string[]; filters: Record<string, string>; filename: string };
type Ledger = { period: "weekly" | "monthly" | "semester"; from: string; to: string; revision?: string };
const path = (kind: ImportKind, id?: number) =>
  kind === "members" ? "users" : kind === "training" ? "trainings/" + id + "/participants" : "schedules";
export function reportsApi(send: Client) {
  return {
    reportOptions: () => send<Options>("exports/reports/options"),
    library: (shared: boolean) => send<Library>("exports/reports/templates", { params: { shared } }),
    change: (shared: boolean, body: Change) =>
      send<Library>("exports/reports/templates", { method: "POST", params: { shared }, body }),
    report: (config: Config) => send<Report>("exports/reports/preview", { method: "POST", body: { config } }),
    file: (config: Config, revision?: string) =>
      send<Blob>("exports/reports/excel", { method: "POST", body: { config, revision }, blob: true }),
    stats: (params: Query) => send<Summary[]>("stats/summary", { params }),
    days: (params: Query) => send<Record<string, unknown>>("stats/weekly-detail", { params }),
    member: (userId: number, range: Query) =>
      send<Record<string, unknown>>("stats/member-detail", { params: { ...range, userId } }),
    dashboard: (date: string) => send<Record<string, unknown>>("stats/dashboard", { params: { date } }),
    standard: (params: Query) => send<Blob>("stats/export", { params, blob: true }),
    training: (params: Query, id?: number) =>
      send<Blob>(id ? "trainings/" + id + "/export" : "trainings/export", { params, blob: true }),
    template: (kind: ImportKind, id?: number) => send<Blob>(path(kind, id) + "/import-template", { blob: true }),
    upload: (kind: ImportKind, file: File, preview: boolean, id?: number, token?: string) => {
      const body = new FormData();
      body.append("file", file);
      if (token) body.append("previewToken", token);
      return send<{ token?: string; issues?: unknown[] } & Record<string, unknown>>(
        path(kind, id) + "/import" + (preview ? "/preview" : ""),
        { method: "POST", body },
      );
    },
    options: () =>
      send<{
        sources: {
          id: string;
          label: string;
          fields: { id: string; label: string; defaultSelected: boolean }[];
          filters: unknown[];
        }[];
      }>("exports/options"),
    preview: (body: Custom) =>
      send<{ totalRows: number; truncated: boolean; rows: Record<string, unknown>[] }>("exports/preview", {
        method: "POST",
        body,
      }),
    export: (body: Custom) => send<Blob>("exports/excel", { method: "POST", body, blob: true }),
    ledger: (body: Ledger) => send<LedgerResult>("exports/attendance/templates/preview", { method: "POST", body }),
    ledgerFile: (body: Required<Ledger>) =>
      send<Blob>("exports/attendance/templates/excel", { method: "POST", body, blob: true }),
  };
}
