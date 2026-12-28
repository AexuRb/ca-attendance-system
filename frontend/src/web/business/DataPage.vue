<script setup lang="ts">
import { computed, nextTick, onMounted, ref, shallowRef, watch } from "vue";
import {
  CalendarDays,
  ChevronLeft,
  ChevronRight,
  Download,
  FileSpreadsheet,
  GraduationCap,
  UsersRound,
} from "@lucide/vue";
import type { Client } from "../api/client";
import { accountApi } from "../api/access";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import { message, requireThat, sliced, useGuard, usePage } from "../ui/work";
import { download, excel, readTable } from "../ui/sheet";
import { serverImport, validateImport, template, type ImportKind } from "./imports";
import { reportGateway } from "./reportGateway";
import type { Options } from "./reports";
import Pager from "../ui/Pager.vue";
import Confirm from "../ui/Confirm.vue";
import ReportHome from "./ReportHome.vue";

const { source, client, verify, readOnly } = defineProps<{
  readOnly?: boolean;
  source?: PreviewKiosks;
  client?: Client;
  verify?: (action: string, next: () => void) => void;
}>();
const emit = defineEmits<{ imported: [] }>();
const gateway = reportGateway(source, client);
const password = ref("");
const challenge = shallowRef<() => void>();
const verifyError = ref("");
const verifying = ref(false);
function verifyExport(action: string, next: () => void) {
  if (source) return source.workspace.verify(action, next);
  if (verify) return verify(action, next);
  verifyError.value = password.value = "";
  challenge.value = next;
}
async function confirmIdentity() {
  if (!client || verifying.value) return;
  verifying.value = true;
  try {
    await accountApi(client).verify(password.value);
    const run = challenge.value;
    challenge.value = undefined;
    run?.();
  } catch (e) {
    verifyError.value = message(e);
  } finally {
    verifying.value = false;
    password.value = "";
  }
}
const options = shallowRef<Options>();
const loadError = ref("");
async function load() {
  loadError.value = "";
  try {
    options.value = await gateway.options();
  } catch (e) {
    loadError.value = message(e);
  }
}
onMounted(load);
const catalog = { members: { icon: UsersRound }, schedule: { icon: CalendarDays }, training: { icon: GraduationCap } };
const imports = {
  members: {
    label: "成员名册",
    hint: "批量新增或更新成员资料",
    rule: "按学号更新基础资料。选填项留空保留原值，已有角色、密码和状态不变。",
  },
  schedule: {
    label: "固定排班",
    hint: "设置每周固定值班人员",
    rule: "同一星期、同一时段的名单会整组替换，未涉及的组保持不变。",
  },
  training: {
    label: "培训参与名单",
    hint: "为指定场次登记参与人员与时长",
    rule: "姓名必填，重名请填写学号。时长留空采用场次默认值，已有记录会更新。",
  },
};
const importKeys = Object.keys(imports) as ImportKind[];
const importing = ref(!readOnly);
const kind = ref<ImportKind>();
const title = computed(() => (kind.value ? imports[kind.value].label : ""));
const heading = ref<HTMLElement>();
const modeSwitch = ref<HTMLElement>();
const session = ref(0);
const courses = computed(() =>
  (options.value?.sessions ?? []).filter((s) => ["PLANNED", "COMPLETED"].includes(s.status)),
);
const file = ref<File>();
const fileKey = ref(0);
const ready = shallowRef<ReturnType<typeof validateImport>>();
const page = usePage(ready);
const confirm = ref(false);
const busy = ref(false);
const error = ref("");
const completed = ref("");
const templateDialog = ref(false);
const { guard, leaving, answer } = useGuard(() => !!file.value);
defineExpose({ guard });

