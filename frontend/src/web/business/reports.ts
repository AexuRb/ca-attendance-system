import type { Cell } from "../ui/sheet";
import { academicRanges, type AcademicRanges, type Term } from "../settings/settings";
import { dayKey, requireThat } from "../ui/work";
import { sources, ledgerRange } from "./exports";

export const sourceNames = { ...sources, stats: "综合统计" };
export type Origin = keyof typeof sourceNames;
export const groups = {
  role: "按身份汇总",
  month: "按月份汇总",
  weekday: "按星期汇总",
  status: "按状态汇总",
  handlerName: "按负责人汇总",
  actionType: "按操作类型汇总",
  operatorName: "按操作人汇总",
  detail: "原始明细",
  person: "按成员汇总",
  session: "按场次汇总",
  grade: "按年级汇总",
  date: "按日期汇总",
  week: "整周排班表",
};
export type Group = keyof typeof groups;
export type Ledger = "weekly" | "monthly" | "semester";
export type Field = {
  id: string;
  label: string;
  selected: boolean;
  type: "text" | "number" | "date";
  additive: boolean;
};
export type Layout = { source: Origin; group: Group; fields: Field[] };
export type Rule = { field: string; op: string; values: string[] };
export type Config = {
  source: Origin;
  group: Group;
  range: string;
  from: string;
  to: string;
  conditions: Rule[];
  any: boolean;
  fields: string[];
  aliases: Record<string, string>;
  sorts: { field: string; desc: boolean }[];
  filename: string;
  keyword: string;
  title: boolean;
  timestamp: boolean;
  totals: boolean;
  output?: {
    kind: string;
    multi: boolean;
    split: boolean;
    numbered: boolean;
    period: boolean;
    freeze: boolean;
    autoWidth: boolean;
    orientation: string;
    heading: string;
    category: Origin;
  };
};
export type Sheet = {
  name: string;
  note: string;
  bands: string[];
  headers: string[];
  rows: Cell[][];
  totals: Cell[];
  totalRows: number;
};
export type Report = {
  sheets?: Sheet[];
  headers: string[];
  rows: Cell[][];
  totals: Cell[];
  totalRows: number;
  revision: string;
};
export type Options = {
  grades?: string[];
  layouts: Layout[];
  terms: Term[];
  sessions: { id: number; title: string; trainingDate: string; status: string }[];
};
export type Preset = {
  name: string;
  config: Config;
  ledger?: Ledger | null;
  id?: string;
  shared?: boolean;
  custom?: boolean;
};
export type Library = { revision: string; value: { items: Preset[] } };
export type Change = Omit<Preset, "shared"> & { revision: string; remove: boolean };
export type LedgerResult = {
  columns: { label: string }[];
  rows: { studentNo: string; name: string; values: Cell[] }[];
  revision: string;
  totalRows: number;
};
export const ranges: Record<string, string> = {
  ALL: "全部日期",
  WEEK: "本周",
  MONTH: "本月",
  CURRENT_TERM: "本学期",
  PREVIOUS_TERM: "上学期",
  SCHOOL_YEAR: "本学年",
  CUSTOM: "自定义日期",
};
export function reportPeriods(terms: Term[], today = dayKey()): Partial<Record<string, AcademicRanges["currentTerm"]>> {
  const { currentTerm, previousTerm, schoolYear } = academicRanges(terms, today);
  return { CURRENT_TERM: currentTerm, PREVIOUS_TERM: previousTerm, SCHOOL_YEAR: schoolYear };
}
export function dates(c: Config, terms: Term[]) {
  const today = dayKey();
  if (c.range === "WEEK") return ledgerRange("weekly", today);
  if (c.range === "MONTH") return ledgerRange("monthly", today.slice(0, 7));
  if (c.range === "ALL") return { from: "", to: "" };
  if (c.range === "CUSTOM") return { from: c.from, to: c.to };
  const period = reportPeriods(terms, today)[c.range];
  requireThat(period, "未配置对应学期，请选择其他日期范围。");
  return period;
}
export function layout(options: Options, source: Origin, group: Group) {
  const result = options.layouts.find((l) => l.source === source && l.group === group);
  requireThat(result, "当前账号没有此报表的访问权限。");
  return result.fields;
}
export function initial(
  options: Options,
  source: Origin,
  group: Group = "detail",
  filename = sourceNames[source],
): Config {
  return {
    source,
    group,
    filename,
    range: "ALL",
    from: "",
    to: "",
    conditions: [],
    any: false,
    aliases: {},
    sorts: [],
    keyword: "",
    fields: layout(options, source, group)
      .filter((f) => f.selected)
      .map((f) => f.id),
    output: {
      kind: "custom",
      category: source,
      heading: "",
      multi: false,
      split: false,
      numbered: true,
      period: true,
      freeze: true,
      autoWidth: true,
      orientation: "auto",
    },
    title: true,
    timestamp: false,
    totals: false,
  };
}
export const categories = {
  attendance: "值班管理",
  training: "培训管理",
  members: "成员管理",
  stats: "综合统计",
  schedule: "排班管理",
  repairs: "维修管理",
  logs: "系统管理",
} as const;
export function builtins(o: Options) {
  const items: Preset[] = [];
  function add(kind: string, name: string, source: Origin, fields?: string, range = "ALL") {
    const config = initial(o, source, "detail", name);
    if (fields) config.fields = fields.split(" ");
    config.range = range;
    const output = config.output!;
    output.kind = kind;
    output.heading = "计算机协会 · " + name;
    output.numbered = ["lesson", "skills", "roster", "personal", "repairs", "logs", "detail"].includes(kind);
    if (["hours", "trainingHours", "roster", "skills", "overview", "lesson"].includes(kind))
      config.sorts = [{ field: "studentNo", desc: false }];
    if (["skills", "roster", "overview"].includes(kind))
      config.conditions.push({ field: "status", op: "eq", values: ["启用"] });
    if (["overview", "skills"].includes(kind)) config.conditions.push({ field: "role", op: "in", values: ["成员"] });
    items.push({ name, config });
    return config;
  }
  add("weekly", "周台账", "attendance", undefined, "WEEK");
  add("monthly", "月台账", "attendance", undefined, "MONTH");
  add("semester", "学期台账", "attendance", undefined, "CURRENT_TERM");
  add(
    "detail",
    "值班明细表",
    "attendance",
    "dutyDate studentNo name grade checkInTime checkOutTime checkInStatus checkOutStatus effectiveStatus durationMinutes validHours source reason",
  );
  add("hours", "值班时长统计", "attendance");
  add("lesson", "单场培训名单", "training").conditions = [
    { field: "sessionId", op: "eq", values: [String(o.sessions[0]?.id ?? "")] },
  ];
  add("trainingBook", "学期培训台账", "training", undefined, "CURRENT_TERM");
  add("trainingHours", "培训时长统计", "training");
  add("roster", "成员名册", "members", "studentNo name grade major phone qq role status createdAt");
  add("skills", "技能考核表", "members", "studentNo name grade major disassembly reinstall assessment");
  add(
    "overview",
    "成员综合统计表",
    "stats",
    "studentNo name grade disassembly reinstall attendanceDays attendanceCount attendanceHours trainingCount trainingHours",
    "CURRENT_TERM",
  );
  add("week", "整周排班表", "schedule");
  add("personal", "个人排班统计", "schedule");
  add(
    "repairs",
    "维修记录表",
    "repairs",
    "caseNo agreementType receivedAt completedAt ownerName ownerPhone deviceType deviceBrand deviceModel faultDescription serviceDescription status handlerName remark",
  );
  if (o.layouts.some((l) => l.source === "logs")) add("logs", "操作日志", "logs");
  return items;
}
export const copy = <T>(v: T): T => JSON.parse(JSON.stringify(v));
