<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, shallowRef } from "vue";
import { ArrowDownToLine, CircleCheck, History, RefreshCw, RotateCcw, ShieldCheck, Upload } from "@lucide/vue";
import { accountApi } from "../api/access";
import { ApiError, type Client } from "../api/client";
import Confirm from "../ui/Confirm.vue";
import { message, stamp } from "../ui/work";

type Preview = { id: string; version: string; size: number; notes: string };
type Overview = {
  current: {
    version: string; revision: string; previousVersion: string | null; notes: string;
    configured: boolean; recovered: boolean;
    history: { time: number; version: string; rollback: boolean; notes: string }[];
  };
  github: { checking: boolean; time: number; error: string | null; available: Preview | null };
  daily: boolean;
};
const { client } = defineProps<{ client: Client }>();
const endpoint = "maintenance/updates";
const overview = shallowRef<Overview>();
const current = computed(() => overview.value?.current);
const remote = computed(() => overview.value?.github);
const input = ref<HTMLInputElement>();
const busy = ref(false), error = ref(""), result = ref("");
const checking = computed(() => !!remote.value?.checking);
const request = shallowRef<{ revision: string; version: string; update?: Preview; file?: File }>();
const password = ref(""), problem = ref("");
let timer: number | undefined;
let disposed = false;