function resetFile() {
  file.value = undefined;
  fileKey.value++;
  ready.value = undefined;
  completed.value = error.value = "";
}
function openMode(isImport: boolean) {
  if (importing.value === isImport) return;
  guard(() => {
    importing.value = isImport;
    kind.value = undefined;
    session.value = 0;
    resetFile();
  });
}
function back() {
  guard(() => {
    kind.value = undefined;
    session.value = 0;
    resetFile();
  });
}
watch(title, async () => {
  await nextTick();
  (heading.value ?? modeSwitch.value?.querySelector<HTMLButtonElement>('[aria-pressed="true"]'))?.focus();
});
async function downloadTemplate(key: ImportKind) {
  if (key === "training" && !courses.value.some((c) => c.id === session.value)) {
    templateDialog.value = true;
    return;
  }
  try {
    const name = imports[key].label + "导入模板";
    if (gateway.api) download(name + ".xlsx", await gateway.api.template(key, session.value));
    else excel(name, template(source!, key));
  } catch (e) {
    error.value = message(e);
    return;
  }
  if (templateDialog.value) {
    templateDialog.value = false;
    kind.value = key;
  }
}
function changeSession(event: Event) {
  const control = event.target as HTMLSelectElement;
  const next = Number(control.value);
  control.value = String(session.value);
  guard(() => {
    session.value = next;
    resetFile();
  });
}
function selectFile(e: Event) {
  const selected = (e.target as HTMLInputElement).files?.[0];
  if (!selected) return;
  file.value = selected;
  ready.value = undefined;
  completed.value = error.value = "";
}
async function validate() {
  const current = file.value;
  const target = kind.value;
  if (!current || !target) return;
  ready.value = undefined;
  error.value = "";
  busy.value = true;
  try {
    const checked = gateway.api
      ? await serverImport(gateway.api, target, current, session.value)
      : validateImport(source!, target, await readTable(current, target === "members" ? 3000 : 1000), session.value);
    if (file.value === current) ready.value = checked;
  } catch (e) {
    if (file.value === current)
      error.value = message(e).startsWith("暂时") ? "无法读取工作簿，请检查格式后重试。" : message(e);
  } finally {
    busy.value = false;
  }
}
const summary = computed(() => {
  const rows = ready.value?.results ?? [];
  const count = (re: RegExp) => rows.filter((r) => !r.invalid && re.test(r.action)).length;
  return (
    "新增 " +
    count(/^新/) +
    " · 更新 " +
    count(/^(更新|整组)/) +
    " · 跳过 " +
    count(/^跳过/) +
    " · 错误 " +
    (ready.value?.errors.length ?? 0)
  );
});
async function commit() {
  if (busy.value) return;
  busy.value = true;
  try {
    requireThat(ready.value && kind.value, "请先校验文件。");
    const task = ready.value;
    const target = kind.value;
    await task.apply();
    if (client) emit("imported");
    if (ready.value !== task || kind.value !== target) return;
    const count = task.results.filter((r) => r.action !== "跳过管理员").length;
    resetFile();
    completed.value = imports[kind.value].label + "已导入 " + count + " 行。";
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
    confirm.value = false;
  }
}
</script>

