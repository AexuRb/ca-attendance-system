<script setup lang="ts">
import { operationsApi } from "../api/operations";
import { accountApi } from "../api/access";
import { peopleApi } from "../api/people";
import IconAction from "../ui/IconAction.vue";
import { computed, ref } from "vue";
import { ShieldCheck } from "@lucide/vue";
import { useWorkspace } from "../preview/workspace";
import { message, requireThat, useGuard, stamp } from "../ui/work";
import type { Archives } from "../preview/operations";
import SoftwareUpdates from "./SoftwareUpdates.vue";
import OnlineList from "./OnlineList.vue";
import Confirm from "../ui/Confirm.vue";
const { backups } = defineProps<{ backups?: Archives }>();
const w = useWorkspace(),
  d = w.data;
const api = w.server && operationsApi(w.server);
const metrics = ref<Awaited<ReturnType<ReturnType<typeof operationsApi>["runtime"]>>>();
const revision = ref(""),
  password = ref(""),
  busy = ref(false),
  loadError = ref("");
const mb = (bytes: number) => (bytes / 1048576).toFixed(1) + " MB";
const actualMetrics = computed(() => {
  const row = metrics.value;
  if (!row) return [];
  return [
    ["Java 堆内存", mb(row.heapUsed) + " / " + mb(row.heapMax)],
    ["磁盘可用", mb(row.diskAvailable) + " / " + mb(row.diskTotal)],
    ["数据库", "V" + row.schemaVersion + " · " + mb(row.databaseBytes)],
    ["WAL", mb(row.walBytes)],
    ["连接获取次数", row.pool.acquired],
    ["排队请求", row.gate.queued],
    ["最长等待", row.gate.longestWaitMillis + " ms"],
    ["请求超时", row.gate.timeouts],
  ];
});
const started = performance.timeOrigin;
const runtime = computed(() => Math.max(0, Math.floor((d.now - started) / 60000)));
const sampleMetrics = [
  ["Java 堆内存", "128 / 512 MB"],
  ["磁盘可用", "26 / 40 GB"],
  ["数据库", "V14 · 8 MB"],
  ["WAL", "32 KB"],
  ["连接池", "1 / 8"],
  ["排队请求", "0"],
  ["最长等待", "12 ms"],
  ["请求超时", "0"],
];
const tabs = ["运行状况", "维护策略", "会话管理", "锁定账号"];
const updates = !!w.server && w.who().role === "ADMIN";
if (updates) tabs.push("软件更新");
const tab = ref(0),
  draft = ref({ ...d.policy }),
  error = ref(""),
  confirm = ref(""),
  checked = ref("");
