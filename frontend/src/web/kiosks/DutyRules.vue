<script setup lang="ts">
import { dutyApi } from "../api/duty";
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { CalendarDays, Check, Clock3, Pencil, Plus, Save, Timer, Trash2 } from "@lucide/vue";
import { canManageAttendancePolicy } from "../../features/settings/attendancePolicy";
import type { DutyPeriod } from "../../features/settings/dutyPeriods";
import type { Role } from "../../shared/types";
import type { PreviewKiosks } from "../preview/kiosksPreview";
import SettingsDialog from "../settings/SettingsDialog.vue";

const props = defineProps<{ source: PreviewKiosks; role: Role }>();
const emit = defineEmits<{ saved: [] }>();
const { state } = props.source;
const api = props.source.workspace.server && dutyApi(props.source.workspace.server);
const busy = ref(false);
const days = ref([...state.weekdays]);
const policy = ref({ ...state.policy });
const admin = computed(() => canManageAttendancePolicy(props.role));
const switches = [
  { key: "requireDutyDay", title: "强制值班日", hint: "在非值班日签到，不计入有效时长。" },
  { key: "requireDutyPeriod", title: "强制值班时段", hint: "签到时间不在启用的时段内，不计入有效时长。" },
] as const;
const daysDirty = computed(() => days.value.join() !== state.weekdays.join());
const policyDirty = computed(() => switches.some((item) => policy.value[item.key] !== state.policy[item.key]));
const edit = ref<{ index: number; period: DutyPeriod; remove: boolean }>();
const blankPeriod: DutyPeriod = { startTime: "", endTime: "", enabled: true };
const periodDirty = computed(() => {
  if (!edit.value || edit.value.remove) return false;
  const { index, period } = edit.value;
  const saved = state.periods[index] ?? blankPeriod;
  return period.startTime !== saved.startTime || period.endTime !== saved.endTime || period.enabled !== saved.enabled;
});
const problem = ref(""),
  periodError = ref("");