async function load(check = false) {
  if (busy.value || disposed) return;
  clearTimeout(timer);
  busy.value = true;
  error.value = result.value = "";
  try {
    overview.value = await client<Overview>(endpoint + (check ? "/check" : ""), check ? { method: "POST", body: {} } : {});
    if (checking.value && !disposed) timer = window.setTimeout(() => load(), 1500);
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
onUnmounted(() => { disposed = true; clearTimeout(timer); });

function confirm(update?: Preview, file?: File) {
  const status = current.value;
  const version = update?.version ?? status?.previousVersion;
  if (!status || !version || !status.configured) return;
  request.value = { revision: status.revision, version, update, file };
  password.value = problem.value = error.value = result.value = "";
}
function close() {
  if (busy.value) return;
  request.value = undefined;
  password.value = problem.value = "";
}
async function selectFile() {
  const file = input.value?.files?.[0];
  if (!file || busy.value) return;
  input.value!.value = "";
  if (!file.size || file.size > 8 * 1024 * 1024 || !/\.zip$/i.test(file.name)) {
    error.value = "请选择不超过 8 MB 的前端更新 ZIP 包。";
    return;
  }
  busy.value = true;
  error.value = result.value = "";
  try {
    const body = new FormData();
    body.append("file", file);
    confirm(await client<Preview>(endpoint + "/preview", { method: "POST", body }), file);
  } catch (e) {
    error.value = e instanceof ApiError && e.status === 400 ? "更新包签名、兼容性或文件校验失败，请核对发布包。"
      : e instanceof ApiError && e.status === 409 ? "无法安装，请核对更新公钥和前端版本。" : message(e);
  } finally {
    busy.value = false;
  }
}
async function apply() {
  const plan = request.value;
  if (!plan || busy.value || !password.value) return;
  busy.value = true;
  problem.value = "";
  let verified = false;
  try {
    await accountApi(client).verify(password.value);
    verified = true;
    const body = new FormData();
    body.append("revision", plan.revision);
    if (plan.update) body.append("id", plan.update.id);
    if (plan.file) body.append("file", plan.file);
    overview.value = await client<Overview>(endpoint + (plan.update ? "/install" : "/rollback"), { method: "POST", body });
    request.value = undefined;
    result.value = "已切换至 " + plan.version + "，刷新页面后使用。";
    window.dispatchEvent(new Event("ca-frontend-updated"));
  } catch (e) {
    if (!verified) problem.value = e instanceof ApiError && e.status === 401 ? "管理员密码不正确，请重试。" : message(e);
    else {
      request.value = undefined;
      error.value = "未能确认切换结果，请重新读取版本并检查备份及操作日志。";
    }
  } finally {
    busy.value = false;
    password.value = "";
  }
}
</script>

<template>
  <section v-if="!current" class="web-card stack">
    <p role="status">{{ error || "正在读取软件版本…" }}</p>
    <button v-if="error" class="link" @click="load()">重新读取</button>
  </section>
  <template v-else>
    <section class="web-card stack update-card">
      <header class="version">
        <img src="/brand/ca-logo-transparent.svg" width="72" height="72" alt="协会会徽" />
        <h2>计算机协会值班管理系统</h2>
        <p>前端版本 {{ current.version }}</p>
      </header>
      <p v-if="current.recovered" class="note warning" role="alert">部分版本文件无法读取，已使用可用版本。请检查更新目录与验签公钥。</p>
      <p v-if="!current.configured" class="note warning">尚未配置有效的更新公钥，安装与回退暂不可用。</p>
      <div v-if="remote?.available" class="note stack">
        <header class="bar"><h3>可更新至 {{ remote.available.version }}</h3><span class="badge good"><ShieldCheck />签名已验证</span></header>
        <p class="notes">{{ remote.available.notes }}</p>
        <button data-button-kind="action" :disabled="busy || !current.configured" @click="confirm(remote.available)">
          <ArrowDownToLine />查看并安装
        </button>
      </div>
      <p v-else-if="checking" class="center" role="status">正在检查 GitHub 正式版本…</p>
      <p v-else-if="remote?.error" class="center" role="alert">{{ remote.error }}</p>
      <p v-else-if="remote?.time" class="center" role="status">暂未发现可用的前端更新</p>
      <div class="actions update-actions">
        <button data-button-kind="action" :disabled="busy || checking" @click="load(true)"><RefreshCw />检查更新</button>
        <button data-button-kind="entry" :disabled="busy || checking || !current.configured" @click="input?.click()"><Upload />上传更新包</button>
        <input ref="input" hidden type="file" accept=".zip" aria-label="前端更新包" @change="selectFile" />
      </div>
      <small v-if="remote?.time" class="center">上次检查 {{ stamp(remote.time) }}</small>
      <p v-if="result" role="status" class="note"><CircleCheck /> {{ result }}</p>
      <div v-if="error" class="bar" role="alert"><p>{{ error }}</p><button class="link" @click="load()">重新读取</button></div>
    </section>
    <section class="web-card stack update-card">
      <h2>更新策略</h2>
      <div class="bar"><span>自动检查 GitHub 正式版本</span><strong>{{ overview?.daily ? "每天一次" : "未开启" }}</strong></div>
      <div class="bar"><span>更新前自动备份</span><strong>始终开启</strong></div>
      <p>仅支持签名的前端 ZIP 包，最大 8 MB。安装需管理员确认，无需重启服务。</p>
    </section>
    <section class="web-card stack update-card">
      <header class="bar">
        <h2><History />更新记录</h2>
        <button v-if="current.previousVersion" data-button-kind="entry" :disabled="busy || checking || !current.configured"
          @click="confirm()"><RotateCcw />回退至 {{ current.previousVersion }}</button>
      </header>
      <p v-if="!current.history.length">暂无前端更新记录</p>
      <article v-for="item in current.history" :key="item.time">
        <div class="bar"><strong>{{ item.rollback ? "回退至" : "安装" }} {{ item.version }}</strong><small>{{ stamp(item.time) }}</small></div>
        <p v-if="item.notes" class="notes">{{ item.notes }}</p>
      </article>
    </section>
    <Confirm v-if="request" :title="(request.update ? '安装前端版本 ' : '回退至前端版本 ') + request.version + '？'"
      :action="busy ? '正在处理…' : request.update ? '确认安装' : '确认回退'" :danger="!request.update"
      :disabled="busy || !password" :error="problem" @close="close" @confirm="apply">
      <template v-if="request.update">
        <p>{{ request.file ? "手动上传" : "GitHub" }} · {{ Math.ceil(request.update.size / 1024) }} KB · 签名已验证</p>
        <p class="notes">{{ request.update.notes }}</p>
      </template>
      <p>切换前将自动创建完整备份。仅替换前端页面，保留现有业务数据。</p>
      <label>管理员密码<input type="password" autocomplete="current-password" v-model="password" :disabled="busy" @keydown.enter.prevent="apply" /></label>
    </Confirm>
  </template>
</template>

<style scoped>
.update-card { width: min(100%, 800px); justify-self: center; }
.version { display: grid; justify-items: center; gap: 6px; text-align: center; padding-top: 12px; }
.version img { border-radius: 20px; box-shadow: var(--shadow); padding: 8px; margin-bottom: 8px; background: white; }
.version h2 { font-size: clamp(18px, 3vw, 22px); }
.center { text-align: center; }
.notes { white-space: pre-line; overflow-wrap: anywhere; }
.update-actions { justify-content: center; }
.update-actions input[hidden] { display: none; }
.update-card article + article { padding-top: 14px; border-top: 1px solid var(--web-hairline); }
@container workspace (max-width: 420px) {
  .update-actions button { flex: 1; }
  .update-card .bar strong { font-size: 13px; }
}
</style>
