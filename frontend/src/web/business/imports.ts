import type { PreviewKiosks } from "../preview/kiosksPreview";
import { addParticipant, eligible, defaultHours, normalizePerson, type Person, type Session } from "./records";
import { candidate, slotKey, weekdays, type Shift } from "./shifts";
import { requireThat, message, roundHours, stamp } from "../ui/work";

export const types = { members: "成员", training: "培训名单", schedule: "排班" };
export type ImportKind = keyof typeof types;
const headers = {
  members: ["学号", "姓名", "手机号", "学院", "年级", "QQ"],
  training: ["学号", "姓名", "时长", "备注"],
  schedule: ["星期", "值班时段", "学号", "姓名"],
};
export function template(source: PreviewKiosks, kind: ImportKind) {
  const rows = [headers[kind]];
  if (kind === "schedule")
    for (const d of source.state.weekdays)
      for (const p of source.state.periods.filter((p) => p.enabled)) rows.push([weekdays[d - 1]!, slotKey(p), "", ""]);
  return rows;
}
// Stage every change independently. No live collection is touched before the full review succeeds.
export function validateImport(source: PreviewKiosks, kind: ImportKind, table: string[][], sessionId: number) {
  const w = source.workspace;
  w.manager();
  const { data } = w;
  const target = data.sessions.find((s) => s.id === sessionId && eligible(s));
  if (kind === "training") requireThat(target, "请选择可登记的培训。");
  const copy: Session | undefined = target && { ...target, roster: target.roster.map((r) => ({ ...r })) };
  const people: Person[] = [],
    slots = new Map<string, Shift>(),
    seen = new Set<string>();
  const results: { index: number; label: string; action: string; invalid?: boolean }[] = [];
  let next = data.nextId;
  requireThat(
    headers[kind].every((name, i) => name === table[0]?.[i]),
    "表头不匹配，请下载对应模板。",
  );
  const revision = () =>
    JSON.stringify([
      data.nextId,
      w.role(),
      source.state.weekdays,
      source.state.periods,
      data.members.map((m) => [m.id, m.revision, m.role, m.status]),
      kind === "training" ? data.sessions.find((s) => s.id === sessionId) : undefined,
      kind === "schedule" ? data.shifts.map((s) => [s.id, s.revision]) : undefined,
    ]);
  const snapshot = revision();
  table.forEach((cells, i) => {
    if (!i || !cells.some(Boolean)) return;
    const index = i + 1;
    const [a = "", b = "", c = "", d = "", e = "", f = ""] = cells;
    try {
      if (kind === "members") {
        requireThat(!seen.has(a), "文件内学号重复。");
        seen.add(a);
        const old = data.members.find((m) => m.studentNo === a);
        if (old?.role === "ADMIN" && w.role() !== "ADMIN") {
          results.push({ index, label: b, action: "跳过管理员" });
          return;
        }
        const person = normalizePerson({
          id: old?.id ?? next++,
          role: "MEMBER",
          status: "ACTIVE",
          disassemblyAssessment: "NOT_PASSED",
          osReinstallAssessment: "NOT_PASSED",
          mustChangePassword: true,
          createdAt: stamp(),
          ...old,
          studentNo: a,
          name: b,
          phone: c || old?.phone,
          major: d || old?.major,
          grade: e || old?.grade,
          qq: f || old?.qq,
          revision: (old?.revision ?? 0) + 1,
        });
        people.push(person);
        results.push({ index, label: a + " · " + b, action: old ? "更新资料" : "新增成员" });
      } else if (kind === "training" && copy) {
        requireThat(b, "请填写姓名。");
        const matches = data.members.filter((m) => (a ? m.studentNo === a : m.name === b));
        requireThat(matches.length === 1 && matches[0]!.status === "ACTIVE", "未找到唯一启用成员，重名请补充学号。");
        const m = matches[0]!;
        requireThat(!seen.has(m.studentNo), "同一成员不能重复。");
        seen.add(m.studentNo);
        const text = c.replace(/(小时|时|h)$/i, "").trim();
        requireThat(!c || (/^\d+(\.\d+)?$/.test(text) && Number(text) <= 999.99), "请填写 0 至 999.99 小时。");
        const hours = c ? roundHours(+text) : defaultHours(copy);
        const prev = copy.roster.findIndex((p) => p.userId === m.id || p.studentNo === m.studentNo);
        if (prev !== -1) copy.roster.splice(prev, 1);
        addParticipant(copy, m, hours, d);
        results.push({
          index,
          label: m.studentNo + " · " + m.name,
          action: (prev === -1 ? "新增 " : "更新 ") + hours + " 小时",
        });
      } else {
        if (!c && !d) return;
        const weekday = Number(a) || weekdays.indexOf(a.replace("星期", "周")) + 1;
        requireThat(source.state.weekdays.includes(weekday), "值班日未启用。");
        const p = source.state.periods.find(
          (p) => p.enabled && slotKey(p) === b.replace(/[-~至—]/, "–").replaceAll(" ", ""),
        );
        requireThat(p, "时段未启用。");
        const m = data.members.find((m) => m.studentNo === c);
        requireThat(m && candidate(m) && (!d || d === m.name), "请核对已启用的部长、会长或管理员学号与姓名。");
        const key = weekdays[weekday - 1] + " " + slotKey(p);
        const old = data.shifts
          .filter((s) => s.weekday === weekday && slotKey(s) === slotKey(p))
          .sort((a, b) => a.id - b.id)[0];
        const s = slots.get(key) ?? {
          id: old?.id ?? next++,
          weekday,
          startTime: p.startTime,
          endTime: p.endTime,
          title: old?.title ?? "日常值班",
          location: old?.location ?? "",
          note: old?.note ?? "",
          enabled: true,
          people: [] as number[],
          revision: (old?.revision ?? 0) + 1,
        };
        requireThat(!s.people.includes(m.id), "同组人员重复。");
        s.people.push(m.id);
        slots.set(key, s);
        results.push({ index, label: key + " · " + m.name, action: old ? "整组替换" : "新排班" });
      }
    } catch (e) {
      results.push({ index, label: [a, b].join(" "), action: message(e), invalid: true });
    }
  });
  requireThat(results.length, "未找到可导入的记录。");
  const errors = results.filter((r) => r.invalid);
  function apply() {
    w.write();
    w.manager();
    requireThat(!errors.length && revision() === snapshot, "数据已变化或存在错误，请重新校验。");
    if (kind === "members")
      data.members = [...people, ...data.members.filter((m) => !people.some((p) => p.id === m.id))];
    if (kind === "training" && copy && target) {
      target.roster = copy.roster;
      target.revision = copy.revision;
      w.syncSession(target);
    }
    if (kind === "schedule") {
      const changes = [...slots.values()];
      // The legacy importer retains the earliest slot and replaces the entire weekday/period group.
      const untouched = data.shifts.filter((s) => !slots.has(weekdays[s.weekday - 1] + " " + slotKey(s)));
      data.shifts = [...changes, ...untouched];
    }
    data.nextId = next;
    w.saved("数据中心", "导入" + types[kind], results.filter((r) => r.action !== "跳过管理员").length + " 行");
  }
  return { results, errors, apply };
}

