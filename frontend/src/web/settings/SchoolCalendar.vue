<script setup lang="ts">
import { computed, ref } from "vue";
import { CalendarDays, Pencil, Plus, Trash2 } from "@lucide/vue";
import SettingsDialog from "./SettingsDialog.vue";
import { SettingsError, sortedTerms, type Settings, type Term } from "./settings";

const props = defineProps<{
  model: Settings["calendar"];
  save: (data: Settings["calendar"]) => Promise<void>;
  busy: boolean;
}>();
const terms = computed(() => props.model.value.terms);
const today = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(new Date());
const active = computed(() => terms.value.filter(term => term.from <= today).at(-1));
const edit = ref<Term>();
let original: Term | undefined;
const index = ref(-1);
const removing = ref(false);
const error = ref("");
const dirty = computed(() => !!edit.value && !removing.value &&
  JSON.stringify(edit.value) !== JSON.stringify(original));
defineExpose({ dirty });
function open(i = -1, remove = false) {
  index.value = i;
  removing.value = remove;
  error.value = "";
  const year = Number(today.slice(0, 4)) - (Number(today.slice(5, 7)) < 8 ? 1 : 0);
  original = terms.value[i] ?? { year, name: "", from: "", to: "" };
  edit.value = { ...original };
}
async function submit() {
  if (!edit.value || props.busy) return;
  error.value = "";
  try {
    const list = [...terms.value];
    if (removing.value) list.splice(index.value, 1);
    else if (index.value === -1) list.push(edit.value);
    else list[index.value] = edit.value;
    await props.save({ revision: props.model.revision, value: { terms: sortedTerms(list) } });
    edit.value = undefined;
  } catch (cause) {
    error.value = cause instanceof SettingsError ? cause.message : "学期保存失败，请稍后重试。";
  }
}
</script>
<template>
  <section class="web-card">
    <header>
      <h2><CalendarDays />学年与学期</h2>
      <button data-button-kind="action" :disabled="busy || terms.length >= 200" @click="open()"><Plus />新增学期</button>
    </header>
    <div v-if="!terms.length" class="calendar-empty">
      <svg viewBox="0 0 112 86" width="108" height="82" fill="none" aria-hidden="true">
        <ellipse cx="55" cy="74" rx="45" ry="6" fill="currentColor" opacity=".08"/>
        <rect x="14" y="24" width="77" height="47" rx="10" fill="currentColor" opacity=".12" transform="rotate(-9 14 24)"/>
        <rect x="26" y="15" width="67" height="57" rx="10" fill="white" stroke="currentColor" stroke-opacity=".32"/>
        <path d="M26 25Q26 15 36 15H83Q93 15 93 25V34H26Z" fill="currentColor" opacity=".8"/>
        <path d="M42 10V21 M76 10V21" stroke="currentColor" stroke-width="5" stroke-linecap="round"/>
        <g fill="currentColor" opacity=".28">
          <rect v-for="n in 8" :key="n" :x="36+((n-1)%4)*13" :y="42+(n>4?12:0)" width="8" height="7" rx="2"/>
        </g>
        <circle cx="87" cy="62" r="14" fill="currentColor" stroke="white" stroke-width="3"/>
        <path d="M81 62H93 M87 56V68" stroke="white" stroke-width="2.5" stroke-linecap="round"/>
      </svg>
      <strong>还没有设置学期</strong>
      <p>添加学期后，查询记录、统计时长和导出数据时就能按学期筛选。</p>
    </div>
    <template v-else>
      <div class="term-row table-head"><span>学年</span><span>学期</span><span>起止日期</span><span>操作</span></div>
      <div v-for="(term, i) in terms" :key="term.from" class="term-row">
        <span>{{ term.year }} – {{ term.year + 1 }}</span>
        <strong>{{ term.name }} <small v-if="term === active">本学期</small></strong>
        <span>{{ term.from }} 至 {{ term.to }}</span>
        <div>
          <button class="mini" :aria-label="'编辑' + term.name" @click="open(i)"><Pencil /></button>
          <button class="mini danger" :aria-label="'删除' + term.name" @click="open(i, true)"><Trash2 /></button>
        </div>
      </div>
      <p>假期沿用最近结束的学期。调整日期只会改变统计范围，历史记录会保留。</p>
    </template>
    <SettingsDialog v-if="edit" :title="removing ? '删除学期' : index < 0 ? '新增学期' : '编辑学期'" :busy="busy" @cancel="edit = undefined">
      <form @submit.prevent="submit">
        <p v-if="removing">确定删除「{{ edit.name }}」的日期设置吗？值班和培训记录会保留。</p>
        <fieldset v-else class="fields" :disabled="busy">
          <label>学年起始年份<input v-model.number="edit.year" type="number" required min="1900" max="9998" /></label>
          <label>学期名称<input v-model.trim="edit.name" placeholder="例如，第一学期" required maxlength="50" /></label>
          <label>开始日期<input v-model="edit.from" type="date" required /></label>
          <label>结束日期<input v-model="edit.to" type="date" required /></label>
        </fieldset>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" :disabled="busy" @click="edit = undefined">取消</button>
          <button data-button-kind="action" :class="{ destructive: removing }" :disabled="busy">{{ removing ? '确认删除' : '保存学期' }}</button>
        </footer>
      </form>
    </SettingsDialog>
  </section>
</template>
