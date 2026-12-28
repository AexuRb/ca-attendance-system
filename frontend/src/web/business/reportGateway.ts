import type { Client } from "../api/client";
import { reportsApi } from "../api/reports";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import { BusinessError, requireThat } from "../ui/work";
import { table, type Source } from "./exports";
import {
  copy,
  dates,
  type Layout,
  type Options,
  type Report,
  type Config,
  type Ledger,
  type LedgerResult,
  type Library,
  type Change,
} from "./reports";

const keys: Record<Source, string> = {
  members: "studentNo name role status phone major grade qq lastLoginAt createdAt memberId disassembly reinstall",
  attendance:
    "dutyDate studentNo name checkInTime checkOutTime checkInStatus checkOutStatus effectiveStatus durationMinutes validHours dutyDay withinDutyPeriod source reason memberId grade status hours",
  training:
    "trainingDate title startTime endTime location speaker studentNo name durationHours remark sessionId memberId grade signedAt registration standardHours",
  schedule: "weekday period title location note enabled studentNo name sortOrder memberId plannedHours slotId role",
  repairs:
    "caseNo status agreementType receivedAt completedAt ownerName ownerPhone deviceType deviceBrand deviceModel accessories faultDescription serviceDescription backupConfirmed riskAcknowledged privacyAcknowledged handlerName remark",
  logs: "createdAt operatorStudentNo operatorName actionType targetType targetId reason beforeData afterData",
};
const fixtureLibraries = new WeakMap<PreviewKiosks, Map<string, Library>>();
function ledgerTable(doc: LedgerResult): Report {
  return {
    headers: ["学号", "姓名", ...doc.columns.map((col) => col.label)],
    totalRows: doc.totalRows,
    totals: [],
    revision: doc.revision,
    rows: doc.rows.map((row) => [row.studentNo, row.name, ...row.values]),
  };
}
async function fixture<T>(path: string, body: object): Promise<T> {
  const result = await fetch("/__report/" + path, {
    method: "POST",
    credentials: "omit",
    redirect: "error",
    headers: { "Content-Type": "application/json", "X-Preview": "fixture" },
    body: JSON.stringify(body),
  });
  if (!result.ok) throw new BusinessError((await result.text()).slice(0, 100) || "报表服务不可用，请刷新后重试。");
  return path === "excel" ? (result.blob() as Promise<T>) : result.json();
}

// Only an authenticated session can select the Web API. Preview rows never enter a business request.
export function reportGateway(source?: PreviewKiosks, client?: Client) {
  requireThat(!!source !== !!client, "请指定唯一的数据来源。");
  const api = client && reportsApi(client);
  const w = source?.workspace;
  const admin = () => w?.role() === "ADMIN";
  const scope = (shared: boolean) => (shared ? "association" : String(w!.who().id));
  function localLibrary(shared: boolean): Library {
    w!.manager();
    return copy(fixtureLibraries.get(source!)?.get(scope(shared)) ?? { revision: "0", value: { items: [] } });
  }
  async function options(): Promise<Options> {
    if (api) return api.reportOptions();
    w!.manager();
    const layouts = await fixture<Layout[]>("options", { admin: admin() });
    return {
      layouts,
      grades: [
        ...new Set(
          w!.data.members
            .filter((m) => admin() || m.role !== "ADMIN")
            .map((m) => m.grade)
            .filter((g): g is string => !!g),
        ),
      ]
        .sort()
        .reverse(),
      terms: w!.data.terms,
      sessions: w!.data.sessions.filter((s) => s.status !== "ARCHIVED"),
    };
  }
  async function library(shared: boolean) {
    return api ? api.library(shared) : localLibrary(shared);
  }
  async function change(shared: boolean, change: Change) {
    if (api) return api.change(shared, change);
    w!.write();
    const current = localLibrary(shared);
    requireThat(current.revision === change.revision, "模板已变化，请刷新后重试。");
    const { name, config, id, ledger } = change;
    const items = current.value.items.filter((t) => t.id !== id);
    if (!change.remove) {
      requireThat(!items.some((t) => t.name === name), "已有同名模板。");
      requireThat(items.length < 100, "每个模板库最多 100 项。");
      items.push({ id: id ?? crypto.randomUUID(), name, config: copy(config), ledger });
    }
    const next = { revision: crypto.randomUUID(), value: { items } };
    const store = fixtureLibraries.get(source!) ?? new Map<string, Library>();
    store.set(scope(shared), copy(next));
    fixtureLibraries.set(source!, store);
    w!.audit("数据中心", change.remove ? "删除模板" : "保存模板", name);
    return next;
  }
  async function run(
    config: Config,
    o: Options,
    file: boolean,
    revision?: string,
    ledger?: Ledger | null,
  ): Promise<Report | Blob> {
    const { from, to } = dates(config, o.terms);
    if (config.range !== "ALL") requireThat(from && to && from <= to, "请检查起止日期。");
    if (api) {
      if (!ledger) return file ? api.file(config, revision) : api.report(config);
      const body = { period: ledger, from, to };
      if (!file) return ledgerTable(await api.ledger(body));
      return api.ledgerFile({ ...body, revision: revision ?? (await api.ledger(body)).revision });
    }
    w!.manager();
    const inputs: Source[] = config.source === "stats" ? ["members", "attendance", "training"] : [config.source];
    const data = Object.fromEntries(
      inputs.map((k) => {
        const ids = keys[k].split(" ");
        const rows = table(w!, k, from, to, "").map((row) => Object.fromEntries(ids.map((id, i) => [id, row[i]])));
        return [k, rows];
      }),
    );
    const body = {
      admin: admin(),
      data,
      periods: source!.state.periods.filter((p) => p.enabled).map((p) => p.startTime + "-" + p.endTime),
      weekdays: source!.state.weekdays,
      config: { ...config, from, to },
      ledger,
      revision,
    };
    if (file) return fixture<Blob>("excel", body);
    return ledger ? ledgerTable(await fixture<LedgerResult>("preview", body)) : fixture<Report>("preview", body);
  }
  return { options, library, change, run, api };
}
export type Gateway = ReturnType<typeof reportGateway>;