const confirm = ref<"discard" | "policy" | "days">();
let pending: (() => void) | undefined;
function guard(action: () => void) {
  if (!daysDirty.value && !policyDirty.value) return action();
  pending = action;
  confirm.value = "discard";
}
defineExpose({ guard });
function beforeUnload(event: BeforeUnloadEvent) {
  if (daysDirty.value || policyDirty.value || periodDirty.value) event.preventDefault();
}
onMounted(() => window.addEventListener("beforeunload", beforeUnload));
onBeforeUnmount(() => window.removeEventListener("beforeunload", beforeUnload));
function toggleDay(day: number) {
  days.value = days.value.includes(day) ? days.value.filter((n) => n !== day) : [...days.value, day].sort();
}
function cancel() {
  confirm.value = undefined;
  problem.value = "";
  pending = undefined;
}
async function save() {
  if (busy.value) return;
  if (confirm.value === "discard") {
    const go = pending;
    cancel();
    go?.();
    return;
  }
  try {
    busy.value = true;
    if (api) {
      if (confirm.value === "days") {
        await api.saveWeekdays(days.value);
        state.weekdays = [...days.value];
      }
      if (confirm.value === "policy") state.policy = await api.saveTiming(policy.value);
    } else if (confirm.value === "days") props.source.saveWeekdays(days.value);
    else if (confirm.value === "policy") props.source.savePolicy(policy.value);
    cancel();
    emit("saved");
  } catch (e) {
    problem.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function open(index = -1, remove = false) {
  periodError.value = "";
  const period = state.periods[index] ?? blankPeriod;
  edit.value = { index, remove, period: { ...period } };
}
async function submitPeriod() {
  if (busy.value) return;
  if (!edit.value) return;
  const { index, remove, period } = edit.value;
  const list = [...state.periods];
  if (remove) list.splice(index, 1);
  else if (index < 0) list.push(period);
  else list[index] = period;
  try {
    busy.value = true;
    if (api) state.periods = await api.savePeriods(list);
    else props.source.savePeriods(list);
    edit.value = undefined;
    emit("saved");
  } catch (e) {
    periodError.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <section class="web-card duty-rules">
    <header>
      <h2><CalendarDays />值班日</h2>
      <button data-button-kind="action" :disabled="!daysDirty" @click="confirm = 'days'"><Save />保存修改</button>
    </header>
    <div class="week-pick">
      <button
        v-for="(text, index) in '一二三四五六日'"
        :key="text"
        :aria-pressed="days.includes(index + 1)"
        @click="toggleDay(index + 1)"
      >
        <Check v-if="days.includes(index + 1)" />周{{ text }}
      </button>
    </div>
    <p>每周已选 {{ days.length }} 天，所有值班签到台共用此安排。</p>
  </section>
  <section class="web-card duty-rules">
    <header>
      <h2><Clock3 />值班时段</h2>
      <button data-button-kind="action" :disabled="state.periods.length >= 12" @click="open()"><Plus />新增时段</button>
    </header>
    <div v-for="(period, index) in state.periods" :key="index" class="period-row">
      <strong>{{ period.startTime }} – {{ period.endTime }}</strong>
      <span :class="{ enabled: period.enabled }">{{ period.enabled ? "已启用" : "已停用" }}</span>
      <button class="mini" :aria-label="'编辑时段' + (index + 1)" @click="open(index)"><Pencil /></button>
      <button
        class="mini danger"
        :aria-label="'删除时段' + (index + 1)"
        :disabled="state.periods.length === 1"
        @click="open(index, true)"
      >
        <Trash2 />
      </button>
    </div>
    <p>保留 1 至 12 个时段，启用的时段不能重叠。</p>
  </section>
  <section class="web-card duty-rules">
    <header>
      <h2><Timer />有效时长规则</h2>
      <button v-if="admin" data-button-kind="action" :disabled="!policyDirty" @click="confirm = 'policy'">
        <Save />保存修改
      </button>
      <small v-else>仅管理员可修改</small>
    </header>
    <div v-for="item in switches" :key="item.key" class="policy-row">
      <div>
        <strong>{{ item.title }}</strong>
        <p>开启后，{{ item.hint }}</p>
      </div>
      <button
        class="policy-switch"
        role="switch"
        :aria-checked="policy[item.key]"
        :aria-label="item.title"
        :disabled="!admin"
        @click="policy[item.key] = !policy[item.key]"
      ></button>
    </div>
    <p class="rule-note">限制只影响新签到的计时，仍可正常签到和签退。历史记录和培训登记不受影响。</p>
  </section>
  <SettingsDialog
    v-if="edit"
    :title="edit.remove ? '删除时段' : edit.index < 0 ? '新增时段' : '编辑时段'"
    @cancel="edit = undefined"
  >
    <form @submit.prevent="submitPeriod">
      <p v-if="edit.remove">确认删除 {{ edit.period.startTime }} – {{ edit.period.endTime }} 的值班时段？</p>
      <template v-else>
        <div class="fields">
          <label>开始时间<input v-model="edit.period.startTime" type="time" required /></label>
          <label>结束时间<input v-model="edit.period.endTime" type="time" required /></label>
        </div>
        <div class="policy-row">
          <strong>启用时段</strong>
          <button
            type="button"
            class="policy-switch"
            role="switch"
            :aria-checked="edit.period.enabled"
            aria-label="启用时段"
            @click="edit.period.enabled = !edit.period.enabled"
          ></button>
        </div>
      </template>
      <p v-if="periodError" role="alert">{{ periodError }}</p>
      <footer>
        <button type="button" data-button-kind="entry" @click="edit = undefined">取消</button>
        <button data-button-kind="action" :class="{ destructive: edit.remove }">
          {{ edit.remove ? "确认删除" : "保存时段" }}
        </button>
      </footer>
    </form>
  </SettingsDialog>
  <SettingsDialog
    v-if="confirm"
    :title="
      confirm === 'discard' ? '放弃未保存的修改？' : confirm === 'days' ? '确认调整值班日？' : '确认调整有效时长规则？'
    "
    @cancel="cancel"
  >
    <p v-if="confirm === 'discard'">离开后将丢失尚未保存的值班规则。</p>
    <p v-else-if="confirm === 'days' && !days.length">将取消所有值班日。若开启强制值班日，所有新签到都将不计时。</p>
    <p v-else-if="confirm === 'days'">
      每周值班日将调整为{{ days.map((day) => "周" + "一二三四五六日"[day - 1]).join("、") }}，适用于所有值班签到台。
    </p>
    <p v-else>
      新签到将使用以下规则。强制值班日{{ policy.requireDutyDay ? "开启" : "关闭" }}，强制值班时段{{
        policy.requireDutyPeriod ? "开启" : "关闭"
      }}。
    </p>
    <p v-if="problem" role="alert">{{ problem }}</p>
    <footer>
      <button data-button-kind="entry" @click="cancel">取消</button>
      <button data-button-kind="action" :class="{ destructive: confirm === 'discard' }" @click="save">
        {{ confirm === "discard" ? "放弃修改" : "确认保存" }}
      </button>
    </footer>
  </SettingsDialog>
</template>
