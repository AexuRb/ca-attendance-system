<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, shallowRef, watch } from "vue";
import { ArrowDown, ArrowUp, Download, FileSpreadsheet, GripVertical, Plus, Save, ScanSearch, X } from "@lucide/vue";
import { download } from "../ui/sheet";
import { dayKey, message, requireThat, sliced, usePage } from "../ui/work";
import Pager from "../ui/Pager.vue";
import Confirm from "../ui/Confirm.vue";
import ReportRules from "./ReportRules.vue";
import {
  copy,
  dates,
  groups,
  initial,
  layout,
  ranges,
  reportPeriods,
  sourceNames,
  type Group,
  type Options,
  type Origin,
  type Preset,
  type Report,
} from "./reports";
import { scheduleOutput } from "./scheduleOutput";
import FixedFilters from "./FixedFilters.vue";
import { categories, type Sheet } from "./reports";
import { ledgerRange } from "./exports";
import type { Gateway } from "./reportGateway";

const { preset, options, gateway, save, verify, readOnly } = defineProps<{
  readOnly?: boolean;
  preset: Preset;
  options: Options;
  gateway: Gateway;
  save: (p: Preset) => Promise<void>;
  verify?: (action: string, next: () => void) => void;
}>();
const c = ref(copy(preset.config));
const fixed = !!c.value.output && c.value.output.kind !== "custom";
const advanced = !fixed;
const ledger = preset.ledger;
const periodKind = ledger ?? c.value.output?.kind;
const search = ref("");
const tab = ref(0);
const collapsed = ref(false);
const savingRequest = ref(false);
const splitAllowed = computed(
  () => columns.value.some((f) => f.id === "grade") && ["detail", "person", "grade"].includes(c.value.group),
);
const sections = computed(() => {
  const grouped = new Map<string, typeof columns.value>();
  for (const f of columns.value) {
    if (!f.label.includes(search.value.trim()) && !f.id.toLowerCase().includes(search.value.trim().toLowerCase()))
      continue;
    const key = /disassembly|reinstall|assessment/.test(f.id)
      ? "技能考核"
      : /attendance|Duty|invalidCount/.test(f.id)
        ? "值班统计"
        : /training|Training/.test(f.id)
          ? "培训统计"
          : /^(name|studentNo|role|phone|qq|major|grade|status)$/.test(f.id)
            ? "基本信息"
            : "其他字段";
    if (!grouped.has(key)) grouped.set(key, []);
    grouped.get(key)!.push(f);
  }
  return [...grouped];
});
if (!c.value.output && !ledger) c.value.output = initial(options, c.value.source).output;
const periods = computed(() => reportPeriods(options.terms));
if (!preset.id && c.value.range === "CURRENT_TERM" && !periods.value.CURRENT_TERM) {
  c.value.range = "CUSTOM";
  c.value.from = dayKey().slice(0, 4) + "-01-01";
  c.value.to = dayKey();
}
const anchor = ref((c.value.from || dayKey()).slice(0, periodKind === "monthly" ? 7 : 10));
const layouts = computed(() => options.layouts.filter((l) => l.source === c.value.source));
const columns = computed(() => layout(options, c.value.source, c.value.group));
const selected = computed(() => c.value.fields.map((id) => columns.value.find((f) => f.id === id)!));
const preview = shallowRef<Report>();
const sheets = computed<Sheet[]>(() =>
  preview.value?.sheets?.length
    ? preview.value.sheets
    : preview.value
      ? [{ ...preview.value, name: "报表", note: "", bands: [] }]
      : [],
);
const sheet = computed(() => sheets.value[tab.value] ?? sheets.value[0]);
const bands = computed(() => {
  const result: { text: string; span: number }[] = [];
  for (const text of sheet.value?.bands ?? []) {
    const last = result.at(-1);
    if (last && last.text === text && sheet.value?.name !== "培训台账") last.span++;
    else result.push({ text, span: 1 });
  }
  return result;
});
const page = usePage(sheet);
let timer: ReturnType<typeof setTimeout>;
function schedule() {
  clearTimeout(timer);
  if (c.value.source === "logs" || saving.value || !mounted) return;
  timer = setTimeout(() => void execute(false), 280);
}
onMounted(schedule);
const error = ref("");
const busy = ref(false);
const saving = ref(false);
const saveError = ref("");
const saveCategory = ref<Origin>(c.value.source);
const shared = ref(!!preset.shared);
const saveName = ref("");
const overwrite = ref(false);
const dragged = ref<number>();

