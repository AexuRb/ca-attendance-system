<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from "vue";
import {
  BookOpen,
  BriefcaseBusiness,
  Check,
  CirclePause,
  CirclePlay,
  ClipboardList,
  GraduationCap,
  MonitorCheck,
  MonitorCog,
  RefreshCw,
  SlidersHorizontal,
  UsersRound,
} from "@lucide/vue";
import type { Role } from "../../shared/types";
import type { PreviewDevice } from "../preview/devicesPreview";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import DeviceArt from "../devices/DeviceArt.vue";
import SettingsDialog from "../settings/SettingsDialog.vue";
import DutyRules from "./DutyRules.vue";

const props = defineProps<{ source: PreviewKiosks; role: Role }>();
defineEmits<{ devices: []; preview: [id: string] }>();
const { devices, state } = props.source;
const rules = ref<InstanceType<typeof DutyRules>>();
const tabs = ref<HTMLElement>();
const showRules = ref(false);
const notice = ref("");
let toast: ReturnType<typeof setTimeout>;
let timer: ReturnType<typeof setInterval>;
function notify(text: string) {
  clearTimeout(toast);
  notice.value = text;
  toast = setTimeout(() => (notice.value = ""), 2600);
}
function guard(action: () => void) {
  if (rules.value) rules.value.guard(action);
  else action();
}
defineExpose({ guard });
function select(next: boolean) {
  if (next !== showRules.value)
    guard(() => {
      showRules.value = next;
      notice.value = "";
      void nextTick(() => {
        tabs.value?.closest("main")?.scrollTo(0, 0);
        tabs.value?.querySelector<HTMLButtonElement>('[aria-pressed="true"]')?.focus({ preventScroll: true });
      });
    });
}
onMounted(() => {
  devices.refresh();
  timer = setInterval(devices.refresh, 1000);
});
onBeforeUnmount(() => {
  clearTimeout(toast);
  clearInterval(timer);
});