const dirty = computed(() => JSON.stringify(draft.value) !== JSON.stringify(d.policy));
const { leaving, guard, answer } = useGuard(() => dirty.value);
defineExpose({ guard });
async function load() {
  if (!api) return;
  loadError.value = "";
  try {
    const [policy, stats, locks] = await Promise.all([api.policy(), api.runtime(), api.locks()]);
    revision.value = policy.revision;
    draft.value = { ...policy.value };
    d.policy = { ...policy.value };
    metrics.value = stats;
    for (const person of d.members) person.locked = locks.some((lock) => lock.userId === person.id);
  } catch (e) {
    loadError.value = message(e);
  }
}
function openSecurityEvents() {
  guard(() => {
    d.openSecurityEvents = true;
    w.navigate("LOGS");
  });
}
void load();
async function inspect() {
  if (api) {
    if (busy.value) return;
    busy.value = true;
    try {
      const result = await api.integrity();
      checked.value =
        stamp() +
        " · 数据库完整性" +
        (result.database ? "正常" : "异常") +
        "，外键" +
        (result.foreignKeys ? "正常" : "异常");
    } catch (e) {
      checked.value = message(e);
    } finally {
      busy.value = false;
    }
    return;
  }
  w.admin();
  const ids = new Set(d.members.map((m) => m.id));
  const issues =
    d.duties.filter((r) => !ids.has(r.userId)).length +
    d.shifts.flatMap((s) => s.people).filter((id) => !ids.has(id)).length +
    d.sessions.flatMap((s) => s.roster).filter((p) => p.userId && !ids.has(p.userId)).length;
  checked.value = stamp() + " · 预览数据中发现 " + issues + " 处失效成员引用。";
}
async function save() {
  if (busy.value) return;
  busy.value = true;
  try {
    w.admin();
    if (api && w.server) {
      await accountApi(w.server).verify(password.value);
      if (confirm.value) {
        const m = d.members.find((m) => m.studentNo === confirm.value && m.locked);
        requireThat(m, "锁定状态已变化。");
        await peopleApi(w.server).unlock(m.id);
      } else {
        const saved = await api.update({ revision: revision.value, value: { ...draft.value } });
        revision.value = saved.revision;
        d.policy = { ...saved.value };
        draft.value = { ...saved.value };
      }
      w.notify(confirm.value ? "已解除锁定" : "维护策略已保存");
      await w.refresh();
      await load();
    } else if (confirm.value) {
      const m = d.members.find((m) => m.studentNo === confirm.value && m.locked);
      requireThat(m, "锁定状态已变化。");
      m.locked = false;
      m.revision++;
      w.saved("账号安全", "解除锁定", m.name);
    } else {
      const p = draft.value;
      requireThat(!p.enabled || p.message.trim(), "开启维护时请填写提示。");
      requireThat(p.logDays === 0 || p.logDays >= 30, "日志清理至少保留 30 天，填 0 关闭。");
      w.audit("系统维护", "修改维护策略", p.message, w.who().name, JSON.stringify(d.policy), JSON.stringify(p));
      d.policy = { ...p };
      w.notify("维护策略已保存");
    }
    prompt.value = false;
    confirm.value = "";
  } catch (e) {
    error.value = message(e);
  } finally {
    busy.value = false;
    password.value = "";
  }
}
const prompt = ref(false);
function ask(id = "") {
  confirm.value = id;
  error.value = "";
  if (api) {
    password.value = "";
    prompt.value = true;
    return;
  }
  w.verify(id ? "解除账号锁定" : "修改维护策略", () => (prompt.value = true));
}
</script>
<template>
  <div v-if="api && (loadError || !metrics)" class="work web-card">
    <p>{{ loadError || "正在读取维护信息…" }}</p>
    <button v-if="loadError" class="link" @click="load">重新读取</button>
  </div>
  <div v-else class="work">
    <div class="segment">
      <button v-for="(t, i) in tabs" :key="i" :aria-pressed="i === tab" @click="guard(() => (tab = i))">
        {{ t }}
      </button>
    </div>
    <section v-if="tab === 0" class="web-card stack">
      <div class="bar">
        <h2>
          <ShieldCheck />
          {{ api ? "系统运行状况" : "本地预览" }}
        </h2>
        <span class="badge" :class="d.policy.enabled ? 'warn' : 'good'">
          {{ d.policy.enabled ? "维护中" : "正常运行" }}
        </span>
      </div>
      <div class="metrics">
        <div class="metric-item">
          在线人数
          <strong>{{
            metrics?.onlineUsers ?? new Set(d.online.filter((s) => s.expires > d.now).map((s) => s.userId)).size
          }}</strong>
        </div>
        <div class="metric-item">
          {{ api ? "完整备份" : "内存备份" }}
          <strong>{{ metrics?.backupCount ?? backups?.files.length }}</strong>
        </div>
        <div class="metric-item">
          已授权设备
          <strong>{{ w.devices.state.devices.length }}</strong>
        </div>
        <div class="metric-item">
          审计记录
          <strong>{{ d.logCount ?? d.logs.length }}</strong>
        </div>
      </div>
      <div class="bar">
        <h3>数据一致性</h3>
        <button data-button-kind="entry" @click="inspect" :disabled="busy">
          {{ api ? "检查数据库" : "检查预览数据" }}
        </button>
      </div>
      <p v-if="checked">{{ checked }}</p>
      <p v-if="!api">预览仅核对内存中的成员引用，未检查真实 SQLite 数据库。</p>
      <div class="bar">
        <h3>{{ api ? "服务器" : "本次预览" }}</h3>
        <span>
          已运行 {{ metrics ? Math.floor(metrics.uptimeMillis / 60000) : runtime }} 分钟 · 备份占用
          {{ ((metrics?.backupBytes ?? backups?.files.reduce((n, r) => n + r.bytes, 0) ?? 0) / 1024).toFixed(1) }} KB
        </span>
      </div>
      <details class="note">
        <summary>{{ api ? "服务器监测" : "服务器监测示例 · 未连接服务器" }}</summary>
        <div class="metrics" style="margin-top: 16px">
          <div class="metric-item" v-for="[label, value] in api ? actualMetrics : sampleMetrics" :key="label">
            {{ label }}
            <strong style="font-size: 17px">{{ value }}</strong>
          </div>
        </div>
        <p v-if="metrics">
          {{
            metrics.jobFailed
              ? "上次定时任务失败"
              : metrics.lastJob
                ? "最近执行 " + new Date(metrics.lastJob).toLocaleString("zh-CN")
                : "暂无定时任务执行记录"
          }}
        </p>
        <p v-else>以上均为展示样例。定时任务未运行，暂无执行结果。</p>
      </details>
      <footer>
        <button class="link" @click="w.navigate('BACKUP')">备份与恢复</button>
        <button class="link" @click="w.navigate('LOGS')">操作日志</button>
      </footer>
    </section>
    <section v-if="tab === 1" class="web-card stack">
      <h2>维护与定时任务</h2>
      <form @submit.prevent="ask()">
        <label class="inline">
          <input v-model="draft.enabled" type="checkbox" />
          开启维护，暂停业务写入和现场登记
        </label>
        <label>
          维护提示
          <textarea maxlength="200" v-model.trim="draft.message" :required="draft.enabled" />
        </label>
        <div class="fields">
          <label>
            自动备份间隔（小时）
            <input type="number" required min="0" max="720" v-model.number="draft.backupHours" />
          </label>
        </div>
        <p>备份间隔填 0 关闭定时备份。日志清理前仍会创建备份。</p>
        <footer>
          <button type="button" data-button-kind="entry" :disabled="!dirty" @click="draft = { ...d.policy }">
            撤销更改
          </button>
          <button data-button-kind="action" :disabled="!dirty">保存策略</button>
        </footer>
      </form>
    </section>
    <OnlineList v-if="tab === 2" all />
    <SoftwareUpdates v-if="updates && tab === 4 && w.server" :client="w.server" />
    <section v-if="tab === 3" class="web-card stack">
      <header class="bar">
        <h2>锁定账号</h2>
        <button class="link" @click="openSecurityEvents">查看安全事件</button>
      </header>
      <p v-if="!d.members.some((m) => m.locked)">暂无锁定的账号</p>
      <div class="bar" v-for="m in d.members.filter((m) => m.locked)" :key="m.id">
        <span>{{ m.name }} · {{ m.studentNo }}</span>
        <IconAction label="解除锁定" @click="ask(m.studentNo)" />
      </div>
    </section>
    <Confirm
      v-if="prompt"
      :title="confirm ? '解除账号锁定？' : '保存维护策略？'"
      :danger="!confirm"
      :error="error"
      @close="
        if (!busy) {
          prompt = false;
          password = '';
        }
      "
      :disabled="busy || (!!api && !password)"
      @confirm="save"
    >
      <label v-if="api">管理员密码<input type="password" v-model="password" autocomplete="current-password" /></label>
      <p>{{ confirm || (draft.enabled ? "所有签到台将暂停受理登记。" : "保存后恢复正常业务。") }}</p>
    </Confirm>
    <Confirm
      v-if="leaving"
      title="放弃未保存的策略？"
      danger
      @close="answer(false)"
      @confirm="
        draft = { ...d.policy };
        answer(true);
      "
    />
  </div>
</template>

<style scoped>
@media (max-width: 480px) {
  .segment > button:nth-child(5):last-child { grid-column: 1 / -1; }
}
</style>
