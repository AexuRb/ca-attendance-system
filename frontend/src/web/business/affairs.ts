import type { RepairCaseForm } from "../../features/repairs/repairTypes";
import { repairAgreementFormType, repairDateTime } from "../../features/repairs/repairDisplay";
import { stamp } from "../ui/work";
import personal from "./repair/personal.html?raw";
import { blankIntake, intakeFields, type WebRepair, type Intake } from "./repair/intake";
import device from "../../../../backend/src/main/resources/repair-agreements/device.html?raw";

export interface Notice {
  id: number;
  title: string;
  content: string;
  startsAt: number;
  endsAt: number | null;
  publicVisible: boolean;
  pinned: boolean;
  revision: number;
  state: "DRAFT" | "PUBLISHED" | "WITHDRAWN";
}
export const noticeState = (n: Notice, now = Date.now()) =>
  n.state === "DRAFT"
    ? "草稿"
    : n.state === "WITHDRAWN"
      ? "已撤回"
      : n.startsAt > now
        ? "待发布"
        : n.endsAt !== null && n.endsAt <= now
          ? "已结束"
          : "发布中";
export function bulletins(list: Notice[], now: number, anonymous = false) {
  return list
    .filter((n) => noticeState(n, now) === "发布中" && (!anonymous || n.publicVisible))
    .sort((a, b) => +b.pinned - +a.pinned || b.startsAt - a.startsAt || b.id - a.id);
}
export function seedNotices(): Notice[] {
  const startsAt = Date.now() - 86400000;
  return [
    {
      id: 1,
      title: "本周值班与维修服务安排",
      content: "工作日 14:00 至 18:00 提供现场服务。送修前请先备份个人资料，随身携带电源适配器。",
      pinned: true,
      publicVisible: true,
      startsAt,
      endsAt: null,
      revision: 1,
      state: "PUBLISHED",
    },
    {
      id: 2,
      title: "培训登记提醒",
      content: "参加培训的成员请在离场前完成一次登记，在个人中心查看本次培训时长。",
      pinned: false,
      publicVisible: false,
      startsAt,
      endsAt: null,
      revision: 1,
      state: "PUBLISHED",
    },
  ];
}
export const repairStates = { REPAIRING: "维修中", COMPLETED: "已完成", CANCELED: "已取消" };
export function repairForm(r?: WebRepair): RepairCaseForm & { intake: Intake } {
  return {
    id: null,
    ownerName: "",
    ownerPhone: "",
    deviceType: "笔记本电脑",
    deviceBrand: "",
    deviceModel: "",
    accessories: "",
    faultDescription: "",
    serviceDescription: "",
    status: "REPAIRING",
    receivedAt: stamp().replace(" ", "T"),
    handlerName: "",
    remark: "",
    riskAcknowledged: false,
    dataBackupConfirmed: false,
    privacyAcknowledged: false,
    ...r,
    intake: { ...blankIntake(), ...r?.intake, purposes: [...(r?.intake?.purposes ?? [])] },
    agreementType: r ? repairAgreementFormType(r.agreementType) : "REPAIR",
    completedAt: r?.completedAt || "",
  };
}
export function seedRepairs(): WebRepair[] {
  return ["无法正常开机", "风扇噪声过大", "系统启动缓慢"].map((faultDescription, i) => ({
    ...repairForm(),
    id: i + 1,
    caseNo: "WX-00" + (i + 1),
    ownerName: ["陈同学", "田同学", "方同学"][i]!,
    handlerUserId: 3,
    handlerName: "许星河",
    faultDescription,
    status: i === 2 ? "COMPLETED" : "REPAIRING",
    receivedAt: stamp(Date.now() - 86400000).replace(" ", "T"),
    completedAt: i === 2 ? stamp().replace(" ", "T") : "",
  }));
}
export function agreement(r: WebRepair) {
  const html = repairAgreementFormType(r.agreementType) === "REPAIR" ? personal : device;
  const fields: Record<string, string | undefined> = {
    CASE_NO: r.caseNo,
    OWNER: r.ownerName,
    DEVICE: [r.deviceType, r.deviceBrand, r.deviceModel].filter(Boolean).join(" / "),
    PHONE: r.ownerPhone,
    PURCHASE: "　",
    ACCESSORIES: r.accessories,
    FAULT: r.faultDescription,
    HANDLER: r.handlerName,
    COMPLETED: r.completedAt ? repairDateTime(r.completedAt) : "",
    DATE: r.receivedAt.slice(0, 10).replace("-", " 年 ").replace("-", " 月 ") + " 日",
    TIME: r.receivedAt.slice(11, 16),
    ...(html === personal ? intakeFields(r) : {}),
  };
  return html.replace(/\{\{([A-Z_]+)\}\}/g, (_, key: string) =>
    (fields[key] ?? "________")
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;")
      .replaceAll("'", "&#39;"),
  );
}
