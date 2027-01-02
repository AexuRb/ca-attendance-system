<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, useId } from "vue";
import { ChevronDown } from "@lucide/vue";
import type { Config, Options } from "./reports";
const c = defineModel<Config>({ required: true });
const { options } = defineProps<{ options: Options }>();
const kind = computed(() => c.value.output!.kind);
const has = (...ids: string[]) => ids.includes(kind.value);
const get = (id: string) => c.value.conditions.find((r) => r.field === id)?.values ?? [];
function set(id: string, values: string[], op = "eq") {
  c.value.conditions = c.value.conditions.filter((r) => r.field !== id);
  if (values.length && values[0]) c.value.conditions.push({ field: id, op, values });
}
function toggle(id: string, value: string) {
  const values = get(id);
  set(id, values.includes(value) ? values.filter((v) => v !== value) : [...values, value], "in");
}
const filterGroup = useId();
const active = ref("");
function dismiss(event: Event) {
  if (!active.value || !(event.target instanceof Node)) return;
  const node = document.getElementById(active.value);
  // Clicking label text can briefly focus the scroll container before the checkbox.
  if (node?.contains(event.target) || (event.type === "focusin" && event.target.contains(node))) return;
  active.value = "";
}
function escape(event: KeyboardEvent) {
  if (!active.value) return;
  event.stopPropagation();
  document.getElementById(active.value)?.querySelector("button")?.focus({ preventScroll: true });
  active.value = "";
}
function openFilter(event: MouseEvent) {
  const node = (event.currentTarget as HTMLElement).parentElement!;
  if (active.value === node.id) {
    active.value = "";
    return;
  }
  active.value = node.id;
  const box = node.getBoundingClientRect();
  const scale = box.height / node.offsetHeight;
  const above = box.top - (node.closest("main")?.getBoundingClientRect().top ?? 0);
  const below = window.innerHeight - box.bottom;
  const up = below < 250 * scale && above > below;
  node.classList.toggle("up", up);
  node.style.setProperty("--space", Math.max(80, (up ? above : below) / scale - 16) + "px");
}
onMounted(() => {
  document.addEventListener("pointerdown", dismiss, true);
  document.addEventListener("focusin", dismiss);
});
onBeforeUnmount(() => {
  document.removeEventListener("pointerdown", dismiss, true);
  document.removeEventListener("focusin", dismiss);
});
const choices = computed(() =>
  [
    {
      id: "grade",
      label: "年级",
      values: options.grades ?? [],
      visible: has(
        "weekly",
        "monthly",
        "semester",
        "hours",
        "detail",
        "roster",
        "skills",
        "overview",
        "trainingHours",
        "trainingBook",
      ),
    },
    {
      id: "role",
      label: "身份",
      values: ["成员", "部长", "会长", ...(options.layouts.some((l) => l.source === "logs") ? ["管理员"] : [])],
      visible: has("roster", "overview"),
    },
  ].filter((f) => f.visible && f.values.length),
);
const status = computed(() => (has("detail") ? "effectiveStatus" : "status"));
const statusChoices = computed(() =>
  has("detail")
    ? ["有效", "待审核", "未签退", "无效"]
    : has("repairs")
      ? ["进行中", "已完成", "已取消"]
      : ["启用", "停用"],
);
const skill = computed({
  get: () =>
    get("disassembly").length ? "拆装未通过" : get("reinstall").length ? "重装未通过" : (get("assessment")[0] ?? ""),
  set: (v: string) => {
    for (const id of ["disassembly", "reinstall", "assessment"]) set(id, []);
    if (v === "拆装未通过" || v === "重装未通过") set(v === "拆装未通过" ? "disassembly" : "reinstall", ["未通过"]);
    else set("assessment", [v]);
  },
});
const sorts = computed(() => {
  const all: Record<string, string> = { studentNo: "学号" };
  if (has("hours", "overview"))
    Object.assign(all, { attendanceDays: "值班天数", attendanceCount: "有效次数", attendanceHours: "值班时长" });
  if (has("trainingHours", "overview")) Object.assign(all, { trainingCount: "培训次数", trainingHours: "培训时长" });
  if (has("roster", "skills", "overview")) Object.assign(all, { grade: "年级", name: "姓名" });
  return all;
});
</script>
<template>
  <template v-if="c.output">
    <label v-if="has('lesson')"
      >培训场次
      <select :value="get('sessionId')[0]" @change="set('sessionId', [($event.target as HTMLSelectElement).value])">
        <option v-if="!options.sessions.length" value="">暂无培训场次</option>
        <option v-for="s in options.sessions" :key="s.id" :value="String(s.id)">
          {{ s.title }} · {{ s.trainingDate }}
        </option>
      </select></label
    >
    <div v-for="f in choices" :key="f.id" class="filter" :id="filterGroup + f.id" @keydown.esc="escape">
      <button
        type="button"
        class="trigger"
        :aria-expanded="active === filterGroup + f.id"
        :aria-controls="filterGroup + f.id + '-items'"
        @click="openFilter"
      >
        <span>{{ f.label }}　{{ get(f.id).join("、") || "全部" }}</span>
        <ChevronDown :size="16" aria-hidden="true" />
      </button>
      <div
        v-show="active === filterGroup + f.id"
        :id="filterGroup + f.id + '-items'"
        role="group"
        :aria-label="f.label"
      >
        <button class="link" @click="set(f.id, [])">全部{{ f.label }}</button>
        <label class="inline" v-for="v in f.values" :key="v"
          ><input type="checkbox" :checked="get(f.id).includes(v)" @change="toggle(f.id, v)" />{{ v }}</label
        >
      </div>
    </div>
    <label v-if="has('skills', 'roster', 'overview', 'repairs', 'detail')"
      >{{ has("detail") ? "有效状态" : has("repairs") ? "维修状态" : "账号状态" }}
      <select :value="get(status)[0] ?? ''" @change="set(status, [($event.target as HTMLSelectElement).value])">
        <option value="">全部状态</option>
        <option v-for="v in statusChoices" :key="v">{{ v }}</option>
      </select></label
    >
    <label v-if="has('skills')"
      >考核情况<select v-model="skill">
        <option value="">全部考核情况</option>
        <option v-for="v in ['全部通过', '部分通过', '均未通过', '拆装未通过', '重装未通过']" :key="v">{{ v }}</option>
      </select></label
    >
    <label v-if="has('overview')"
      >人员范围<select
        :value="get('recordCount').length ? 'yes' : ''"
        @change="set('recordCount', ($event.target as HTMLSelectElement).value ? ['0'] : [], 'gt')"
      >
        <option value="">包含无记录成员</option>
        <option value="yes">仅有记录成员</option>
      </select></label
    >
    <label v-if="c.sorts[0]"
      >排列方式<select v-model="c.sorts[0].field">
        <option v-for="(label, id) in sorts" :key="id" :value="id">{{ label }}</option>
      </select></label
    >
    <label v-if="c.sorts[0]"
      >排序方向<select v-model="c.sorts[0].desc">
        <option :value="false">升序</option>
        <option :value="true">降序</option>
      </select></label
    >
    <label v-if="has('monthly', 'semester', 'skills', 'trainingBook')"
      >导出格式<select v-model="c.output.multi">
        <option :value="false">{{ has("skills") ? "单工作表" : "原版台账" }}</option>
        <option :value="true">多工作表</option>
      </select></label
    >
    <label v-if="has('roster', 'skills', 'overview')" class="inline"
      ><input type="checkbox" v-model="c.output.split" />按年级分表</label
    >
    <label v-if="has('detail', 'logs', 'repairs', 'roster')"
      >关键词<input type="search" v-model="c.keyword" maxlength="200" placeholder="搜索记录"
    /></label>
  </template>
