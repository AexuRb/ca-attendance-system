import type { Client, Page, Query } from "./client";
type FileInfo = { filename: string; createdAt: string; size: number };
export type Maintenance = {
  revision: string;
  value: { enabled: boolean; message: string; backupHours: number; logDays: number; businessDays: number };
};
type Review = { fileHash: string; phoneCount: number; qqCount: number; issues: unknown[]; truncated: boolean };
type Metrics = {
  uptimeMillis: number;
  heapUsed: number;
  heapMax: number;
  diskAvailable: number;
  diskTotal: number;
  databaseBytes: number;
  walBytes: number;
  schemaVersion: number;
  backupCount: number;
  backupBytes: number;
  onlineUsers: number;
  gate: { queued: number; longestWaitMillis: number; timeouts: number };
  pool: { acquired: number; longestWaitMicros: number; timeouts: number };
  lastJob: string | null;
  jobFailed: boolean;
};
type Report = Record<string, unknown>;
export function operationsApi(send: Client) {
  const root = "maintenance/backups";
  function payload(file: File) {
    const body = new FormData();
    body.append("file", file);
    return body;
  }
  return {
    logs: (params: Query) => send<Page<Report>>("logs", { params }),
    exportLogs: (params: Query) => send<Blob>("logs/export", { params, blob: true }),
    exportSelected: (ids: number[]) => send<Blob>("logs/export", { method: "POST", body: ids, blob: true }),
    backups: () => send<FileInfo[]>(root),
    create: () => send<FileInfo>(root, { method: "POST" }),
    download: (name: string) => send<Blob>(root + "/" + encodeURIComponent(name), { blob: true }),
    remove: (name: string) => send<void>(root + "/" + encodeURIComponent(name), { method: "DELETE" }),
    inspect: (file: File) => send<Review>(root + "/restore/preview", { method: "POST", body: payload(file) }),
    restore: (file: File, review: Review, clear: boolean) => {
      const body = payload(file);
      body.append("reviewHash", review.fileHash);
      body.append("clearInvalidContacts", String(clear));
      return send<{ safetyBackup: FileInfo; restoredRows: Record<string, number>; totalRows: number }>(
        root + "/restore",
        { method: "POST", body },
      );
    },
    runtime: () => send<Metrics>("maintenance/runtime"),
    integrity: () => send<{ database: boolean; foreignKeys: boolean }>("maintenance/integrity"),
    summary: () => send<Report>("maintenance/summary"),
    policy: () => send<Maintenance>("settings/maintenance"),
    update: (body: Maintenance) => send<Maintenance>("settings/maintenance", { method: "PUT", body }),
    locks: () => send<{ userId: number; until: string }[]>("settings/security/locks"),
  };
}
