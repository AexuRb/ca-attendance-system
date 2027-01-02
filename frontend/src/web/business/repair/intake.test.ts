import { describe, expect, it } from "vitest";
import { agreement, repairForm, seedRepairs } from "../affairs";
import { blankIntake, intakeFields, riskHints } from "./intake";

describe("4.0 维修协议预览", () => {
  it("历史个人工单使用新版编号，未核验项和签名留空", () => {
    const record = { ...seedRepairs()[0]!, intake: undefined, agreementType: "PERSONAL_DEVICE" as const };
    const html = agreement(record);
    expect(html).toContain("JXWX2026（2）");
    expect(html).not.toContain(record.caseNo);
    expect(html).not.toContain('class="mark checked"');
    expect(html.slice(html.indexOf("<section"))).not.toContain(record.ownerName);
    expect(html).not.toContain(record.handlerName);
    expect(html).not.toContain("{{");
  });

  it("保留原免责协议模板和工单编号", () => {
    const record = seedRepairs()[0]!;
    for (const agreementType of ["PUBLIC_DEVICE", "DISCLAIMER"] as const) {
      const html = agreement({ ...record, agreementType });
      expect(html).toContain("故障维修免责声明");
      expect(html).toContain(record.caseNo);
      expect(html).not.toContain("JXWX2026（2）");
    }
  });

  it("不确定的在保状态留空，液金按原表合并选项勾选，异常和正常互斥", () => {
    const intake = { ...blankIntake(), liquid: "不确定", boot: "无法开机", warranty: "不确定", screws: "齐全" };
    const fields = intakeFields({ ...seedRepairs()[0]!, intake });
    expect(fields).toMatchObject({
      WARRANTY_YES: "", WARRANTY_NO: "", LIQUID: "checked", NO_LIQUID: "",
      BOOT: "", SCREWS: "checked", ABNORMAL: "checked", ISSUE: "无法开机",
    });
    expect(riskHints(intake, "", "")).toHaveLength(1);
    expect(riskHints(blankIntake(), "进水", "G15")).toHaveLength(2);
    expect(riskHints(blankIntake(), "未进水，风扇异响", "")).toEqual([]);
  });

  it("编辑草稿不改变原记录，打印只替换一次，超长字段提示手填", () => {
    const record = { ...seedRepairs()[0]!, intake: blankIntake(), accessories: "件".repeat(60) };
    const draft = repairForm(record);
    draft.intake.purposes.push("其他");
    draft.intake.other = "<b>{{PHONE}}</b>";
    expect(record.intake.purposes).toEqual([]);
    const html = agreement({ ...record, intake: draft.intake });
    expect(html).toContain("&lt;b&gt;{{PHONE}}&lt;/b&gt;");
    expect(html).toContain("携带配件过长");
    expect(html).not.toContain("件件件");
  });
});