let version = 0;
let mounted = true;
onBeforeUnmount(() => {
  clearTimeout(timer);
  mounted = false;
  version++;
});
watch(
  c,
  () => {
    version++;
    busy.value = savingRequest.value;
    preview.value = undefined;
    tab.value = 0;
    schedule();
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
const temporal = computed(() => !["members", "schedule"].includes(c.value.source) && periodKind !== "lesson");
const rangeText = computed(() => {
  try {
    const range = dates(c.value, options.terms);
    return range.from ? range.from + " 至 " + range.to : "";
  } catch (e) {
    return message(e);
  }
});
function choose(source: Origin, group: Group = "detail") {
  search.value = "";
  const prev = c.value;
  c.value = initial(options, source, group);
  if (source === prev.source) {
    const fields = layout(options, source, "detail");
    Object.assign(c.value, {
      keyword: prev.keyword,
      range: prev.range,
      from: prev.from,
      to: prev.to,
      filename: prev.filename,
      output: prev.output ? { ...prev.output, split: false } : c.value.output,
      conditions: prev.conditions.filter((rule) => fields.some((f) => f.id === rule.field)),
      any: prev.any,
    });
  }
}
function period() {
  if (periodKind === "weekly" || periodKind === "monthly")
    Object.assign(c.value, { range: "CUSTOM", ...ledgerRange(periodKind, anchor.value) });
}
function toggle(id: string) {
  const i = c.value.fields.indexOf(id);
  if (i < 0) c.value.fields.push(id);
  else {
    c.value.fields.splice(i, 1);
    delete c.value.aliases[id];
  }
  if (!selected.value.some((f) => f.additive)) c.value.totals = false;
}
function move(i: number, j: number) {
  if (i === j || i < 0 || j < 0 || i >= selected.value.length || j >= selected.value.length) return;
  c.value.fields.splice(j, 0, ...c.value.fields.splice(i, 1));
}
function addSort() {
  const field = columns.value.find((f) => !c.value.sorts.some((s) => s.field === f.id));
  if (field) c.value.sorts.push({ field: field.id, desc: false });
}
function checked() {
  const cfg = copy(c.value);
  cfg.filename = cfg.filename.trim().replace(/\.xlsx$/i, "");
  requireThat(cfg.filename, "请输入文件名。");
  requireThat(cfg.fields.length, "请至少选择一个导出字段。");
  for (const r of cfg.conditions) {
    if (["empty", "present"].includes(r.op)) continue;
    requireThat(r.values.length && r.values.every((v) => v.trim()), "请填写完整筛选条件。");
    if (r.field === "sessionId")
      requireThat(
        r.values.every((id) => options.sessions.some((s) => String(s.id) === id)),
        "请选择有效培训场次。",
      );
  }
  if (cfg.range === "CUSTOM") requireThat(cfg.from && cfg.to && cfg.from <= cfg.to, "请选择完整有效的日期。");
  else cfg.from = cfg.to = "";
  if (cfg.output) {
    if (!splitAllowed.value) cfg.output.split = false;
    if (cfg.output.kind === "semester") requireThat(cfg.range !== "ALL", "请选择学期或起止日期。");
  }
  return cfg;
}
async function execute(file: boolean) {
  if (!mounted || savingRequest.value || saving.value) return;
  clearTimeout(timer);
  savingRequest.value = file;
  const snapshot = version;
  busy.value = true;
  error.value = "";
  try {
    const cfg = checked();
    const response = await gateway.run(cfg, options, file, file ? preview.value?.revision : undefined, ledger);
    if (snapshot !== version) return;
    if (response instanceof Blob) {
      const range = dates(cfg, options.terms);
      const suffix = range.from ? "_" + range.from + "_" + range.to : "";
      download(cfg.filename.replace(/[\\/:*?"<>|]/g, "_") + suffix + ".xlsx", response);
    } else {
      preview.value = response;
    }
  } catch (e) {
    if (snapshot === version) {
      error.value = message(e);
      if (file) preview.value = undefined;
    }
  } finally {
    if (snapshot === version || file) busy.value = false;
    if (file) savingRequest.value = false;
    if (mounted && file && snapshot !== version) schedule();
  }
}
function run(file: boolean) {
  if (c.value.source === "logs" && verify) {
    const original = version;
    verify("查看或导出操作日志", () => {
      if (original === version) void execute(file);
    });
  } else void execute(file);
}
function saveDialog(update: boolean) {
  saveCategory.value = c.value.output?.category ?? c.value.source;
  overwrite.value = update;
  saveName.value = update ? preset.name : c.value.filename;
  shared.value = c.value.source !== "logs" && !!preset.shared;
  clearTimeout(timer);
  saving.value = true;
  saveError.value = "";
}
async function submit() {
  if (busy.value) return;
  busy.value = true;
  try {
    requireThat(saveName.value.trim(), "请输入模板名称。");
    const config = checked();
    if (config.output) config.output.category = saveCategory.value;
    requireThat(
      !shared.value ||
        (config.source !== "logs" &&
          saveCategory.value !== "logs" &&
          ![...config.fields, ...config.conditions.map((r) => r.field), ...config.sorts.map((s) => s.field)].includes(
            "lastLoginAt",
          )),
      "管理员专属信息不能保存到协会共享模板。",
    );
    await save({
      name: saveName.value.trim(),
      config,
      ledger,
      id: overwrite.value ? preset.id : undefined,
      shared: shared.value,
    });
  } catch (e) {
    saveError.value = message(e);
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="export-workspace" :class="{ fixed }">
    <button v-if="!fixed" class="toggle-config link" @click="collapsed = !collapsed">
      {{ collapsed ? "展开配置" : "收起配置" }}
    </button>
    <div class="config stack" :class="{ collapsed }" :inert="savingRequest">
      <label v-if="!ledger && advanced"
        >数据来源
        <select
          :value="c.source"
          aria-label="数据来源"
          @change="choose(($event.target as HTMLSelectElement).value as Origin)"
        >
          <option v-for="l in options.layouts.filter((l) => l.group === 'detail')" :key="l.source" :value="l.source">
            {{ sourceNames[l.source] }}
          </option>
        </select>
      </label>
      <small v-if="preset.config.range === 'CURRENT_TERM' && !periods.CURRENT_TERM"
        >尚未配置当前学期，暂按今年至今预览，可修改日期。</small
      >
      <template v-if="periodKind === 'weekly' || periodKind === 'monthly'">
        <div class="date-anchor">
          <label
            >{{ periodKind === "weekly" ? "周内日期" : "月份" }}
            <input v-model="anchor" :type="periodKind === 'weekly' ? 'date' : 'month'" @change="period" />
          </label>
          <button
            class="link"
            @click="
              c.range = periodKind === 'weekly' ? 'WEEK' : 'MONTH';
              anchor = dayKey().slice(0, periodKind === 'weekly' ? 10 : 7);
            "
          >
            使用{{ periodKind === "weekly" ? "本周" : "本月" }}
          </button>
        </div>
      </template>
      <template v-else-if="temporal">
        <label
          >数据范围
          <select v-model="c.range" aria-label="数据范围">
            <option
              v-for="(text, key) in ranges"
              :key="key"
              :value="key"
              :disabled="
                ((!!ledger || periodKind === 'semester') && key === 'ALL') ||
                periods[key] === null
              "
            >
              {{ text }}
            </option>
          </select>
        </label>
        <template v-if="c.range === 'CUSTOM'">
          <select
            v-if="options.terms.length"
            aria-label="选择学期"
            :value="options.terms.findIndex((t) => t.from === c.from && t.to === c.to)"
            @change="
              (e) => {
                const t = options.terms[Number((e.target as HTMLSelectElement).value)];
                if (t) {
                  c.from = t.from;
                  c.to = t.to;
                }
              }
            "
          >
            <option value="-1">自定义日期</option>
            <option v-for="(t, i) in options.terms" :key="i" :value="i">{{ t.year }} · {{ t.name }}</option>
          </select>
          <label>起始日期<input type="date" v-model="c.from" /></label
          ><label>截止日期<input type="date" v-model="c.to" /></label>
        </template>
      </template>
      <small v-if="!fixed && temporal && rangeText && c.range !== 'CUSTOM'">{{ rangeText }}</small>
      <FixedFilters v-if="fixed" v-model="c" :options="options" />
      <small v-else-if="ledger">按启用的值班日汇总每人每天的有效时长。</small>
      <template v-else>
        <label v-if="advanced && layouts.length > 1"
          >统计方式
          <select
            :value="c.group"
            aria-label="统计方式"
            @change="choose(c.source, ($event.target as HTMLSelectElement).value as Group)"
          >
            <option v-for="l in layouts" :key="l.group" :value="l.group">
              {{ l.source === "stats" && l.group === "detail" ? "按成员汇总" : groups[l.group] }}
            </option>
          </select>
        </label>
        <input
          v-if="advanced || c.source === 'members' || c.keyword"
          type="search"
          aria-label="关键词"
          placeholder="关键词筛选"
          maxlength="200"
          v-model="c.keyword"
        />
        <ReportRules v-if="advanced || c.conditions.length" v-model="c" :options="options" class="divider" />
        <template v-if="advanced">
          <div class="bar divider">
            <h3>
              导出字段 <small>{{ selected.length }} / {{ columns.length }}</small>
            </h3>
            <button
              class="link"
              @click="
                c.fields = selected.length === columns.length ? [] : columns.map((f) => f.id);
                c.aliases = {};
                c.totals = false;
              "
            >
              {{ selected.length === columns.length ? "取消全选" : "全选" }}
            </button>
          </div>
          <input type="search" v-model="search" aria-label="搜索导出字段" placeholder="搜索导出字段" />
          <details v-for="[section, fields] in sections" :key="section" open>
            <summary>{{ section }}</summary>
            <div class="columns">
              <label class="inline" v-for="f in fields" :key="f.id">
                <input type="checkbox" :checked="c.fields.includes(f.id)" @change="toggle(f.id)" />{{ f.label }}
              </label>
            </div>
          </details>
          <small v-if="!sections.length">未找到字段</small>
          <details v-if="selected.length">
            <summary>列顺序与表头</summary>
            <div
              v-for="(field, i) in selected"
              :key="field.id"
              class="order-row"
              @dragover.prevent
              @drop.prevent="
                move(dragged ?? -1, i);
                dragged = undefined;
              "
            >
              <span draggable="true" @dragstart="dragged = i" @dragend="dragged = undefined"><GripVertical /></span>
              <input
                v-model="c.aliases[field.id]"
                :placeholder="field.label"
                :aria-label="field.label + '表头'"
                maxlength="48"
              />
              <button class="icon-btn" :aria-label="'上移' + field.label" :disabled="!i" @click="move(i, i - 1)">
                <ArrowUp />
              </button>
              <button
                class="icon-btn"
                :aria-label="'下移' + field.label"
                :disabled="i === selected.length - 1"
                @click="move(i, i + 1)"
              >
                <ArrowDown />
              </button>
              <button class="icon-btn" :aria-label="'移除' + field.label" @click="toggle(field.id)"><X /></button>
            </div>
          </details>
          <div class="bar divider">
            <h3>排序规则</h3>
            <button class="link" :disabled="c.sorts.length >= Math.min(8, columns.length)" @click="addSort">
              <Plus />添加排序
            </button>
          </div>
          <div class="sort" v-for="(sort, i) in c.sorts" :key="i">
            <select v-model="sort.field" aria-label="排序字段">
              <option
                v-for="f in columns"
                :key="f.id"
                :value="f.id"
                :disabled="c.sorts.some((s) => s !== sort && s.field === f.id)"
              >
                {{ f.label }}
              </option>
            </select>
            <select v-model="sort.desc" aria-label="排序方向">
              <option :value="false">升序</option>
              <option :value="true">降序</option>
            </select>
            <button class="icon-btn" aria-label="删除排序" @click="c.sorts.splice(i, 1)"><X /></button>
          </div>
        </template>
      </template>
      <label v-if="!fixed" class="divider"
        >文件名
        <span class="filename"><input v-model="c.filename" maxlength="80" aria-label="文件名" />.xlsx</span>
      </label>
      <details v-if="!ledger && !fixed">
        <summary>文件设置</summary>
        <template v-if="c.output">
          <label v-if="c.title"
            >表格标题<input v-model="c.output.heading" maxlength="100" :placeholder="c.filename"
          /></label>
          <label class="inline"><input type="checkbox" v-model="c.output.numbered" />显示序号</label>
          <label v-if="temporal" class="inline"><input type="checkbox" v-model="c.output.period" />显示统计周期</label>
          <label class="inline"><input type="checkbox" v-model="c.output.freeze" />冻结表头</label>
          <label class="inline"><input type="checkbox" v-model="c.output.autoWidth" />自动调整列宽</label>
          <label v-if="splitAllowed" class="inline"><input type="checkbox" v-model="c.output.split" />按年级分表</label>
          <label
            >打印方向<select v-model="c.output.orientation">
              <option value="auto">自动</option>
              <option value="portrait">纵向</option>
              <option value="landscape">横向</option>
            </select></label
          >
        </template>
        <label class="inline"><input type="checkbox" v-model="c.title" />显示标题</label>
        <label class="inline"><input type="checkbox" v-model="c.timestamp" />显示导出时间</label>
        <label class="inline" v-if="selected.some((f) => f.additive)"
          ><input type="checkbox" v-model="c.totals" />显示合计行</label
        >
      </details>
      <div class="bar" v-if="!fixed">
        <button v-if="!readOnly && preset.id" data-button-kind="entry" @click="saveDialog(true)">
          <Save />更新模板
        </button>
        <button v-if="!readOnly" data-button-kind="entry" @click="saveDialog(false)">
          {{ preset.id ? "另存为" : "保存为模板" }}
        </button>
      </div>
    </div>
    <section class="stack result" tabindex="-1" aria-label="结果预览">
      <div class="bar result-toolbar">
        <h3>
          结果预览 <small v-if="sheet">· {{ sheet.totalRows }} 行</small>
        </h3>
        <div class="export-actions">
          <button v-if="c.source === 'logs' || error" data-button-kind="entry" :disabled="busy" @click="run(false)">
            <ScanSearch />生成预览
          </button>
          <template v-if="periodKind === 'week' && sheet">
            <button data-button-kind="entry" @click="scheduleOutput(sheet, false)">导出图片</button>
            <button data-button-kind="entry" @click="scheduleOutput(sheet, true)">打印</button>
          </template>
          <button data-button-kind="action" :disabled="busy || (!preview && c.source !== 'logs')" @click="run(true)">
            <Download />导出 Excel
          </button>
        </div>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
      <div v-if="sheets.length > 1" class="tabs">
        <button v-for="(s, i) in sheets" :key="i" data-button-kind="entry" :aria-pressed="tab === i" @click="tab = i">
          {{ s.name }}
        </button>
      </div>
      <small v-if="sheet?.note">{{ sheet.note }}</small>
      <template v-if="sheet && sheet.rows.length">
        <small v-if="sheet.totalRows > sheet.rows.length"
          >仅展示前 {{ sheet.rows.length }} 行，导出与合计包含全部结果。</small
        >
        <div class="grid-scroll" tabindex="0" aria-label="导出结果，可横向滚动">
          <table>
            <thead>
              <tr v-if="sheet.bands.length">
                <th v-for="(band, i) in bands" :key="i" :colspan="band.span">{{ band.text }}</th>
              </tr>
              <tr>
                <th v-for="(col, i) in sheet.headers" :key="i">{{ col }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, i) in sliced(sheet.rows, page)" :key="i">
                <td
                  v-for="(cell, j) in row"
                  :key="j"
                  :class="{
                    pass: ['通过', '全部通过'].includes(String(cell)),
                    miss: ['未通过', '均未通过'].includes(String(cell)),
                    partial: cell === '部分通过',
                  }"
                >
                  {{ cell ?? "" }}
                </td>
              </tr>
            </tbody>
            <tfoot v-if="sheet.totals.length">
              <tr>
                <th v-for="(cell, i) in sheet.totals" :key="i">{{ cell }}</th>
              </tr>
            </tfoot>
          </table>
        </div>
        <Pager v-model="page" :total="sheet.rows.length" :size="10" />
      </template>
      <div v-else class="placeholder">
        <FileSpreadsheet aria-hidden="true" />
        <p>
          {{
            busy
              ? "正在生成报表…"
              : preview
                ? "当前条件下没有数据"
                : c.source === "logs"
                  ? "请验证身份后查看日志。"
                  : error
                    ? "请检查导出条件"
                    : "正在更新预览…"
          }}
        </p>
      </div>
    </section>
    <Confirm
      v-if="saving"
      :title="overwrite ? '更新模板' : '保存为模板'"
      :error="saveError"
      action="保存"
      :disabled="busy"
      @confirm="submit"
      @close="
        saving = false;
        schedule();
      "
    >
      <label v-if="c.output"
        >所属分类<select v-model="saveCategory">
          <option
            v-for="(name, id) in categories"
            :key="id"
            :value="id"
            :disabled="id === 'logs' && !options.layouts.some((l) => l.source === 'logs')"
          >
            {{ name }}
          </option>
        </select></label
      >
      <label>模板名称<input v-model="saveName" maxlength="50" /></label>
      <label
        >可见范围<select aria-label="可见范围" v-model="shared" :disabled="overwrite || c.source === 'logs'">
          <option :value="false">个人 · 仅自己可见</option>
          <option :value="true">协会 · 会长和管理员共享</option>
        </select></label
      >
      <p>仅保存配置。相对日期将在每次使用时重新计算。</p>
    </Confirm>
  </div>
</template>
<style scoped>
.export-workspace {
  display: grid;
  grid-template-columns: minmax(310px, 36%) minmax(0, 1fr);
  padding: 4px 0 12px;
}
.export-workspace .config {
  padding-right: var(--pad);
  gap: 10px;
  border-right: 1px solid var(--soft-line);
  min-width: 0;
}
.export-workspace .divider {
  border-top: 1px solid var(--soft-line);
  padding-top: 12px;
  margin-top: 4px;
}
.columns {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 2px 8px;
}
.columns .inline {
  min-height: 32px;
  cursor: pointer;
  flex-wrap: nowrap;
}
.columns input {
  flex: none;
}
.filename {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--theme-muted);
}
.filename input {
  flex: 1;
}
.export-actions {
  display: flex;
  gap: 8px;
}
.export-actions button {
  padding-inline: 12px;
}
.result {
  min-width: 0;
  padding-left: var(--pad);
  outline: none;
  align-self: start;
  position: sticky;
  top: 86px;
  scroll-margin-top: 86px;
}
.result .grid-scroll {
  padding: 0;
  margin: 0;
}
.placeholder {
  min-height: 208px;
  display: grid;
  align-content: center;
  justify-items: center;
  gap: 12px;
  text-align: center;
}
.placeholder svg {
  width: 46px;
  height: 46px;
  color: var(--theme-accent);
  stroke-width: 1.4;
  opacity: 0.65;
}
@container workspace (max-width: 800px) {
  .export-workspace {
    grid-template-columns: minmax(0, 1fr);
  }
  .export-workspace .config {
    border: none;
    padding-right: 0;
  }
  .export-actions {
    flex: 1 0 100%;
  }
  .result-toolbar h3 {
    order: 1;
  }
  .export-actions button {
    flex: 1;
    padding-inline: 4px;
  }
  .result {
    position: static;
    border-top: 1px solid var(--soft-line);
    margin-top: 18px;
    padding: 18px 0 0;
  }
  .placeholder {
    min-height: 86px;
  }
  .columns .inline {
    min-height: 42px;
  }
}
summary {
  cursor: pointer;
  padding: 7px 0;
  font-weight: 550;
  font-size: 14px;
}
.config .bar {
  justify-content: space-between;
}
.order-row,
.sort {
  display: grid;
  gap: 5px;
  align-items: center;
  margin: 6px 0;
  grid-template-columns: auto minmax(0, 1fr) auto auto auto;
}
.order-row span {
  cursor: grab;
  color: var(--theme-muted);
}
.order-row svg {
  width: 16px;
  height: 16px;
}
.sort {
  grid-template-columns: minmax(0, 1fr) minmax(82px, 0.6fr) auto;
}
.more {
  align-self: start;
}
.export-workspace.fixed {
  grid-template-columns: minmax(0, 1fr);
  gap: 18px;
}
.export-workspace.fixed .config {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(190px, 100%), 1fr));
  align-items: end;
  gap: 14px;
  border: 0;
  padding: 0;
}
.export-workspace.fixed .result {
  position: static;
  border-top: 1px solid var(--soft-line);
  padding: 18px 0 0;
  margin: 0;
  min-width: 0;
}
.fixed .config:empty {
  display: none;
}
.fixed .config small {
  grid-column: 1/-1;
}
.tabs {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.tabs button[aria-pressed="true"] {
  background: var(--theme-tint);
  color: var(--theme-accent);
}
.result .grid-scroll td {
  white-space: pre;
  word-break: normal;
  overflow-wrap: normal;
}
.result .grid-scroll thead tr:first-child:not(:last-child) th {
  text-align: center;
  border-bottom: 1px solid var(--soft-line);
}
.result .grid-scroll th,
.result .grid-scroll td {
  padding: 11px 14px;
}
.result .grid-scroll {
  max-width: 100%;
  overflow: auto;
}
.fixed .config .link {
  justify-self: start;
  min-height: 42px;
}
.fixed .config > small {
  order: 1;
}
.fixed .config:empty + .result {
  border: 0;
  padding-top: 0;
}
.result th {
  white-space: nowrap;
}
.result .pass {
  background: #e6f5ec;
  color: #236944;
}
.result .miss {
  background: #fbeaed;
  color: #973e4b;
}
.result .partial {
  background: #fff1d9;
  color: #865215;
}
.date-anchor {
  display: flex;
  align-items: end;
  gap: 10px;
  min-width: 0;
  grid-column: span 2;
}
.date-anchor label {
  flex: 1;
  min-width: 0;
}
.date-anchor .link {
  white-space: nowrap;
  flex: none;
}
@container workspace (max-width:550px) {
  .date-anchor {
    grid-column: 1/-1;
  }
}
.toggle-config {
  display: none;
}
@container workspace (max-width:800px) {
  .toggle-config {
    display: flex;
    margin-bottom: 12px;
  }
  .export-workspace .config.collapsed {
    display: none;
  }
  .export-actions {
    flex-wrap: wrap;
  }
  .result {
    min-width: 0;
  }
}
</style>
