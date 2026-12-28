import {
  Clock3, House, Info, Palette, ShieldCheck, UserRound,
  ChartColumn, CalendarDays, ClipboardCheck, ClipboardList, DatabaseBackup,
  FileSpreadsheet, GraduationCap, History, LayoutDashboard, Megaphone, MonitorCheck,
  MonitorSmartphone, Settings2, SquarePen, UsersRound, Wrench,
} from "@lucide/vue";

// Keys match GET /api/me/modules. Never infer a grant from the account label.
const sections = [
  { key: "today", label: "今日", items: [
    { key: "OVERVIEW", label: "今日概览", icon: LayoutDashboard },
    { key: "REVIEWS", label: "签到审核", icon: ClipboardCheck },
    { key: "ANNOUNCEMENTS", label: "公告管理", icon: Megaphone },
  ] },
  { key: "duty", label: "值班", items: [
    { key: "KIOSKS", label: "签到台管理", icon: MonitorCheck },
    { key: "ATTENDANCE", label: "值班记录", icon: ClipboardList },
    { key: "STATISTICS", label: "数据统计", icon: ChartColumn },
    { key: "SCHEDULES", label: "排班管理", icon: CalendarDays },
  ] },
  { key: "people", label: "人员", items: [
    { key: "MEMBERS", label: "成员名册", icon: UsersRound },
    { key: "SKILLS", label: "技能考核", icon: SquarePen },
  ] },
  { key: "affairs", label: "事务", items: [
    { key: "REPAIRS", label: "维修事务", icon: Wrench },
    { key: "TRAINING", label: "培训记录", icon: GraduationCap },
  ] },
  { key: "settings", label: "设置", items: [
    { key: "SETTINGS", label: "系统设置", icon: Settings2 },
    { key: "DEVICES", label: "设备管理", icon: MonitorSmartphone },
    { key: "DATA", label: "数据中心", icon: FileSpreadsheet },
    { key: "BACKUP", label: "备份与恢复", icon: DatabaseBackup },
    { key: "LOGS", label: "操作日志", icon: History },
    { key:"MAINTENANCE",label:"系统维护",icon:ShieldCheck },
  ] },
] as const;

export type WebModule = typeof sections[number]["items"][number]["key"];
const home = { key: "PROFILE", label: "个人首页", icon: House } as const;
const duty = { key: "MY_DUTY", label: "我的值班", icon: Clock3 } as const;
const training = { key: "MY_TRAINING", label: "我的培训", icon: GraduationCap } as const;
const details = { key: "MY_DETAILS", label: "个人资料", icon: UserRound } as const;
const appearance = { key: "PREFERENCES", label: "个性化设置", icon: Palette } as const;
const security = { key: "SECURITY", label: "账号安全", icon: ShieldCheck } as const;
const notices = { key: "NOTICES", label: "协会公告", icon: Megaphone } as const;
const about = { key: "ABOUT", label: "关于系统", icon: Info } as const;
const account = { key: "ACCOUNT", label: "我的", icon: UserRound } as const;
export const accountLinks = [details, appearance, security, about];

export const personalSections = [
  { key: "home", label: "首页", items: [home] },
  { key: "records", label: "我的记录", items: [duty, training] },
  { key: "association", label: "协会信息", items: [notices] },
  { key: "account", label: "个人管理", items: [details, appearance, security] },
  { key: "system", label: "系统", items: [about] },
];

export const personalTabs = [
  { ...home, label: "首页" }, { ...duty, label: "值班" }, { ...training, label: "培训" },
  { ...notices, label: "公告" }, account,
];
export const personalLinks = [home, duty, training, notices, ...accountLinks, account];

type PersonalDestination = typeof personalLinks[number]["key"];
export type Destination = WebModule | PersonalDestination;

export function isPersonal(target?: Destination): target is PersonalDestination {
  return personalLinks.some(link => link.key === target);
}

export function navigationForModules(modules: readonly string[]) {
  return sections.map(({ key, label, items }) => ({
    key, label, items: items.filter(item => modules.includes(item.key)),
  })).filter(group => group.items.length);
}
