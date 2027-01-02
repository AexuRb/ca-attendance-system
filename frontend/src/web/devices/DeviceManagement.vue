<script setup lang="ts">
import { accountApi } from "../api/access";
import PageAction from "../ui/PageAction.vue";
import { useWorkspace } from "../preview/workspace";
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from "vue";
import {
  CalendarClock,
  Check,
  CirclePause,
  CirclePlay,
  Clock3,
  History,
  KeyRound,
  MonitorCheck,
  MonitorCog,
  Layers3,
  Pencil,
  Plus,
  ScanLine,
  ShieldCheck,
  ShieldOff,
  SlidersHorizontal,
  X,
} from "@lucide/vue";
import type { Role } from "../../shared/types";
import { actionLabel, type PreviewDevice, type PreviewDevices } from "../preview/devicesPreview";
import PairScanner from "./PairScanner.vue";
import DeviceArt from "./DeviceArt.vue";

const props = defineProps<{ role: Role; source: PreviewDevices }>();
const { state, remote } = props.source;
const busy = ref(false),
  password = ref("");
const workspace = useWorkspace();
const history = computed(() =>
  remote
    ? workspace.data.logs
        .filter((e) => /^(DEVICE_|STATION_TASK)/.test(e.action))
        .map((e) => ({ time: Date.parse(e.time), actor: e.actor, action: e.detail, name: "" }))
        .filter((e) => Number.isFinite(e.time))
    : state.history,
);
const now = ref(Date.now());
const available = computed(() => state.limit - state.devices.length);
const metrics = computed(() => [
  { label: "已授权设备", icon: MonitorCheck, value: state.devices.length, unit: "台" },
  { label: "剩余名额", icon: Layers3, value: available.value, unit: "台" },
  remote
    ? { label: "授权上限", icon: Clock3, value: state.limit, unit: "台" }
    : { label: "待审批申请", icon: Clock3, value: state.pending ? 1 : 0, unit: "项" },
]);
const titles = { ...actionLabel, history: "授权历史", limit: "设备上限", pair: "授权新设备", approve: "核对授权申请" };
type Panel = keyof typeof titles;
const panel = ref<Panel>("pair");
const modal = ref<HTMLDialogElement>();
const selected = ref<PreviewDevice>();
const replacing = ref<PreviewDevice>();
const request = ref<ReturnType<PreviewDevices["review"]>>();
const name = ref(""),
  code = ref(""),
  deadline = ref(""),
  error = ref(""),
  notice = ref("");
const limit = ref(2);
const temporary = ref(false),
  scanning = ref(false);
const expires = computed(() => (temporary.value ? Date.parse(deadline.value + "+08:00") : null));
const dateFormat = new Intl.DateTimeFormat("sv-SE", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
});
const stamp = (date: number) => dateFormat.format(date);
function lastSeen(time: number | null) {
  if (time === null) return "尚未连接";
  const minutes = Math.floor((now.value - time) / 60000);
  if (minutes < 1) return "刚刚";
  return minutes < 60 ? minutes + " 分钟前" : stamp(time);
}
function refresh() {
  now.value = Date.now();
  props.source.refresh();
}
let timer: ReturnType<typeof setInterval>;
let toast: ReturnType<typeof setTimeout>;
onMounted(() => {
  refresh();
  timer = setInterval(refresh, 1000);
});
onBeforeUnmount(() => {
  clearInterval(timer);
  clearTimeout(toast);
  modal.value?.close();
});

