<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from "vue";
import {
  CalendarDays,
  Bookmark,
  Library as Books,
  ChartColumn,
  ChevronLeft,
  ChevronRight,
  ClipboardList,
  GraduationCap,
  History,
  SlidersHorizontal,
  Trash2,
  UsersRound,
  Wrench,
} from "@lucide/vue";
import { builtins, copy, initial, categories, type Library, type Options, type Origin, type Preset } from "./reports";
import type { Gateway } from "./reportGateway";
import { message, requireThat } from "../ui/work";
import Confirm from "../ui/Confirm.vue";
import DataExport from "./DataExport.vue";

const { options, gateway, verify, readOnly } = defineProps<{
  readOnly?: boolean;
  options: Options;
  gateway: Gateway;
  verify?: (action: string, next: () => void) => void;
}>();
const icons = {
  members: UsersRound,
  attendance: ClipboardList,
  training: GraduationCap,
  schedule: CalendarDays,
  stats: ChartColumn,
  repairs: Wrench,
  logs: History,
};
const current = ref<Preset>();
const removing = ref<Preset>();
const busy = ref(false);
const error = ref("");
const notice = ref("");
const heading = ref<HTMLElement>();
const libraries = ref<Library[]>([]);
const system = computed(() => builtins(options));
const category = ref<Origin>();
const library = ref<number>();
const managing = ref(false);
const cards = computed(() =>
  (Object.keys(categories) as Origin[])
    .map((key) => ({
      key,
      label: categories[key],
      icon: icons[key],
      items: system.value.filter((t) => t.config.source === key),
    }))
    .filter((card) => card.items.length),
);
const shown = computed<Preset[]>(() =>
  library.value !== undefined
    ? (libraries.value[library.value]?.value.items ?? []).map((t) => ({ ...t, shared: library.value === 1 }))
    : system.value.filter((t) => t.config.source === category.value),
);
const canBack = computed(() => !!current.value || !!category.value || library.value !== undefined);
const label = computed(
  () =>
    current.value?.name ??
    (category.value
      ? categories[category.value]
      : library.value === 0
        ? "个人模板"
        : library.value === 1
          ? "协会模板"
          : "常用模板"),
);
function back() {
  if (!current.value) {
    category.value = undefined;
    library.value = undefined;
    managing.value = false;
  }
  void open();
}
function selectCard(card: (typeof cards.value)[number]) {
  if (card.items.length === 1) void open(card.items[0]);
  else {
    category.value = card.key;
    void open();
  }
}
async function refresh() {
  error.value = "";
  try {
    libraries.value = await Promise.all([gateway.library(false), gateway.library(true)]);
  } catch (e) {
    error.value = message(e);
  }
}
onMounted(() => {
  if (!readOnly) return refresh();
});
async function open(preset?: Preset) {
  current.value = preset && copy(preset);
  error.value = notice.value = "";
  await nextTick();
  heading.value?.focus();
}
async function save(item: Preset, remove = false) {
  if (busy.value) return;
  const shared = !!item.shared;
  const index = Number(shared);
  const saved = libraries.value[index];
  requireThat(saved, "模板库加载失败，请返回后重试。");
  busy.value = true;
  try {
    const { id, name, config, ledger } = item;
    libraries.value[index] = await gateway.change(shared, {
      id,
      name,
      config,
      ledger,
      revision: saved.revision,
      remove,
    });
    removing.value = undefined;
    library.value = index;
    category.value = undefined;
    await open();
    notice.value = (remove ? "已删除" : "已保存") + "「" + name + "」";
  } finally {
    busy.value = false;
  }
}
async function remove() {
  try {
    await save(removing.value!, true);
  } catch (e) {
    error.value = message(e);
  }
}
</script>
<template>
  <section class="report-home">
    <header class="bar">
      <button v-if="canBack" class="icon-btn" aria-label="返回上一级" @click="back"><ChevronLeft /></button>
      <h2 ref="heading" tabindex="-1">{{ label }}</h2>
      <button v-if="library !== undefined && !current" class="link" @click="managing = !managing">
        {{ managing ? "完成" : "管理模板" }}
      </button>
    </header>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error && !removing" role="alert">{{ error }} <button class="link" @click="refresh">重试</button></p>
    <DataExport
      v-if="current"
      :read-only="readOnly"
      :preset="current"
      :options="options"
      :gateway="gateway"
      :save="save"
      :verify="verify"
    />
    <div v-else-if="canBack" class="list">
      <div v-for="item in shown" :key="item.id ?? item.name" class="item">
        <button class="open" :aria-label="item.name" @click="open(item)">
          <component :is="icons[item.config.output?.category ?? item.config.source]" />
          <span>{{ item.name }}</span
          ><small v-if="item.id">{{ categories[item.config.output?.category ?? item.config.source] }}</small
          ><ChevronRight />
        </button>
        <button
          v-if="item.id && managing"
          class="icon-btn danger"
          :aria-label="'删除' + item.name"
          @click="
            removing = item;
            error = '';
          "
        >
          <Trash2 />
        </button>
      </div>
      <p v-if="!shown.length" class="blank">暂无模板。在自定义导出中保存配置后，可在这里重复使用。</p>
    </div>
    <template v-else>
      <div class="catalog">
        <button
          v-for="card in cards"
          :key="card.key"
          :aria-label="card.label"
          :class="card.key"
          @click="selectCard(card)"
        >
          <span class="symbol"><component :is="card.icon" /></span>
          <span
            ><strong>{{ card.label }}</strong
            ><small
              >{{
                card.items
                  .slice(0, 2)
                  .map((t) => t.name)
                  .join("、")
              }}{{ card.items.length > 2 ? "等" : "" }}</small
            ></span
          ><ChevronRight />
        </button>
        <button
          class="custom"
          aria-label="自定义导出"
          @click="open({ name: '自定义导出', custom: true, config: initial(options, 'members') })"
        >
          <span class="symbol"><SlidersHorizontal /></span
          ><span><strong>自定义导出</strong><small>选择字段、条件与统计方式</small></span
          ><ChevronRight />
        </button>
      </div>
      <template v-if="!readOnly">
        <h3>已保存的模板</h3>
        <div class="list">
          <button
            v-for="(name, i) in ['个人模板', '协会模板']"
            :key="i"
            class="open"
            :aria-label="name"
            @click="
              library = i;
              open();
            "
          >
            <component :is="i ? Books : Bookmark" /><span>{{ name }}</span
            ><small>{{ libraries[i]?.value.items.length ?? 0 }}</small
            ><ChevronRight />
          </button>
        </div>
      </template>
    </template>
    <Confirm
      v-if="removing"
      title="删除此模板？"
      :error="error"
      action="删除"
      :disabled="busy"
      danger
      @close="
        removing = undefined;
        error = '';
      "
      @confirm="remove"
    >
      <p>
        将删除{{ removing.shared ? "协会共享" : "个人" }}模板「{{ removing.name }}」。已导出的文件和原始记录均会保留。
      </p>
    </Confirm>
  </section>