type Action = "DUTY" | "TRAINING" | "pause" | "resume";
const change = ref<{ device: PreviewDevice; action: Action }>();
const trainingId = ref<number>();
const error = ref("");
const dialogTitle = computed(() => {
  const item = change.value;
  if (item?.action === "pause") return "暂停签到台";
  if (item?.action === "resume") return "恢复签到台";
  if (item?.action === "DUTY") return "切换到值班模式";
  return item?.device.mode === "TRAINING" ? "更换培训场次" : "切换到培训模式";
});
function begin(device: PreviewDevice, action: Action) {
  if (device.state !== "ACTIVE") return;
  error.value = notice.value = "";
  trainingId.value = device.trainingId;
  change.value = { device: { ...device }, action };
}
const busy = ref(false);
async function apply() {
  if (busy.value) return;
  if (!change.value) return;
  const { device, action } = change.value;
  const mode = action === "DUTY" || action === "TRAINING" ? action : device.mode;
  const paused = action === "pause" || (device.paused && action !== "resume");
  try {
    busy.value = true;
    if (devices.remote) {
      await devices.remote.task(device, {
        mode,
        paused,
        trainingId: mode === "TRAINING" ? (trainingId.value ?? null) : null,
      });
      await devices.reload().catch(() => props.source.workspace.notify("任务已更新，请刷新列表。"));
    } else props.source.update(device, mode, paused, mode === "TRAINING" ? trainingId.value : undefined);
    change.value = undefined;
    notify(paused ? "已保存，签到台处于暂停状态" : "签到台任务已更新");
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function status(device: PreviewDevice) {
  if (device.state === "SUSPENDED") return "授权已暂停";
  if (device.mode === "UNASSIGNED") return "待配置";
  if (device.mode === "TRAINING" && !state.sessions.some((s) => s.id === device.trainingId)) return "场次不可用";
  return device.paused ? "已暂停" : "使用中";
}
function taskName(device: PreviewDevice) {
  if (device.mode === "UNASSIGNED") return "请选择签到模式";
  return device.mode === "DUTY" ? "日常值班" : device.trainingTitle;
}
function count(device: PreviewDevice) {
  if (device.mode === "DUTY") return state.present;
  return state.sessions.find((session) => session.id === device.trainingId)?.roster.length ?? "—";
}
</script>

<template>
  <div class="web-settings kiosks">
    <nav ref="tabs" class="web-card settings-tabs" aria-label="签到台管理分类">
      <div :style="{ '--count': 2, '--index': Number(showRules) }">
        <button :aria-pressed="!showRules" @click="select(false)"><MonitorCheck />签到台控制</button>
        <button :aria-pressed="showRules" @click="select(true)"><SlidersHorizontal />值班规则</button>
      </div>
    </nav>
    <DutyRules
      v-if="showRules"
      ref="rules"
      :source="source"
      :role="role"
      @saved="notify(devices.remote ? '已保存值班规则' : '已在当前预览中保存')"
    />
    <div v-else-if="devices.state.devices.length" class="station-grid">
      <article
        v-for="device in devices.state.devices"
        :key="device.id"
        class="web-card station"
        :class="{ training: device.mode === 'TRAINING', inactive: status(device) !== '使用中' }"
        :aria-label="device.name"
      >
        <div class="station-head">
          <div>
            <span class="station-state">{{ status(device) }}</span>
            <h2>{{ device.name }}</h2>
          </div>
          <DeviceArt :laptop="device.id === 'portable'" />
        </div>
        <div class="station-content">
          <div class="mode-pick" :data-mode="device.mode" role="group" aria-label="签到模式">
            <button
              :aria-pressed="device.mode === 'DUTY'"
              :disabled="device.state !== 'ACTIVE'"
              @click="device.mode !== 'DUTY' && begin(device, 'DUTY')"
            >
              <BriefcaseBusiness />值班
            </button>
            <button
              :aria-pressed="device.mode === 'TRAINING'"
              :disabled="device.state !== 'ACTIVE'"
              @click="device.mode !== 'TRAINING' && begin(device, 'TRAINING')"
            >
              <GraduationCap />培训
            </button>
          </div>
          <div class="station-info">
            <div>
              <span><ClipboardList />当前任务</span><strong>{{ taskName(device) }}</strong>
            </div>
            <div v-if="device.mode !== 'UNASSIGNED'">
              <span><UsersRound />{{ device.mode === "DUTY" ? "当前在场" : "本场已登记" }}</span>
              <strong class="station-count">{{ count(device) }}<small>人</small></strong>
            </div>
          </div>
          <footer v-if="device.state === 'SUSPENDED'">
            <button data-button-kind="entry" @click="$emit('devices')"><MonitorCog />前往设备管理恢复授权</button>
          </footer>
          <footer v-else-if="device.mode !== 'UNASSIGNED'">
            <button v-if="device.mode === 'DUTY'" data-button-kind="entry" @click="select(true)">
              <BookOpen />值班规则
            </button>
            <button v-else data-button-kind="entry" @click="begin(device, 'TRAINING')"><RefreshCw />更换场次</button>
            <button v-if="device.paused" data-button-kind="action" @click="begin(device, 'resume')">
              <CirclePlay />恢复使用
            </button>
            <button v-else data-button-kind="entry" @click="begin(device, 'pause')"><CirclePause />暂停使用</button>
          </footer>
          <p v-else>选择值班或培训并确认后，设备即可用于登记。</p>
          <button v-if="!devices.remote" class="subtle" @click="$emit('preview', device.id)">预览现场签到台</button>
        </div>
      </article>
    </div>
    <section v-else class="web-card no-stations">
      <MonitorCog />
      <h2>暂无签到设备</h2>
      <button data-button-kind="action" @click="$emit('devices')">前往设备管理</button>
    </section>
    <p v-if="notice" role="status" class="notice"><Check />{{ notice }}</p>
    <p v-if="!devices.remote" class="preview-tip">本地预览 · 设备、人数与规则均为示例，刷新后重置</p>
    <SettingsDialog v-if="change" :title="dialogTitle" @cancel="change = undefined">
      <form @submit.prevent="apply">
        <strong>{{ change.device.name }} · {{ taskName(change.device) }}</strong>
        <label v-if="change.action === 'TRAINING'"
          >培训场次
          <select v-model="trainingId" required>
            <option disabled :value="undefined">请选择培训场次</option>
            <option v-for="session in state.sessions" :key="session.id" :value="session.id">{{ session.title }}</option>
          </select>
        </label>
        <p v-if="change.action === 'pause'">暂停后将停止查询和登记，保留设备授权与当前任务。</p>
        <p v-else-if="change.action === 'resume'">恢复后可继续使用当前任务进行登记。</p>
        <p v-else>
          切换后，设备上未确认的操作将失效，已登记的记录会保留。{{ change.device.paused ? "切换后仍保持暂停。" : "" }}
        </p>
        <p v-if="error" role="alert">{{ error }}</p>
        <footer>
          <button type="button" data-button-kind="entry" @click="change = undefined">取消</button>
          <button
            data-button-kind="action"
            :disabled="change.action === 'TRAINING' && (!trainingId || trainingId === change.device.trainingId)"
          >
            {{ change.action === "pause" ? "确认暂停" : change.action === "resume" ? "确认恢复" : "确认切换" }}
          </button>
        </footer>
      </form>
    </SettingsDialog>
  </div>
</template>
<style src="./kiosks.css"></style>
