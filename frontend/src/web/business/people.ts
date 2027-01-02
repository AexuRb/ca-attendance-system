import { normalizePerson, skillEligible, type Person } from "./records";
import type { Workspace } from "../preview/workspace";
import { stamp, requireThat } from "../ui/work";

export function peopleCommands(w: Workspace) {
  const { data, who, role, saved, manager, admin } = w;
  function invalidate(id: number) {
    data.online = data.online.filter((s) => s.userId !== id);
    if (id === who().id) data.signOut = "当前账号状态已更新，请重新登录";
  }
  function current(input: Person) {
    const row = data.members.find((m) => m.id === input.id);
    requireThat(row && row.revision === input.revision, "成员信息已变化，请重新核对。");
    return row;
  }
  function editable(person: Person) {
    return role() === "ADMIN" || (role() === "PRESIDENT" && person.role !== "ADMIN");
  }
  function save(input: Person, reason = "") {
    w.write();
    manager();
    const before = input.id ? current(input) : undefined;
    requireThat(editable(input) && (!before || editable(before)), "只有管理员能维护管理员账号。");
    const member = normalizePerson(input);
    requireThat(
      !data.members.some((row) => row.id !== member.id && row.studentNo === member.studentNo),
      "学号已存在。",
    );
    if (before) {
      requireThat(before.studentNo === member.studentNo, "不能修改已有学号。");
      requireThat(
        before.id !== who().id || (member.role === before.role && member.status === "ACTIVE"),
        "不能停用自己或修改自己的角色。",
      );
      if (before.role !== member.role || before.status !== member.status) invalidate(member.id);
      Object.assign(before, member, { revision: before.revision + 1 });
    } else {
      data.members.unshift({
        ...member,
        createdAt: stamp(),
        id: data.nextId++,
        revision: 1,
        mustChangePassword: true,
      });
    }
    saved("成员名册", before ? "更新成员" : "新增成员", [member.name, reason].filter(Boolean).join(" · "));
  }
  function skills(person: Person) {
    w.write();
    requireThat(role() === "MINISTER", "仅部长可登记今日考核。");
    const member = current(person);
    requireThat(skillEligible(member, data.duties), "成员不在今日可考核名单。");
    member.disassemblyAssessment = person.disassemblyAssessment;
    member.osReinstallAssessment = person.osReinstallAssessment;
    member.revision++;
    saved("技能考核", "登记考核", member.name);
  }
  function bulk(ids: number[], enabled: boolean, reason: string) {
    manager();
    w.write();
    const rows = data.members.filter((row) => ids.includes(row.id));
    requireThat(rows.length && rows.every((row) => editable(row) && row.id !== who().id), "请重新选择可维护的成员。");
    for (const member of rows) {
      if (!enabled) invalidate(member.id);
      member.status = enabled ? "ACTIVE" : "DISABLED";
      member.revision++;
    }
    saved("成员名册", enabled ? "启用账号" : "停用账号", rows.map((m) => m.name).join("、") + " " + reason);
  }
  function sensitive(person: Person, op: "重置密码" | "删除成员" | "解除锁定", reason: string, manual = false) {
    w.write();
    admin();
    const member = current(person);
    if (op === "重置密码") {
      invalidate(member.id);
      member.mustChangePassword = true;
    }
    if (op === "解除锁定") member.locked = false;
    if (op === "删除成员") {
      requireThat(reason.trim(), "请填写删除原因。");
      requireThat(member.id !== who().id, "无法删除本人。");
      requireThat(
        !data.shifts.some((s) => s.people.includes(member.id)) &&
          !data.repairs.some((r) => r.handlerUserId === member.id) &&
          !data.duties.some((r) => r.userId === member.id) &&
          !data.sessions.some((s) => s.roster.some((p) => p.userId === member.id)),
        "该成员已有历史记录，请改为停用账号。",
      );
      w.protect.beforeDelete();
      invalidate(member.id);
      data.members.splice(data.members.indexOf(member), 1);
    }
    member.revision++;
    saved("成员名册", op, member.name + (manual ? " · 模拟临时密码" : "") + " " + reason);
  }
  return { editable, save, skills, bulk, sensitive };
}
