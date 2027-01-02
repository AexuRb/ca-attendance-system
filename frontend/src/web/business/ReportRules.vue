<script setup lang="ts">
import { computed } from "vue";
import { Plus, X } from "@lucide/vue";
import { layout, type Config, type Options, type Rule } from "./reports";
const c = defineModel<Config>({ required: true });
const { options } = defineProps<{ options: Options }>();
const details = computed(() => layout(options, c.value.source, "detail"));
const metrics = computed(() =>
  layout(options, c.value.source, c.value.group).filter((f) => !details.value.some((d) => d.id === f.id)),
);
const all = computed(() => [...details.value, ...metrics.value]);
const field = (rule: Rule) => all.value.find((f) => f.id === rule.field)!;
const fixed: Record<string, string[]> = {
  assessment: ["全部通过", "部分通过", "均未通过"],
  registration: ["现场签退", "后台补录", "导入"],
  role: ["成员", "部长", "会长", "管理员"],
  disassembly: ["通过", "未通过"],
  reinstall: ["通过", "未通过"],
  effectiveStatus: ["有效", "待审核", "无效", "未签退"],
  source: ["签到台", "后台补录"],
  checkInStatus: ["待审核", "已通过", "自动通过", "已驳回"],
  checkOutStatus: ["未签退", "待审核", "已通过", "自动通过", "已驳回"],
  dutyDay: ["是", "否"],
  withinDutyPeriod: ["是", "否"],
  enabled: ["显示", "隐藏"],
  weekday: [..."一二三四五六日"].map((v) => "星期" + v),
};
function choices(id: string) {
  if (id === "sessionId")
    return options.sessions.map((s) => ({ id: String(s.id), label: s.title + " · " + s.trainingDate }));
  const values =
    id === "status" ? (c.value.source === "repairs" ? ["进行中", "已完成", "已取消"] : ["启用", "停用"]) : fixed[id];
  return values?.map((v) => ({ id: v, label: v }));
}
function reset(rule: Rule, changeField = false) {
  if (changeField) rule.op = "eq";
  rule.values = ["empty", "present"].includes(rule.op)
    ? []
    : rule.op === "between"
      ? ["", ""]
      : rule.op === "in" && choices(rule.field)
        ? []
        : [""];
}
function add() {
  const id = details.value.find((f) => f.id === "grade")?.id ?? details.value[0]!.id;
  c.value.conditions.push({ field: id, op: "eq", values: [""] });
}
</script>
<template>
  <section class="stack rules">
    <div class="bar">
      <h3>筛选条件</h3>
      <button type="button" class="link" :disabled="c.conditions.length >= 24" @click="add"><Plus />添加条件</button>
    </div>
    <select v-if="c.conditions.length > 1" v-model="c.any" aria-label="匹配方式">
      <option :value="false">满足全部条件</option>
      <option :value="true">满足任一条件</option>
    </select>
    <small v-if="metrics.length && c.conditions.length">先筛选明细，再筛选汇总结果。匹配方式在每一步内生效。</small>
    <div v-for="(r, i) in c.conditions" :key="i" class="rule">
      <select v-model="r.field" aria-label="筛选字段" @change="reset(r, true)">
        <optgroup label="明细条件">
          <option v-for="f in details" :key="f.id" :value="f.id">{{ f.label }}</option>
        </optgroup>
        <optgroup v-if="metrics.length" label="汇总条件">
          <option v-for="f in metrics" :key="f.id" :value="f.id">{{ f.label }}</option>
        </optgroup>
      </select>
      <select v-model="r.op" aria-label="判断方式" @change="reset(r)">
        <option value="eq">等于</option>
        <option value="ne">不等于</option>
        <option value="empty">为空</option>
        <option value="present">不为空</option>
        <option v-if="field(r).type === 'text' && !choices(r.field)" value="excludes">不包含</option>
        <option value="in">属于</option>
        <option v-if="field(r).type === 'text' && !choices(r.field)" value="contains">包含</option>
        <template v-if="field(r).type !== 'text'">
          <option value="lt">小于</option>
          <option value="lte">小于等于</option>
          <option value="gt">大于</option>
          <option value="gte">大于等于</option>
          <option value="between">介于</option>
        </template>
      </select>
      <button class="icon-btn" aria-label="删除条件" @click="c.conditions.splice(i, 1)"><X /></button>
      <template v-if="['empty', 'present'].includes(r.op)" />
      <div v-else-if="choices(r.field) && r.op === 'in'" class="values multi">
        <label v-for="v in choices(r.field)" :key="v.id" class="inline">
          <input type="checkbox" v-model="r.values" :value="v.id" />{{ v.label }}
        </label>
      </div>
      <select v-else-if="choices(r.field)" class="values" v-model="r.values[0]" :aria-label="field(r).label">
        <option value="">请选择{{ field(r).label }}</option>
        <option v-for="v in choices(r.field)" :key="v.id" :value="v.id">{{ v.label }}</option>
      </select>
      <input
        v-else-if="r.op === 'in'"
        class="values"
        :value="r.values.join('，')"
        aria-label="多个筛选值"
        placeholder="用逗号分隔多个值"
        @input="r.values = ($event.target as HTMLInputElement).value.split(/[,，]/).map((v) => v.trim())"
      />
      <div v-else class="values bounds">
        <input
          v-for="(_, j) in r.values"
          :key="j"
          :type="field(r).type === 'date' ? 'date' : 'text'"
          :inputmode="field(r).type === 'number' ? 'decimal' : undefined"
          maxlength="200"
          v-model="r.values[j]"
          :aria-label="field(r).label + (j ? '上限' : '筛选值')"
          :placeholder="r.op === 'between' ? (j ? '上限' : '下限') : '输入' + field(r).label"
        />
      </div>
    </div>
  </section>
</template>
<style scoped>
.rules .bar {
  justify-content: space-between;
}
.rule {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(90px, 0.8fr) auto;
  gap: 7px;
  align-items: center;
}
.rule .values {
  grid-column: 1/-1;
  min-width: 0;
}
.rule .multi {
  max-height: 148px;
  overflow: auto;
  display: flex;
  flex-wrap: wrap;
  gap: 7px 14px;
  padding: 6px 0;
}
.rule .bounds {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.rule .bounds input {
  flex: 1 1 120px;
  min-width: 0;
}
</style>
