import { acknowledgements } from "../../shared/config/acknowledgements";
import type { Role } from "../../shared/types";
import { checkPermission, type Settings, type SettingsSource, type Writable, type Term } from "../settings/settings";

// No real sessions, passwords, or database writes in the standalone JAR.
export function previewSettings(role: () => Role, calendar?: (terms: Term[]) => void,changed?:(key:Writable,state:Settings)=>void,write?:()=>void) {
  const state: Settings = {
    brand: { revision: "0", value: { systemName: "计算机协会值班管理系统", associationName: "计算机协会", logoPng: null } },
    calendar: { revision: "0", value: { terms: [] } },
    security: { revision: "0", value: { sessionHours: 12, maxSessions: 3, passwordLength: 8, maxFailures: 5, lockMinutes: 10, verifyMinutes: 5 } },
    appearance: { appearance: "CLASSIC", version: 1 },
    credits: { intro: acknowledgements.intro, contributors: [...acknowledgements.contributors], revision: "0" },
    about: {
      version: "4.0.0", developer: "计算机协会", changes: ["浏览器设备授权与值班、培训登记", "个人中心与协会公告"],
      help: "首次登录后修改密码。现场登记请使用指定设备，个人中心可查询本人记录。",
      feedback: "如有疑问，请联系协会管理员。",
    },
  };
  const source:SettingsSource={
    preview: true,
    async get(key) { checkPermission(role(), key); return structuredClone(state[key]); },
    async save<K extends Writable>(key: K, data: Settings[K]) {
      checkPermission(role(), key, true);write?.();
      state[key] = structuredClone(data);
      if (key === "calendar") calendar?.(structuredClone(state.calendar.value.terms));
      changed?.(key,state);
      return structuredClone(state[key]);
    },
    async verify() { throw new Error("预览不接受密码"); },
  };
  return {...source,publicInfo:()=>structuredClone({credits:state.credits,about:state.about,brand:state.brand.value}),restoreTerms:(terms:Term[])=>state.calendar.value.terms=terms};
}
