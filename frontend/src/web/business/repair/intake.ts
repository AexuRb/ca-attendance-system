import type { RepairCase } from "../../../features/repairs/repairTypes";

export const purposes = ["清灰/换硅脂（拆机）", "重装系统/硬盘分区", "软件安装", "其他"] as const;
export const inspections = {
  history: { label: "拆修史", choices: ["从未拆修", "官方售后", "自行/第三方拆修"] },
  liquid: { label: "液金散热", choices: ["非液金", "是", "不确定"] },
  boot: { label: "开机情况", choices: ["开机正常", "无法开机", "开机异常"] },
  shell: { label: "外壳情况", choices: ["外壳无裂痕", "有裂痕", "外观严重破损"] },
  screws: { label: "底壳螺丝", choices: ["齐全", "缺失"] },
} as const;

export function blankIntake() {
  return {
    purchase: "", warranty: "", purposes: [] as (typeof purposes)[number][], other: "",
    history: "", liquid: "", boot: "", shell: "", screws: "", anomaly: "",
    water: false, special: false,
  };
}
export type Intake = ReturnType<typeof blankIntake>;
export type WebRepair = RepairCase & { intake?: Intake; webRevision?: string; intakeRevision?:string };

export function commission(i: Intake) {
  return i.purposes.map(p => p === "其他" && i.other ? "其他（" + i.other + "）" : p).join("、");
}

export function anomalies(i: Intake) {
  return [
    i.water && "进水",
    i.boot && i.boot !== "开机正常" && i.boot,
    i.shell === "有裂痕" ? "外壳有裂痕" : i.shell === "外观严重破损" && i.shell,
    i.screws === "缺失" && "底壳螺丝缺失",
    i.anomaly,
  ].filter(Boolean).join("、");
}

// Text matches are prompts to check the device. They never tick boxes or switch the agreement.
export function riskHints(i: Intake, fault: string, model: string) {
  const text = fault + " " + i.anomaly;
  const hints: string[] = [];
  if (i.water || i.boot === "无法开机" || i.shell === "外观严重破损" || i.liquid === "是" ||
    /(?<!未|无|非|没有)(进水|液金|严重破损|无法开机|无法正常开机|不开机)/.test(text)) {
    hints.push("请核实设备状况。协议规定液金散热、进水、不开机或外观严重破损的设备不予接机。");
  } else if (i.liquid === "不确定") {
    hints.push("请先核实是否使用液金散热，确认使用液金的设备不予接机。");
  }
  if (i.special || /主板倒装|原有隐患|\bG15\b/i.test(model + " " + text)) {
    hints.push("特殊结构或存在原有隐患的设备，接机前可与机主协商改签免责协议。");
  }
  return hints;
}

export function intakeFields(r: WebRepair) {
  const i = r.intake ?? blankIntake();
  const [YEAR, MONTH, DAY] = r.receivedAt.slice(0, 10).split("-");
  const issue = anomalies(i);
  const mark = (checked: boolean) => checked ? "checked" : "";
  const notes: string[] = [];
  // Keep space for handwriting. Never silently truncate a long value on a signed document.
  function fit(label: string, value: string, capacity: number) {
    if (Array.from(value).length <= capacity) return value;
    notes.push(label + "过长，请在纸上手填。");
    return "";
  }
  if (i.warranty === "不确定") notes.push("在保状态待核实，纸上留空。");
  const DEVICE = fit("设备型号", [r.deviceBrand, r.deviceModel].filter(Boolean).join(" ") || r.deviceType, 32);
  const OTHER_TEXT = i.purposes.includes("其他") ? fit("其他委托目的", i.other, 24) : "";
  const ISSUE = fit("已知异常", issue, 48);
  const ACCESSORIES = fit("携带配件", r.accessories ?? "", 40);
  const multiline = DEVICE.length > 14 || OTHER_TEXT.length > 10 || ISSUE.length > 12 ||
    ACCESSORIES.length > 16 || r.ownerPhone?.length > 16;
  return {
    YEAR, MONTH, DAY, DEVICE, OTHER_TEXT, ISSUE, ACCESSORIES,
    DENSITY: multiline ? "compact" : "",
    PURCHASE: i.purchase.replace(/^(\d{4})-(\d{2})$/, "$1年$2月"),
    WARRANTY_YES: mark(i.warranty === "是"), WARRANTY_NO: mark(i.warranty === "否"),
    CLEAN: mark(i.purposes.includes(purposes[0])), SYSTEM: mark(i.purposes.includes(purposes[1])),
    SOFTWARE: mark(i.purposes.includes(purposes[2])), OTHER: mark(i.purposes.includes("其他")),
    NEVER: mark(i.history === "从未拆修"), OFFICIAL: mark(i.history === "官方售后"),
    THIRD_PARTY: mark(i.history === "自行/第三方拆修"),
    NO_LIQUID: mark(i.liquid === "非液金"), LIQUID: mark(["是", "不确定"].includes(i.liquid)),
    BOOT: mark(i.boot === "开机正常"), SHELL: mark(i.shell === "外壳无裂痕"),
    SCREWS: mark(i.screws === "齐全"), ABNORMAL: mark(Boolean(issue)),
    NOTICE: notes.join(""),
  };
}
