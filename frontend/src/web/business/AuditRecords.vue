<script setup lang="ts">
import { computed, ref, shallowRef, watch } from "vue";
import { Download, History, RefreshCw } from "@lucide/vue";
import { roleLabel } from "../../app/adminNavigation";
import { useWorkspace } from "../preview/workspace";
import type { Client, Query } from "../api/client";
import { accountApi } from "../api/access";
import { actionName, areaName, auditApi, sessionDuration, settingName, type AuditPage, type AuditRow } from "../api/audit";
import { message } from "../ui/work";
import { download } from "../ui/sheet";
import IconAction from "../ui/IconAction.vue";
import Confirm from "../ui/Confirm.vue";
import RangeFields from "../ui/RangeFields.vue";
import Pager from "../ui/Pager.vue";
import Layer from "../ui/Layer.vue";
import RecordStepper from "../ui/RecordStepper.vue";
import LogRetention from "./LogRetention.vue";

const { client, mine = false, security = false } = defineProps<{ client: Client; mine?: boolean; security?: boolean }>();
const api = auditApi(client);
const w = useWorkspace();
const tabs = { ALL: "全部日志", LOGIN: "登录日志", SECURITY: "安全事件", BUSINESS: "业务操作" };
const outcomes: Record<string, string> = { SUCCESS: "成功", FAILURE: "失败", LIMITED: "受限" };
const devices = ["Windows", "macOS", "iOS", "Android", "Linux", "未知设备"];
const roles = ["ADMIN", "PRESIDENT", "MINISTER", "MEMBER"] as const;
const tab = ref<keyof typeof tabs>(mine ? "LOGIN" : security ? "SECURITY" : "ALL");
const login = computed(() => tab.value === "LOGIN");
const keyword = ref(""),
  action = ref(""),
  role = ref(""),
  result = ref(""),
  device = ref("");
const from = ref(""),
  to = ref("");
const page = ref(1),
  reload = ref(0),
  pending = ref(false),
  error = ref("");
const data = shallowRef<AuditPage>();
const detail = ref<AuditRow>();
const params = computed<Query>(() => ({
  tab: tab.value,
  keyword: keyword.value.trim(),
  from: from.value,
  to: to.value,
  ...(login.value ? { role: role.value, result: result.value, device: device.value } : { action: action.value }),
}));
function changeTab(next: keyof typeof tabs) {
  if (tab.value === next) return;
  action.value = role.value = result.value = device.value = "";
  tab.value = next;
}
watch(
  params,
  () => {
    page.value = 1;
  },
  { flush: "sync" },
);
watch(
  [params, page, reload],
  ([filter, number], previous, onCleanup) => {
    let active = true;
    pending.value = true;
    error.value = "";
    detail.value = undefined;
    const delay = previous[0] && previous[0].keyword !== filter.keyword ? 250 : 0;
    const timer = setTimeout(async () => {
      try {
        const response = await api.page(mine, { ...filter, page: number });
        if (!active) return;
        data.value = response;
        page.value = response.page;
        if (!mine && tab.value === "ALL" && !filter.keyword && !filter.from && !filter.to && !filter.action)
          w.data.logCount = response.total;
      } catch (e) {
        if (active) error.value = message(e);
      } finally {
        if (active) pending.value = false;
      }
    }, delay);
    onCleanup(() => {
      active = false;
      clearTimeout(timer);
    });
  },
  { immediate: true },
);
const exporting = ref(false),
  password = ref(""),
  busy = ref(false),
  exportError = ref("");
