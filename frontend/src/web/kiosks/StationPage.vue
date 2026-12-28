<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import {
  ArrowRight,
  BadgeCheck,
  CalendarDays,
  Check,
  Clock3,
  GraduationCap,
  LogIn,
  MonitorPause,
  UsersRound,
} from "@lucide/vue";
import type { StationAction, StationChoice, StationPreview } from "../preview/stationPreview";
import type { Brand } from "../settings/settings";
import type { KioskStep } from "../../features/kiosk/types";
import { defaultHours } from "../business/records";
import { useConnection, type Credential } from "./connection";
import { ApiError } from "../api/client";
import { useStationLease } from "../preview/stationLease";
import Confirm from "../ui/Confirm.vue";
import StationBoard from "./StationBoard.vue";

const props = defineProps<{
  source?: StationPreview;
  credential?: Credential;
  deviceId: string;
  publicEntry?: boolean;
  brand?: Brand;
}>();
defineEmits<{ back: []; login: [] }>();
const live = props.credential ? useConnection(props.credential) : undefined;
const device = computed(() =>
  live ? live.device.value : props.source!.devices.state.devices.find((item) => item.id === props.deviceId),
);
const { state: lease, acquire } = live ?? useStationLease(props.deviceId);
const sending = ref(false);
let generation = 0;
const takeover = ref(false);
const blocked = computed(() => {
  const unavailable = now.value && (live ? live.blocked() : props.source!.blocked(device.value));
  if (unavailable) return unavailable;
  if (lease.value === "unsupported") return "浏览器不支持标签页使用权，请更换浏览器";
  if (lease.value === "busy") return "其他标签页正在使用此签到台";
  return lease.value === "waiting" ? "正在连接签到台…" : "";
});
const training = computed(() => device.value?.mode === "TRAINING");
const session = computed(() => {
  if (!device.value || !training.value || blocked.value) return;
  if (live) return live.training.value;
  const s = props.source!.session(device.value);
  return s && { ...s, durationHours: defaultHours(s), count: s.roster.length };
});
const names = computed(() => (live ? (live.board.value?.present.names ?? []) : props.source!.names()));
const now = ref(new Date());
const zone = { timeZone: "Asia/Shanghai" };
const dateFormat = new Intl.DateTimeFormat("sv-SE", zone);
const weekdayFormat = new Intl.DateTimeFormat("zh-CN", { ...zone, month: "long", day: "numeric", weekday: "long" });
const timeFormat = new Intl.DateTimeFormat("sv-SE", { ...zone, hour: "2-digit", minute: "2-digit", second: "2-digit" });
const date = computed(() => dateFormat.format(now.value));
const clock = computed(() => timeFormat.format(now.value));
const input = ref<HTMLInputElement>();
const panel = ref<HTMLElement>();
const info = ref<HTMLDialogElement>();
const login = ref(false);
const query = ref("");
const step = ref<KioskStep>("input");
const error = ref("");
const candidates = ref<StationChoice[]>([]);
const choice = ref<StationChoice>();
const completed = ref("");
const labels: Record<StationAction, string> = {
  CHECK_IN: "签到",
  CHECK_OUT: "签退",
  TRAINING: "培训登记",
  REGISTERED: "本场已登记",
};
let ticker: ReturnType<typeof setInterval>;
let resetTimer: ReturnType<typeof setTimeout>;
let resetAt = 0;
function arm(delay = 30000) {
  clearTimeout(resetTimer);
  resetAt = Date.now() + delay;
  resetTimer = setTimeout(() => reset(), delay);
}
function focus() {
  void nextTick(() => {
    if (info.value?.open) return;
    if (step.value === "input") input.value?.focus({ preventScroll: true });
    else panel.value?.querySelector<HTMLButtonElement>("[data-focus]")?.focus({ preventScroll: true });
  });
}
function reset() {
  generation++;
  clearTimeout(resetTimer);
  resetAt = 0;
  query.value = error.value = completed.value = "";
  step.value = "input";
  candidates.value = [];
  choice.value = undefined;
  focus();
}
function skipSuccess(event: KeyboardEvent) {
  if (event.isComposing || event.ctrlKey || event.metaKey || event.altKey) return;
  if (event.key.length !== 1 && event.key !== "Enter") return;
  event.preventDefault();
  if (!event.repeat) reset();
}
function active() {
  if (resetAt && Date.now() >= resetAt) reset();
  props.source?.devices.refresh();
  now.value = new Date();
}
onMounted(() => {
  active();
  ticker = setInterval(active, 1000);
  document.addEventListener("visibilitychange", active);
  focus();
});
onBeforeUnmount(() => {
  clearTimeout(resetTimer);
  clearInterval(ticker);
  document.removeEventListener("visibilitychange", active);
});
watch([() => device.value?.id, () => device.value?.revision, blocked, date], reset);
function choose(member: StationChoice) {
  choice.value = member;
  candidates.value = [];
  step.value = "confirm";
  arm(member.action === "REGISTERED" ? 3000 : 30000);
  focus();
}
async function lookup() {
  if (sending.value) return;
  const token = generation;
  if (blocked.value || !device.value || step.value !== "input") return;
  try {
    sending.value = true;
    const matches = live
      ? await live.lookup(device.value, query.value)
      : props.source!.lookup(device.value, query.value);
    if (token !== generation) return;
    query.value = error.value = "";
    if (matches.length === 1) return choose(matches[0]!);
    candidates.value = matches;
    step.value = "choose";
    arm();
    focus();
  } catch (e) {
    if (token !== generation) return;
    error.value =
      live && e instanceof ApiError && e.status === 404
        ? "未找到启用的成员，请核对学号或完整姓名。"
        : (e as Error).message;
    if (live) void live.poll();
    arm();
    focus();
  } finally {
    sending.value = false;
  }
}
async function submit() {
  if (sending.value) return;
  const token = generation;
  if (blocked.value || !device.value || !choice.value || step.value !== "confirm") return;
  if (Date.now() >= resetAt) return reset();
  try {
    sending.value = true;
    if (live) await live.submit(choice.value);
    else props.source!.submit(device.value, choice.value);
    if (token !== generation) return;
    completed.value = timeFormat.format(new Date());
    step.value = "success";
    arm(3000);
    focus();
  } catch (e) {
    if (token !== generation) return;
    reset();
    error.value = live ? "未能确认结果，请重新查询当前登记状态。" : (e as Error).message;
    if (live) void live.poll();
    arm();
  } finally {
    sending.value = false;
  }
}
function openInfo(isLogin: boolean) {
  reset();
  login.value = isLogin;
  info.value?.showModal();
}
</script>