</template>
<style scoped>
.report-home {
  display: grid;
  gap: 18px;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.report-home .bar {
  justify-content: flex-start;
}
.bar .link,
.open small {
  margin-left: auto;
}
.bar h2 {
  outline: none;
  overflow-wrap: anywhere;
}
.catalog {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.catalog button,
.open,
.item,
.symbol {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
}
.catalog button,
.list {
  background: var(--theme-surface, white);
  border: 1px solid var(--soft-line);
  border-radius: var(--web-inner);
  overflow: hidden;
}
.catalog button,
.open {
  padding: 16px 18px;
  text-align: left;
  justify-content: flex-start;
  width: 100%;
  transition:
    background 0.18s,
    box-shadow 0.18s;
}
.catalog button:hover,
.open:hover {
  background: var(--web-group);
}
.catalog button:hover {
  box-shadow: 0 3px 12px #142a4710;
}
.catalog button > svg,
.open > svg:last-child {
  color: var(--theme-muted);
  width: 17px;
  flex: none;
}
.catalog button > svg {
  margin-left: auto;
}
.catalog small {
  display: block;
  margin-top: 4px;
  font-weight: 400;
}
.catalog strong {
  font-size: 16px;
}
.symbol {
  flex: 0 0 44px;
  height: 44px;
  justify-content: center;
  border-radius: 14px;
  color: var(--tone, var(--theme-accent));
  background: color-mix(in srgb, currentColor 11%, white);
}
.symbol svg {
  width: 23px;
  height: 23px;
}
.attendance {
  --tone: #2376da;
}
.training {
  --tone: #7952bc;
}
.members {
  --tone: #14845d;
}
.stats {
  --tone: #c86412;
}
.schedule {
  --tone: #ab7811;
}
.repairs {
  --tone: #cf4957;
}
.logs {
  --tone: #52647a;
}
.custom {
  --tone: #3763c3;
}
.item + .item,
.open + .open {
  border-top: 1px solid var(--soft-line);
}
.open {
  padding: 14px 18px;
  flex: 1;
  overflow-wrap: anywhere;
}
.open span {
  margin-right: auto;
}
.open > svg:first-child {
  color: var(--theme-accent);
  width: 19px;
  flex: none;
}
.item .danger {
  margin-right: 12px;
}
.report-home h3 {
  margin: 6px 0 -6px;
}
@container workspace (max-width:680px) {
  .catalog {
    grid-template-columns: minmax(0, 1fr);
    gap: 8px;
  }
  .catalog button,
  .open {
    padding: 12px;
    gap: 10px;
  }
  .symbol {
    flex-basis: 38px;
    height: 38px;
  }
}
</style>
