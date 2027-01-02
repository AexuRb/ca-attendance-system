<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { accountApi } from "../api/access";
import { academicRanges, type AcademicRanges } from "../settings/settings";
import { useWorkspace } from "../preview/workspace";
import { dayKey } from "./work";
const from = defineModel<string>("from", { required: true });
const to = defineModel<string>("to", { required: true });
const { data, server, notify } = useWorkspace();
const today = computed(() => dayKey(0, data.now));
const remote = ref<AcademicRanges>();
const failed = ref(false);
if (server) {
  const api = accountApi(server);
  watch(today, async (_, __, onCleanup) => {
    let active = true;
    onCleanup(() => { active = false; });
    remote.value = undefined;
    failed.value = false;
    try {
      const ranges = await api.ranges();
      if (active) remote.value = ranges;
    } catch {
      if (!active) return;
      failed.value = true;
      notify("学期日期读取失败，请刷新重试。仍可手动选择日期。");
    }
  }, { immediate: true });
}
const unavailable = computed(() => failed.value ? "读取失败" : server && !remote.value ? "读取中" : "未设置");
const periods = computed(() => {
  const date = today.value;
  const ranges = server ? remote.value : academicRanges(data.terms, date);
  const monday = 1 - (new Date(date).getUTCDay() || 7);
  return [
    { name: "全部日期", from: "", to: "" },
    { name: "今天", from: date, to: date },
    { name: "本周", from: dayKey(monday, Date.parse(date)), to: dayKey(monday + 6, Date.parse(date)) },
    {
      name: "本月",
      from: date.slice(0, 7) + "-01",
      to: new Date(Date.UTC(+date.slice(0, 4), +date.slice(5, 7), 0)).toISOString().slice(0, 10),
    },
    { name: "本学期", ...ranges?.currentTerm },
    { name: "上学期", ...ranges?.previousTerm },
    { name: "本学年", ...ranges?.schoolYear },
  ];
});
// 只有一个学期时，本学年与本学期日期相同。保留用户实际点选的名称。
const picked = ref(-1);
const selected = computed(() => {
  const item = periods.value[picked.value];
  if (item && item.from === from.value && item.to === to.value) return picked.value;
  return periods.value.findIndex(r => r.from === from.value && r.to === to.value);
});
function pick(e: Event) {
  picked.value = Number((e.target as HTMLSelectElement).value);
  const range = periods.value[picked.value];
  if (range && range.from !== undefined && range.to !== undefined) {
    from.value = range.from;
    to.value = range.to;
  }
}
</script>
<template>
  <select class="range-select" aria-label="快捷日期" :value="selected" @change="pick">
    <option value="-1" disabled>自定义日期</option>
    <option v-for="(item, i) in periods" :key="item.name" :value="i" :disabled="item.from === undefined">
      {{ item.name }}{{ item.from === undefined ? "（" + unavailable + "）" : "" }}
    </option>
  </select>
  <input v-model="from" aria-label="起始日期" type="date" :max="to || undefined" />
  <input v-model="to" aria-label="截止日期" type="date" :min="from || undefined" />
  <p v-if="from && to && from > to" role="alert">起始日期不能晚于截止日期。</p>
</template>