</template>
<style scoped>
.filter {
  position: relative;
  min-width: 0;
}
.filter .trigger {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  cursor: pointer;
  height: 43px;
  padding: 0 14px;
  border-radius: var(--ui-radius-control);
  background: var(--web-group);
  font-size: 14px;
  width: 100%;
}
.filter .trigger span {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.filter .trigger svg {
  flex: none;
}
.filter .trigger[aria-expanded="true"] svg {
  transform: rotate(180deg);
}
.filter .trigger[aria-expanded="true"],
.filter .trigger:focus-visible {
  outline: 2px solid var(--theme-accent);
  outline-offset: 1px;
}
.filter > div {
  position: absolute;
  z-index: 5;
  inset: calc(100% + 6px) 0 auto;
  max-height: min(280px, var(--space, 40vh));
  overflow: auto;
  overscroll-behavior: contain;
  padding: 6px;
  background: var(--theme-surface, white);
  border: 1px solid var(--soft-line);
  border-radius: var(--web-inner);
  box-shadow: 0 8px 26px #14223524;
}
.filter.up > div {
  inset-block: auto calc(100% + 6px);
}
.filter > div :is(label, button) {
  display: flex;
  width: 100%;
  min-height: 40px;
  align-items: center;
  justify-content: flex-start;
  padding-inline: 10px;
  cursor: pointer;
  border-radius: var(--ui-radius-control);
}
.filter > div :is(label, button):hover {
  background: var(--web-group);
}
</style>