type PreviewResponse = {
  token?: string;
  valid?: boolean;
  errors?: string[];
  warnings?: string[];
  changes?: { studentNo: string; name: string; action: string; fields: { field: string }[] }[];
  rows?: { row: number; studentNo: string; name: string; durationHours: number; existing: boolean }[];
  groups?: {
    weekdayName: string;
    startTime: string;
    endTime: string;
    existing: boolean;
    members: { name: string }[];
  }[];
  issues?: { row: number; field: string; message: string }[];
};
export async function serverImport(
  api: ReturnType<typeof import("../api/reports").reportsApi>,
  kind: ImportKind,
  file: File,
  id: number,
) {
  const r = (await api.upload(kind, file, true, id)) as PreviewResponse;
  const results: ReturnType<typeof validateImport>["results"] = [];
  for (const row of r.changes ?? [])
    results.push({
      index: results.length + 1,
      label: row.studentNo + " · " + row.name,
      action: row.action + " " + row.fields.map((f) => f.field).join("、"),
    });
  for (const row of r.rows ?? [])
    results.push({
      index: row.row,
      label: row.studentNo + " · " + row.name,
      action: (row.existing ? "更新 " : "新增 ") + row.durationHours + " 小时",
    });
  for (const row of r.groups ?? [])
    results.push({
      index: results.length + 1,
      label:
        row.weekdayName + " " + row.startTime + "–" + row.endTime + " · " + row.members.map((m) => m.name).join("、"),
      action: row.existing ? "整组替换" : "新排班",
    });
  for (const issue of r.issues ?? [])
    results.push({ index: issue.row, label: issue.field, action: issue.message, invalid: true });
  for (const error of r.errors ?? [])
    results.push({ index: results.length + 1, label: "校验未通过", action: error, invalid: true });
  for (const warning of r.warnings ?? [])
    results.push({ index: results.length + 1, label: warning, action: "跳过管理员" });
  const errors = results.filter((row) => row.invalid);
  if (!errors.length) requireThat(r.valid && r.token && results.length, "未找到可导入的数据。");
  return {
    results,
    errors,
    apply: async () => {
      requireThat(r.valid && r.token && !errors.length, "请重新校验。");
      await api.upload(kind, file, false, id, r.token);
    },
  };
}