<template>
  <main class="field-station" @keydown.esc="!info?.open && reset()">
    <div class="station-wrap">
      <header class="public-head">
        <div>
          <img
            :src="brand?.logoPng ? 'data:image/png;base64,' + brand.logoPng : '/brand/ca-logo-transparent.svg'"
            alt="协会会徽"
          />
          <strong>{{ brand?.associationName || "计算机协会" }}</strong>
        </div>
        <time :datetime="now.toISOString()"
          >{{ clock }}<small>{{ weekdayFormat.format(now) }}</small></time
        >
      </header>
      <section ref="panel" class="entry-hall" :class="{ 'training-hall': session }" aria-label="现场登记">
        <div v-if="blocked" class="entry-state" role="status">
          <MonitorPause class="result-icon" />
          <h1>{{ blocked }}</h1>
          <div v-if="lease === 'busy' && (live || !source?.blocked(device))" class="confirm-buttons">
            <button class="back" @click="acquire()">重试</button
            ><button class="primary" @click="takeover = true">接管签到台</button>
          </div>
          <button v-else-if="lease === 'offline'" class="back" @click="acquire()">重新连接</button>
          <p v-else-if="lease !== 'waiting'">请联系会长或管理员处理</p>
        </div>
        <form v-else-if="step === 'input'" class="entry-state entry-form" @submit.prevent="lookup">
          <h1>{{ training ? "培训登记" : "值班签到" }}</h1>
          <div class="query-line">
            <input
              ref="input"
              v-model="query"
              maxlength="64"
              type="text"
              aria-label="学号或姓名"
              placeholder="请输入学号或姓名"
              autocomplete="off"
              autocorrect="off"
              :spellcheck="false"
              @input="
                error = '';
                arm();
              "
            />
            <button type="submit" class="primary" :disabled="sending || !query.trim()">继续<ArrowRight /></button>
          </div>
          <p class="lookup-error" role="alert">{{ error }}</p>
        </form>
        <div v-else-if="step === 'choose'" class="entry-state">
          <h1>请选择本人</h1>
          <div class="choice-list">
            <button v-for="member in candidates" :key="member.selection" data-focus @click="choose(member)">
              <strong>{{ member.name }}</strong
              ><span>{{ member.grade }}</span
              ><span>{{ member.maskedStudentNo }}</span
              ><ArrowRight />
            </button>
          </div>
          <button class="back" @click="reset">返回</button>
        </div>
        <div v-else-if="step === 'confirm' && choice" class="entry-state">
          <h1>{{ choice.action === "REGISTERED" ? "本场已登记" : "请确认身份" }}</h1>
          <div class="member-info">
            <strong>{{ choice.name }}</strong
            ><span>{{ choice.grade }}</span
            ><span>{{ choice.maskedStudentNo }}</span>
          </div>
          <div class="confirm-buttons">
            <button class="back" :data-focus="choice.action === 'REGISTERED' ? '' : undefined" @click="reset">
              返回
            </button>
            <button
              v-if="choice.action !== 'REGISTERED'"
              data-focus
              class="primary"
              :disabled="sending"
              @click="submit"
            >
              确认{{ labels[choice.action] }}
            </button>
          </div>
        </div>
        <div v-else-if="choice" class="entry-state success" role="status">
          <span class="result-icon"><Check /></span>
          <h1>{{ labels[choice.action] }}成功</h1>
          <div class="member-info">
            <strong>{{ choice.name }}</strong
            ><span>{{ choice.maskedStudentNo }}</span
            ><span>{{ completed }}</span>
          </div>
          <span class="reset-progress" aria-hidden="true"></span>
          <button type="button" data-focus class="skip-success" @keydown="skipSuccess" @click="reset">
            按回车、空格或点击跳过
          </button>
        </div>
      </section>
      <section v-if="session" class="board-panel training-info">
        <div>
          <h2><GraduationCap />{{ session.title }}</h2>
          <div class="session-meta">
            <span><CalendarDays />{{ session.trainingDate }}</span>
            <span><Clock3 />{{ [session.startTime, session.endTime].filter(Boolean).join(" – ") || "时间待定" }}</span>
            <span><BadgeCheck />统一时长 {{ session.durationHours }} 小时</span>
          </div>
        </div>
        <div class="session-count">
          <span><UsersRound />已登记</span><strong>{{ session.count }}</strong
          >人
        </div>
      </section>
      <StationBoard
        v-else-if="!blocked && !training"
        :board="live?.board.value"
        :names="names"
        :clock="clock"
        :date="date"
      />
      <footer v-if="live" class="public-foot">
        <span>{{ device?.name }}</span>
        <button class="login" @click="$emit('login')"><LogIn />账号登录</button>
      </footer>
      <footer v-else class="public-foot">
        <button @click="openInfo(false)">本地预览 · 试用说明</button>
        <button class="login" @click="openInfo(true)"><LogIn />登录</button>
      </footer>
      <dialog v-if="!live" ref="info" :aria-label="login ? '账号登录' : '试用说明'" @close="focus">
        <h2>{{ login ? "账号登录" : "试用说明" }}</h2>
        <p v-if="login">使用预览身份登录，设备授权不授予后台权限。</p>
        <template v-else>
          <p>当前设备为{{ device?.name || "未授权设备" }}。预览使用化名和示例学号，刷新后重置，不写入正式记录。</p>
          <p v-if="!blocked">
            输入「林悦」或「990000204009」试用{{ training ? "培训登记" : "签到和签退" }}，输入「李华」体验重名选择。
          </p>
        </template>
        <div class="confirm-buttons">
          <button class="back" @click="info?.close()">关闭</button>
          <button v-if="login && !publicEntry" class="back" @click="$emit('login')">账号登录</button>
          <button class="primary" @click="$emit('back')">{{ publicEntry ? "进入登录页" : "返回后台预览" }}</button>
        </div>
      </dialog>
    </div>
  </main>
  <Confirm
    v-if="takeover"
    title="确认接管签到台？"
    action="确认接管"
    danger
    @close="takeover = false"
    @confirm="
      takeover = false;
      acquire(true);
    "
  >
    <p>原标签页将停止登记，未提交的查询会清除。</p>
  </Confirm>
</template>
<style src="./station.css"></style>