function closeExport() {
  if (busy.value) return;
  exporting.value = false;
  password.value = exportError.value = "";
}
async function exportFiltered() {
  if (!data.value || busy.value || !password.value) return;
  busy.value = true;
  try {
    await accountApi(client).verify(password.value);
    download(
      login.value ? "登录日志.xlsx" : "操作日志.xlsx",
      await api.download({
        ...params.value,
        snapshot: data.value.snapshot,
        expected: data.value.total,
      }),
    );
    exporting.value = false;
    reload.value++;
  } catch (e) {
    exportError.value = message(e);
  } finally {
    busy.value = false;
    password.value = "";
  }
}
const duration = computed(() => detail.value && sessionDuration(detail.value, w.data.now));
function reason(row: AuditRow) {
  if (row.action !== "UPDATE_WEB_SETTING") return row.detail;
  return settingName(row.detail || "");
}
function label(row: AuditRow) {
  if (row.action === "UPDATE_WEB_SETTING") return "修改" + reason(row);
  if (row.category === "SECURITY" && row.area === "authentication") return "身份确认失败";
  return actionName(row.action);
}
function formatted(value: string) {
  try {
    return JSON.stringify(JSON.parse(value), null, 2);
  } catch {
    return value;
  }
}
</script>
<template>
  <section class="web-card stack audit" :class="{ personal: mine }">
    <header class="bar">
      <h2>
        <History />{{ mine ? "登录历史" : "审计记录"
        }}<small v-if="data && !pending && !error">{{ data.total }} 条</small>
      </h2>
      <div class="actions">
        <button type="button" class="icon-btn" aria-label="刷新日志" :disabled="pending" @click="reload++">
          <RefreshCw />
        </button>
        <template v-if="!mine">
          <LogRetention @saved="reload++" />
          <button data-button-kind="action" :disabled="pending || !!error || !data?.total" @click="exporting = true">
            <Download />导出日志
          </button>
        </template>
      </div>
    </header>
    <div v-if="!mine" class="segment">
      <button v-for="(name, key) in tabs" :key="key" :aria-pressed="tab === key" @click="changeTab(key)">
        {{ name }}
      </button>
    </div>
    <div class="tools">
      <template v-if="!mine">
        <input type="search" v-model="keyword" aria-label="搜索日志" placeholder="操作名称、姓名、学号、IP 或详情" />
        <template v-if="login">
          <select v-model="role" aria-label="登录身份">
            <option value="">全部身份</option>
            <option v-for="r in roles" :key="r" :value="r">{{ roleLabel(r) }}</option>
          </select>
          <select v-model="result" aria-label="登录结果">
            <option value="">全部结果</option>
            <option v-for="(name, code) in outcomes" :key="code" :value="code">{{ name }}</option>
          </select>
          <select v-model="device" aria-label="设备类型">
            <option value="">全部设备</option>
            <option v-for="platform in devices" :key="platform">{{ platform }}</option>
          </select>
        </template>
        <select v-else v-model="action" aria-label="操作类型">
          <option value="">全部操作</option>
          <option v-for="code in data?.actions" :key="code" :value="code">{{ actionName(code) }}</option>
        </select>
      </template>
      <RangeFields v-model:from="from" v-model:to="to" />
    </div>
    <p v-if="error" role="alert">{{ error }} <button class="link" @click="reload++">重试</button></p>
    <p v-else-if="pending" class="blank" role="status">正在读取日志…</p>
    <template v-else-if="data?.items.length">
      <div class="grid-scroll record-list">
        <table>
          <thead>
            <tr>
              <th>{{ login ? "登录时间" : "操作时间" }}</th>
              <th v-if="!mine">{{ login ? "登录账号" : "操作人" }}</th>
              <template v-if="login">
                <th v-if="!mine">身份</th>
                <th>设备</th>
                <th v-if="mine">登录 IP</th>
                <th>结果</th>
                <th>会话状态</th>
              </template>
              <template v-else
                ><th>模块</th>
                <th>操作</th>
                <th>结果</th></template
              >
              <th>详情</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in data.items" :key="row.id">
              <td class="primary-cell">{{ row.time }}</td>
              <td v-if="!mine" data-field="账号">
                {{ row.actor || (row.account ? "未关联账号" : "系统") }}
                <small class="account" v-if="row.account">{{ row.account }}</small>
              </td>
              <template v-if="login">
                <td v-if="!mine" data-field="身份">{{ row.role ? roleLabel(row.role) : "—" }}</td>
                <td data-field="设备">{{ row.device }}</td>
                <td v-if="mine" data-field="登录 IP">{{ row.ip || "—" }}</td>
              </template>
              <template v-else>
                <td data-field="模块">{{ areaName(row.area) }}</td>
                <td data-field="操作">{{ label(row) }}</td>
              </template>
              <td data-field="结果">
                <span
                  v-if="row.result"
                  class="badge"
                  :class="{
                    good: row.result === 'SUCCESS',
                    warn: row.result === 'LIMITED',
                    failure: row.result === 'FAILURE',
                  }"
                >
                  {{ outcomes[row.result] }}
                </span>
                <span v-else>已记录</span>
              </td>
              <td v-if="login" data-field="会话状态" :class="{ online: row.state === '在线' }">
                {{ row.current ? "当前设备" : row.state || "—" }}
              </td>
              <td class="row-action"><IconAction label="查看" @click="detail = row" /></td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
    <p v-else class="blank">{{ mine ? "暂无登录历史" : "暂无符合条件的记录" }}</p>
    <Pager v-if="data && !error" v-model="page" :total="data.total" :size="10" />
    <Layer
      v-if="detail && data"
      drawer
      :title="detail.category === 'LOGIN' ? '登录详情' : '操作详情'"
      @close="detail = undefined"
    >
      <RecordStepper :rows="data.items" :current="detail" @choose="detail = $event" />
      <h3>{{ label(detail) }}</h3>
      <p>{{ detail.time }}　{{ detail.actor }} {{ detail.account }}</p>
      <p v-if="detail.detail && reason(detail) !== label(detail)">{{ reason(detail) }}</p>
      <dl class="audit-info" v-if="detail.category === 'LOGIN' || detail.area === 'verification'">
        <dt>身份</dt>
        <dd>{{ detail.role ? roleLabel(detail.role) : "未记录" }}</dd>
        <dt>设备</dt>
        <dd>{{ detail.device }}</dd>
        <dt>登录 IP</dt>
        <dd>{{ detail.ip || "未记录" }}</dd>
        <template v-if="detail.result === 'SUCCESS'">
          <dt>会话状态</dt>
          <dd>{{ detail.state || "未记录" }}{{ detail.current ? " · 当前设备" : "" }}</dd>
          <dt>结束时间</dt>
          <dd>{{ detail.ended || "—" }}</dd>
          <dt>持续时间</dt>
          <dd>{{ duration || "—" }}</dd>
          <dt>结束原因</dt>
          <dd>{{ detail.endReason || "—" }}</dd>
        </template>
      </dl>
      <p v-else>{{ areaName(detail.area) }}{{ detail.targetId ? " #" + detail.targetId : "" }}</p>
      <template v-if="detail.before"
        ><h3>修改前</h3>
        <pre>{{ formatted(detail.before) }}</pre>
      </template>
      <template v-if="detail.after"
        ><h3>修改后</h3>
        <pre>{{ formatted(detail.after) }}</pre>
      </template>
    </Layer>
    <Confirm
      v-if="exporting && data"
      :title="login ? '导出登录日志' : '导出操作日志'"
      action="确认导出"
      :disabled="busy || !password"
      :error="exportError"
      @close="closeExport"
      @confirm="exportFiltered"
    >
      <p v-if="login">将导出全部 {{ data.total }} 条登录记录，包含账号、设备、完整 IP 地址及会话信息。</p>
      <p v-else>将导出全部 {{ data.total }} 条筛选结果，包含修改前后的数据。</p>
      <label>管理员密码<input type="password" autocomplete="current-password" v-model="password" /></label>
    </Confirm>
  </section>
</template>
<style scoped>
.audit.personal {
  grid-column: 1/-1;
}
.audit .account {
  display: block;
}
.audit .online {
  color: var(--theme-accent);
  font-weight: 600;
}
.audit .failure {
  background: var(--ui-danger-bg);
  color: var(--ui-danger);
}
.audit-info {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 14px 22px;
  margin: 0;
}
.audit-info dt {
  color: var(--theme-muted);
}
.audit-info dd {
  margin: 0;
  overflow-wrap: anywhere;
}
pre {
  margin: 0;
  padding: 14px;
  background: var(--web-group);
  border-radius: var(--web-inner);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