async function open(which: Panel, device?: PreviewDevice) {
  refresh();
  selected.value = device && { ...device };
  panel.value = which;
  name.value = device?.name ?? "";
  password.value = "";
  limit.value = state.limit;
  temporary.value = !!device?.expiresAt;
  deadline.value = device?.expiresAt ? stamp(device.expiresAt).replace(" ", "T") : "";
  scanning.value = false;
  request.value = replacing.value = undefined;
  code.value = error.value = notice.value = "";
  await nextTick();
  modal.value?.showModal();
  modal.value?.scrollTo(0, 0);
}
function close() {
  if (busy.value) return;
  password.value = "";
  scanning.value = false;
  request.value = undefined;
  code.value = "";
  modal.value?.close();
}
async function review(input: string) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    request.value = remote ? await remote.preview(input) : props.source.review(input);
    name.value = request.value.description;
    scanning.value = false;
    panel.value = "approve";
  } catch (e) {
    scanning.value = false;
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function chooseReplacement(event: Event) {
  const id = (event.target as HTMLSelectElement).value;
  const device = state.devices.find((item) => item.id === id);
  replacing.value = device && { ...device };
  error.value = "";
}
function generate() {
  try {
    props.source.generate();
    error.value = "";
  } catch (e) {
    error.value = (e as Error).message;
  }
}
function submit() {
  if (!remote && panel.value === "limit") return workspace.verify("调整设备上限", commit);
  commit();
}
async function commit() {
  if (busy.value) return;
  if (panel.value === "pair") return review(code.value);
  const grant = { name: name.value.trim(), expiresAt: expires.value };
  try {
    busy.value = true;
    if (remote && workspace.server) {
      if (panel.value === "limit") {
        await accountApi(workspace.server).verify(password.value);
        await remote.limit(limit.value);
      } else if (panel.value === "approve" && request.value)
        await remote.approve(request.value, grant, replacing.value);
      else if (selected.value) {
        const d = selected.value;
        const status =
          panel.value === "pause"
            ? "SUSPENDED"
            : panel.value === "resume"
              ? "ACTIVE"
              : panel.value === "revoke"
                ? "REVOKED"
                : d.state;
        if (
          panel.value === "edit" &&
          temporary.value &&
          d.expiresAt &&
          deadline.value === stamp(d.expiresAt).replace(" ", "T")
        )
          grant.expiresAt = d.expiresAt;
        await remote.edit(d, status, panel.value === "edit" ? grant : { name: d.name, expiresAt: d.expiresAt });
      } else return;
      await Promise.all([
        props.source.reload().catch(() => workspace.notify("设备已更新，请刷新列表。")),
        workspace.refresh(),
      ]);
    } else if (panel.value === "limit") props.source.setLimit(limit.value);
    else if (panel.value === "approve" && request.value) props.source.approve(request.value, grant, replacing.value);
    else if (selected.value && panel.value !== "history" && panel.value !== "approve") {
      if (
        panel.value === "edit" &&
        selected.value.expiresAt &&
        deadline.value === stamp(selected.value.expiresAt).replace(" ", "T") &&
        temporary.value
      ) {
        grant.expiresAt = selected.value.expiresAt;
      }
      props.source.change(selected.value, panel.value, grant);
    } else return;
    notice.value = panel.value === "approve" ? "授权成功，请到签到台管理配置任务。" : "已更新设备授权信息";
    clearTimeout(toast);
    toast = setTimeout(() => (notice.value = ""), 3000);
    busy.value = false;
    close();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
    password.value = "";
  }
}
const confirmLabel = computed(() => {
  if (panel.value === "pair") return "核对申请";
  if (panel.value === "approve") return replacing.value ? "确认替换" : "确认授权";
  if (panel.value === "limit" || panel.value === "edit") return "保存修改";
  return titles[panel.value];
});
</script>

<template>
  <div class="device-page">
    <div class="device-metrics">
      <div v-for="metric in metrics" :key="metric.label" class="web-card metric">
        <div>
          {{ metric.label
          }}<strong
            >{{ metric.value }}<small>{{ metric.unit }}</small></strong
          >
        </div>
        <span><component :is="metric.icon" /></span>
      </div>
    </div>
    <header class="device-tools">
      <h2>签到设备</h2>
      <div>
        <button v-if="!remote || role === 'ADMIN'" data-button-kind="entry" @click="open('history')">
          <History />授权历史
        </button>
        <button v-if="role === 'ADMIN'" data-button-kind="entry" @click="open('limit')">
          <SlidersHorizontal />设备上限
        </button>
        <PageAction>
          <button data-button-kind="action" @click="open('pair')"><Plus />授权新设备</button>
        </PageAction>
      </div>
    </header>
    <div v-if="state.devices.length" class="device-grid">
      <article v-for="device in state.devices" :key="device.id" class="web-card device-card">
        <header :class="{ portable: device.id === 'portable' }">
          <div>
            <span class="state" :class="{ suspended: device.state === 'SUSPENDED' }">
              {{ device.state === "SUSPENDED" ? "已暂停" : "已授权" }}
            </span>
            <h3>{{ device.name }}</h3>
          </div>
          <DeviceArt :laptop="device.id === 'portable'" />
        </header>
        <dl>
          <div>
            <dt><MonitorCog />当前任务</dt>
            <dd>
              {{
                device.mode === "TRAINING"
                  ? "培训 · " + device.trainingTitle
                  : device.mode === "DUTY"
                    ? "值班"
                    : "待配置"
              }}{{ device.paused ? "（已暂停）" : "" }}
            </dd>
          </div>
          <div>
            <dt><CalendarClock />授权期限</dt>
            <dd>{{ device.expiresAt ? stamp(device.expiresAt) + " 到期" : "长期有效" }}</dd>
          </div>
          <div>
            <dt><Clock3 />最近在线</dt>
            <dd>{{ lastSeen(device.lastSeen) }}</dd>
          </div>
        </dl>
        <footer>
          <button @click="open('edit', device)"><Pencil />编辑</button>
          <button v-if="device.state === 'ACTIVE'" @click="open('pause', device)"><CirclePause />暂停</button>
          <button v-else @click="open('resume', device)"><CirclePlay />恢复</button>
          <button class="remove" @click="open('revoke', device)"><ShieldOff />撤销</button>
        </footer>
      </article>
    </div>
    <div v-else class="web-card device-empty">
      <Layers3 />
      <h3>暂无授权设备</h3>
      <p>在指定电脑上申请配对后，点击「授权新设备」完成授权。</p>
    </div>
    <p v-if="!remote" class="device-tip">本地预览 · 设备与申请均为示例，刷新后重置</p>
    <p v-if="notice" class="device-notice" role="status"><Check />{{ notice }}</p>

    <dialog
      ref="modal"
      :class="{ 'history-drawer': panel === 'history' }"
      :aria-label="titles[panel]"
      @cancel.prevent="close"
    >
      <header>
        <h2>{{ titles[panel] }}</h2>
        <button aria-label="关闭" @click="close"><X /></button>
      </header>
      <ol v-if="panel === 'history'">
        <li v-for="(entry, index) in history" :key="index">
          <ShieldCheck />
          <div>
            <strong>{{ entry.action }}</strong>
            <p>{{ entry.name }}</p>
            <small>{{ stamp(entry.time) }} · {{ entry.actor }}</small>
          </div>
        </li>
      </ol>
      <form v-else @submit.prevent="submit">
        <template v-if="panel === 'pair'">
          <div class="methods">
            <button
              type="button"
              :aria-pressed="!scanning"
              @click="
                scanning = false;
                error = '';
              "
            >
              <KeyRound />配对码
            </button>
            <button
              type="button"
              :aria-pressed="scanning"
              @click="
                scanning = true;
                error = '';
              "
            >
              <ScanLine />扫码授权
            </button>
          </div>
          <PairScanner v-if="scanning" @scan="review" />
          <template v-else>
            <label
              >输入申请设备上的六位配对码
              <input
                v-model.trim="code"
                class="pair-input"
                inputmode="numeric"
                autocomplete="off"
                pattern="[0-9]{6}"
                maxlength="6"
                required
                placeholder="000000"
              />
            </label>
            <button
              v-if="state.pending"
              type="button"
              class="sample-code"
              @click="
                code = state.pending.code;
                error = '';
              "
            >
              填入预览码 {{ state.pending.code }}
            </button>
            <button v-else-if="!remote" type="button" class="sample-code" @click="generate">生成预览申请</button>
          </template>
          <p v-if="!available">名额已满，核对申请后可选择替换现有设备。</p>
        </template>
        <template v-else-if="panel === 'limit'">
          <label v-if="remote"
            >管理员密码<input type="password" v-model="password" required autocomplete="current-password"
          /></label>
          <label>最多授权设备数<input v-model.number="limit" type="number" min="1" max="2147483647" required /></label>
          <p>已占用 {{ state.devices.length }} 个名额。暂停中的设备仍占用名额，撤销或到期后释放。</p>
        </template>
        <template v-else-if="panel === 'approve' || panel === 'edit'">
          <div v-if="request" class="pair-info">
            <strong>{{ request.description }}</strong>
            <p>
              {{ stamp(request.createdAt) }} 申请 ·
              {{ request.expiresAt > now ? Math.ceil((request.expiresAt - now) / 1000) + " 秒后失效" : "申请已过期" }}
            </p>
          </div>
          <label>设备名称<input v-model.trim="name" required maxlength="64" /></label>
          <label
            >授权期限
            <select v-model="temporary">
              <option :value="false">长期有效</option>
              <option :value="true">临时授权</option>
            </select>
          </label>
          <label v-if="temporary"
            >截止时间（北京时间）<input v-model="deadline" type="datetime-local" required
          /></label>
          <template v-if="request && state.devices.length">
            <label
              >替换设备
              <select :value="replacing?.id ?? ''" @change="chooseReplacement">
                <option value="">{{ available ? "使用空余名额" : "名额已满，请选择要替换的设备" }}</option>
                <option v-for="device in state.devices" :key="device.id" :value="device.id">{{ device.name }}</option>
              </select>
            </label>
            <p v-if="replacing" class="warning">确认后将撤销「{{ replacing.name }}」的授权，原设备无法再登记。</p>
          </template>
        </template>
        <template v-else-if="selected">
          <p v-if="panel === 'revoke'">
            确认撤销「{{ selected.name }}」的授权？设备将立即失去登记资格，再次使用需重新配对。历史记录会保留。
          </p>
          <p v-else-if="panel === 'pause'">暂停「{{ selected.name }}」后，该设备将无法登记，仍占用一个授权名额。</p>
          <p v-else>确认恢复「{{ selected.name }}」的授权？登记前仍需核对当前签到任务。</p>
        </template>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="close">取消</button>
          <button
            v-if="!scanning"
            :disabled="busy"
            data-button-kind="action"
            :class="{ danger: panel === 'revoke' || !!replacing }"
          >
            {{ confirmLabel }}
          </button>
        </footer>
      </form>
    </dialog>
  </div>
</template>
<style src="./devices.css"></style>