<template>
  <div class="work data-center">
    <section class="web-card data-panel">
      <nav v-if="!readOnly" ref="modeSwitch" class="segment" aria-label="数据操作">
        <button :aria-pressed="importing" @click="openMode(true)">数据导入</button>
        <button :aria-pressed="!importing" @click="openMode(false)">数据导出</button>
      </nav>
      <p v-if="loadError" role="alert">{{ loadError }} <button class="link" @click="load">重试</button></p>
      <p v-else-if="!options" role="status">正在加载数据配置…</p>
      <p v-if="!kind && error" role="alert">{{ error }}</p>
      <header v-if="title" class="task-heading">
        <button class="back" aria-label="返回上一级" title="返回上一级" @click="back"><ChevronLeft /></button>
        <h2 ref="heading" tabindex="-1">{{ title }}</h2>
        <button
          v-if="kind && kind !== 'training'"
          data-button-kind="entry"
          class="task-template"
          @click="downloadTemplate(kind)"
        >
          <Download />下载模板
        </button>
      </header>

      <div v-if="options && importing && !kind" class="catalog">
        <div v-for="key in importKeys" :key="key" class="catalog-row">
          <button class="choose" :aria-label="imports[key].label" @click="kind = key">
            <span class="symbol" :class="key"><component :is="catalog[key].icon" /></span>
            <span
              ><strong>{{ imports[key].label }}</strong
              ><small>{{ imports[key].hint }}</small></span
            >
            <ChevronRight />
          </button>
          <button
            class="template-link"
            :aria-label="'下载' + imports[key].label + '模板'"
            @click="downloadTemplate(key)"
          >
            <Download />下载模板
          </button>
        </div>
      </div>
      <ReportHome
        :read-only="readOnly"
        v-else-if="!importing && options"
        :options="options"
        :gateway="gateway"
        :verify="verifyExport"
      />
      <div v-else-if="kind" class="stack import-task">
        <div v-if="kind === 'training'" class="bar">
          <select aria-label="目标场次" :value="session" @change="changeSession">
            <option value="0">选择培训场次</option>
            <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.title }} · {{ c.trainingDate }}</option>
          </select>
          <button data-button-kind="entry" :disabled="!session" @click="downloadTemplate(kind)">
            <Download />下载模板
          </button>
        </div>
        <p v-if="kind === 'training' && !courses.length" role="status">暂无可登记的培训场次。</p>
        <p>{{ imports[kind].rule }}</p>
        <div class="file-row">
          <label class="file-picker">
            <FileSpreadsheet aria-hidden="true" />
            <span :title="file?.name">{{ file?.name || "选择工作簿" }}</span>
            <input
              :key="fileKey"
              type="file"
              accept=".xlsx"
              aria-label="选择工作簿"
              :disabled="busy || (kind === 'training' && !session)"
              @change="selectFile"
            />
          </label>
          <button data-button-kind="action" :disabled="busy || !file" @click="validate">
            {{ busy ? "正在校验…" : "校验文件" }}
          </button>
        </div>
        <small
          ><span v-if="source">仅供本机内存预览，请使用虚构数据。</span>支持 .xlsx，首张表限
          {{ kind === "members" ? 3000 : 1000 }} 行、5 MB。</small
        >
        <p v-if="completed" role="status">{{ completed }}</p>
        <p v-if="error" role="alert">{{ error }}</p>
        <template v-if="ready">
          <p>{{ summary }}</p>
          <div class="bar">
            <h3>导入预览 · {{ ready.results.length }} 行</h3>
            <button
              data-button-kind="action"
              :disabled="!!ready.errors.length || ready.results.every((r) => r.action === '跳过管理员')"
              @click="confirm = true"
            >
              确认导入
            </button>
          </div>
          <p v-if="ready.errors.length" role="alert">
            {{ ready.errors.length }} 行错误，请修正后重新校验。整批未写入。
          </p>
          <div class="grid-scroll">
            <table>
              <thead>
                <tr>
                  <th>序号</th>
                  <th>内容</th>
                  <th>校验结果</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="r in sliced(ready.results, page)" :key="r.index">
                  <td>{{ r.index }}</td>
                  <td>{{ r.label }}</td>
                  <td :class="{ danger: r.invalid }">{{ r.action }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <Pager v-model="page" :total="ready.results.length" :size="10" />
        </template>
      </div>
    </section>
    <Confirm
      v-if="challenge"
      title="重新验证身份"
      action="继续"
      :error="verifyError"
      :disabled="!password || verifying"
      @close="
        challenge = undefined;
        password = '';
      "
      @confirm="confirmIdentity"
    >
      <label>当前密码<input type="password" autocomplete="current-password" v-model="password" /></label>
    </Confirm>
    <Confirm
      v-if="templateDialog"
      :error="error"
      title="选择培训场次"
      action="下载模板"
      :disabled="!session"
      @close="
        templateDialog = false;
        session = 0;
      "
      @confirm="downloadTemplate('training')"
    >
      <select v-model="session" aria-label="目标场次">
        <option :value="0">选择培训场次</option>
        <option v-for="c in courses" :key="c.id" :value="c.id">{{ c.title }} · {{ c.trainingDate }}</option>
      </select>
      <p v-if="!courses.length">暂无可登记的培训场次。</p>
    </Confirm>
    <Confirm
      v-if="confirm && ready && kind"
      title="确认导入？"
      action="导入"
      :disabled="busy"
      danger
      @close="confirm = false"
      @confirm="commit"
    >
      <p>{{ imports[kind].label }} · {{ ready.results.length }} 行。{{ imports[kind].rule }}</p>
      <p v-if="session">目标场次　{{ courses.find((c) => c.id === session)?.title }}</p>
      <p>{{ summary }}</p>
      <p v-if="source">刷新页面后所有预览更改将重置。</p>
    </Confirm>
    <Confirm
      v-if="leaving"
      title="放弃当前导入任务？"
      action="放弃并继续"
      danger
      @close="answer(false)"
      @confirm="answer(true)"
    >
      <p>已选工作簿和校验结果将被清除，原始文件不受影响。</p>
    </Confirm>
  </div>
</template>

<style scoped>
.data-center .data-panel {
  padding-block: 18px 10px;
  min-width: 0;
}
.data-center .segment {
  width: min(100%, 320px);
  margin: 0 auto 18px;
  background: color-mix(in srgb, var(--theme-ink) 6%, white);
}
.data-center .segment button {
  flex: 1;
  min-height: 38px;
}
.task-heading,
.catalog-row,
.file-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.task-heading {
  border-top: 1px solid var(--soft-line);
  padding: 14px 0;
}
.task-heading h2 {
  outline: none;
}
.task-heading .task-template {
  margin-left: auto;
}
.task-heading .back,
.catalog-row .symbol {
  display: grid;
  place-items: center;
  flex: none;
  width: 42px;
  height: 42px;
  border-radius: 50%;
  background: var(--web-group);
  color: var(--theme-accent);
}
.task-heading .back:hover {
  background: var(--theme-tint);
}
.catalog-row {
  position: relative;
  border-top: 1px solid var(--soft-line);
}
.catalog-row .choose {
  width: 100%;
  min-width: 0;
  text-align: left;
  justify-content: start;
  padding: 18px 8px;
  gap: 14px;
}
.catalog-row .choose:hover {
  background: var(--web-group);
}
.catalog-row .symbol {
  border-radius: var(--web-inner);
  color: var(--tone, var(--theme-accent));
  background: color-mix(in srgb, currentColor 10%, white);
}
.catalog-row .symbol svg {
  width: 22px;
  height: 22px;
}
.schedule {
  --tone: #b35e17;
}
.training {
  --tone: #7055ad;
}
.attendance {
  --tone: #147961;
}
.repairs {
  --tone: #52687f;
}
.logs {
  --tone: #91526c;
}
.choose > svg {
  margin-left: auto;
  color: var(--theme-muted);
}
.choose strong {
  font-size: 16px;
}
.choose small {
  display: block;
  margin-top: 3px;
}
.catalog-row:has(.template-link) .choose > span:nth-child(2) {
  padding-right: 108px;
}
.catalog-row .template-link {
  position: absolute;
  right: 42px;
  color: var(--theme-accent);
  min-height: 42px;
  padding: 0 10px;
  font-weight: 500;
}
.catalog-row .template-link:hover {
  background: var(--theme-tint);
}
.import-task {
  padding-bottom: 12px;
}
.import-task .bar select {
  flex: 1 1 220px;
}
.file-row {
  flex-wrap: wrap;
}
.file-picker {
  position: relative;
  flex: 1 1 220px;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  min-height: 46px;
  border: 1px dashed var(--theme-line);
  background: var(--web-group);
  color: var(--theme-accent);
  border-radius: var(--ui-radius-control);
}
.file-picker span {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.file-picker input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
  height: 100%;
}
.file-picker:has(input:disabled) {
  opacity: 0.55;
}
.file-picker:focus-within,
.file-picker:hover {
  outline: 2px solid var(--theme-accent);
  outline-offset: 2px;
}
@container workspace (max-width: 580px) {
  .data-center .segment button {
    min-height: 44px;
  }
  .catalog-row .choose {
    padding: 16px 0;
    gap: 10px;
  }
  .catalog-row .template-link {
    right: 24px;
    padding-inline: 4px;
    font-size: 13px;
  }
  .template-link svg {
    display: none;
  }
  .task-heading {
    gap: 8px;
  }
  .task-heading .task-template {
    padding-inline: 8px;
  }
  .task-heading .task-template svg {
    display: none;
  }
  .catalog-row:has(.template-link) .choose > span:nth-child(2) {
    padding-right: 74px;
  }
  .catalog-row .symbol {
    width: 36px;
    height: 36px;
  }
  .choose strong {
    font-size: 15px;
  }
}
@container workspace (max-width: 350px) {
  .catalog-row:has(.template-link) .choose small {
    display: none;
  }
}
</style>
