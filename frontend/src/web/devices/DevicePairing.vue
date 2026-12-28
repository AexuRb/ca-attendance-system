<script setup lang="ts">
import { computed, onUnmounted, ref } from "vue";
import { Check, LoaderCircle, MonitorCheck } from "@lucide/vue";
import qrcode from "qrcode-generator";
import { pair } from "../api/device";
import { ApiError } from "../api/client";
import type { useDeviceAccess } from "../kiosks/deviceAccess";

const props = defineProps<{ access: ReturnType<typeof useDeviceAccess>; entering: boolean }>();
const emit = defineEmits<{ cancel: []; station: [] }>();
const { ticket, known, pendingUntil, problem } = props.access;
const description = ref(""), busy = ref(false), error = ref(""), now = ref(Date.now());
const renewing = ref(false);
const approved = computed(() => known.value && !renewing.value &&
  (!ticket.value || known.value.deviceId === ticket.value.deviceId) && !pendingUntil.value);
const remaining = computed(() => Math.min(300, Math.max(0, Math.ceil((pendingUntil.value - now.value) / 1000))));
const clock = computed(() => [Math.floor(remaining.value / 60), remaining.value % 60]
  .map(n => String(n).padStart(2, "0")).join(":"));
const qr = computed(() => {
  if (!ticket.value || !remaining.value) return "";
  const code = qrcode(0, "M");
  code.addData(ticket.value.qrPayload);
  code.make();
  return code.createDataURL(5, 4);
});
const timer = setInterval(() => (now.value = Date.now()), 1000);
onUnmounted(() => clearInterval(timer));
async function apply() {
  if (busy.value || !description.value.trim()) return;
  busy.value = true;
  error.value = "";
  try {
    const result = await pair(description.value.trim());
    await props.access.apply(result.ticket, result.privateKey);
    now.value = Date.now();
    renewing.value = false;
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : "浏览器无法保存设备凭证，请检查本站存储权限。";
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section class="web-card stack gate-form">
    <template v-if="approved">
      <div class="approved" role="status">
        <span><Check aria-hidden="true" /></span>
        <h2>设备授权成功</h2>
        <p>当前浏览器已获得签到台使用权限。</p>
      </div>
      <button data-button-kind="action" :disabled="entering" @click="emit('station')">
        <MonitorCheck aria-hidden="true" />进入签到台
      </button>
      <button v-if="!ticket" class="link" :disabled="entering" @click="renewing = true">重新申请授权</button>
    </template>
    <template v-else>
      <h2>设备授权</h2>
      <div v-if="remaining" class="waiting">
        <template v-if="ticket">
          <img class="qr" alt="设备授权二维码" :src="qr" />
          <strong class="code">{{ ticket.code }}</strong>
          <p>请会长或管理员在「设备管理」扫码或输入配对码。</p>
        </template>
        <p v-else>已提交申请。如需新的配对码，可在本次申请过期后重新申请。</p>
        <div class="progress">
          <span role="status"><LoaderCircle aria-hidden="true" />等待授权中…</span>
          <small>剩余 {{ clock }}</small>
        </div>
      </div>
      <form v-else @submit.prevent="apply">
        <p v-if="pendingUntil" role="status">配对码已过期，请重新申请。</p>
        <label>设备用途<input v-model="description" maxlength="80" required placeholder="填写位置和用途，供审批人核对" /></label>
        <button data-button-kind="action" :disabled="busy || !description.trim()">
          {{ pendingUntil || renewing ? "重新申请" : "申请配对码" }}
        </button>
      </form>
      <p v-if="error || problem" role="alert">{{ error || problem }}</p>
    </template>
    <button class="link" :disabled="busy || entering" @click="emit('cancel')">返回登录</button>
  </section>
</template>
<style scoped>
.waiting, .approved { display: grid; justify-items: center; text-align: center; gap: 12px; }
.qr {
  width: min(180px, 100%);
  image-rendering: pixelated;
  border: 6px solid white;
  border-radius: var(--web-inner);
  box-shadow: 0 0 0 1px var(--web-hairline);
}
.code { font-size: 28px; letter-spacing: .18em; padding-left: .18em; }
.progress {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 6px;
  width: 100%;
  padding: 12px 16px;
  border-radius: var(--web-inner);
  background: var(--web-group);
  color: var(--theme-accent);
}
.progress span { display: inline-flex; align-items: center; gap: 8px; }
.progress svg { width: 16px; height: 16px; }
.approved span {
  display: grid;
  place-items: center;
  width: 58px;
  height: 58px;
  background: #168454;
  color: white;
  border-radius: 50%;
}
.approved svg { width: 32px; height: 32px; }
@media (prefers-reduced-motion: no-preference) {
  .progress svg { animation: spin 1.2s linear infinite; }
  .approved span { animation: pop 260ms ease-out; }
}
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes pop { from { opacity: 0; transform: scale(.8); } }
</style>
