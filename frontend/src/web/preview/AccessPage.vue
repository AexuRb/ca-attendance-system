<script setup lang="ts">
import { computed, ref, watch } from "vue";
import qrcode from "qrcode-generator";
import { ArrowRight, MonitorCheck, RefreshCw, LockKeyhole, MonitorPause, CircleAlert, ShieldCheck, UserRound } from "@lucide/vue";
import type { Role } from "../../shared/types";
import { roleLabel } from "../../app/adminNavigation";
import type { Brand } from "../settings/settings";
import { actors, useWorkspace } from "./workspace";
import PasswordForm from "../business/PasswordForm.vue";
import Confirm from "../ui/Confirm.vue";
import Layer from "../ui/Layer.vue";

const props = defineProps<{ screen: string; brand?: Brand; reason: string }>();
const emit = defineEmits<{
  signIn: [role: Role, first: boolean];
  change: [screen: string];
  station: [id: string];
  back: [];
}>();
const w = useWorkspace(),
  d = w.data,
  devices = w.devices.state;
const role = ref<Role>(w.role()),
  scenario = ref("normal"),
  error = ref(""),
  forgot = ref(false),
  takeover = ref(false);
const pair = computed(() => devices.pending);
const remaining = computed(() => Math.max(0, Math.ceil(((pair.value?.expiresAt || 0) - d.now) / 1000)));
const qr = computed(() => {
  if (!pair.value || !remaining.value) return "";
  const code = qrcode(0, "M");
  code.addData("ca-pair:1:" + pair.value.code + ":" + pair.value.deviceId);
  code.make();
  return code.createDataURL(5, 4);
});
const states: Record<string, [string, string]> = {
  denied: ["没有访问权限", "当前角色无法访问这个页面，请返回自己的工作区。"],
  failure: ["页面加载失败", "暂时未能读取页面内容，请重试。"],
  unavailable: ["服务暂不可用", "请稍后重试，仍有问题请联系管理员。"],
  expired: ["登录已失效", "为保护账号，请重新登录。"],
  occupied: ["签到台正在使用", "接管后，原标签页将失去登记权限。"],
  suspended: ["设备授权已暂停", "请联系会长或管理员恢复授权。"],
  outdated: ["设备授权已过期", "需要重新申请设备授权。"],
  unassigned: ["等待配置签到任务", "请联系会长或管理员选择值班或培训场次。"],
};
watch(
  () => props.screen,
  () => {
    error.value = "";
    scenario.value = "normal";
    role.value = w.role();
  },
);
function login() {
  if (scenario.value === "wrong") {
    error.value = "学号或密码不正确。";
    return;
  }
  if (scenario.value === "locked" || scenario.value === "disabled") {
    error.value = scenario.value === "locked" ? "账号已锁定，请稍后重试或联系管理员。" : "账号已停用，请联系管理员。";
    return;
  }
  emit("signIn", role.value, scenario.value === "first");
}
function apply() {
  if (d.policy.enabled) {
    error.value = d.policy.message;
    return;
  }
  w.devices.apply();
  emit("change", "pair");
}
</script>
<template>
  <main class="gate work">
    <div class="gate-wrap">
      <header class="gate-title">
        <img
          width="54"
          height="54"
          :src="brand?.logoPng ? 'data:image/png;base64,' + brand.logoPng : '/brand/ca-logo-transparent.svg'"
          alt="协会会徽"
        />
        <h1>{{ brand?.systemName || "计算机协会值班管理系统" }}</h1>
      </header>
      <div v-if="d.policy.enabled" class="note warning">{{ d.policy.message }}</div>
      <p v-if="reason" role="status" class="note">{{ reason }}</p>
      <div class="welcome" v-if="screen === 'login'">
        <section class="web-card stack gate-form">
          <h2>
            <UserRound aria-hidden="true" />
            账号登录
          </h2>
          <form @submit.prevent="login">
            <label>
              学号 · 选择预览身份
              <select aria-label="预览身份" v-model="role">
                <option v-for="k in ['MEMBER', 'MINISTER', 'PRESIDENT', 'ADMIN'] as const" :key="k" :value="k">
                  {{ d.members.find((m) => m.id === actors[k])?.studentNo }} · {{ roleLabel(k) }}
                </option>
              </select>
            </label>
            <label>
              密码 · 选择预览场景
              <select aria-label="登录场景" v-model="scenario">
                <option value="normal">••••••••　常规登录</option>
                <option value="wrong">密码错误</option>
                <option value="first">首次登录</option>
                <option value="locked">账号锁定</option>
                <option value="disabled">账号停用</option>
              </select>
            </label>
            <p v-if="error" role="alert">{{ error }}</p>
            <button data-button-kind="action">
              进入预览
              <ArrowRight />
            </button>
          </form>
          <div class="bar">
            <small>无需输入学号或密码</small>
            <button class="link" @click="forgot = true">忘记密码</button>
          </div>
        </section>
      </div>
      <section v-else-if="screen === 'first'" class="web-card stack single">
        <PasswordForm first @done="d.signOut = '密码已修改，请重新登录'" />
        <button class="link" @click="d.signOut = '已退出首次登录流程'">退出登录</button>
      </section>
      <section v-else-if="screen === 'pair'" class="web-card stack single">
        <h2>
          <MonitorCheck />
          申请签到设备授权
        </h2>
        <template v-if="pair && qr">
          <p>请会长或管理员在设备管理中扫描二维码或输入配对码。</p>
          <img class="qr" alt="本地预览配对码" :src="qr" />
          <strong class="pair-code">{{ pair.code }}</strong>
          <p class="center">{{ pair.description }} · {{ remaining }} 秒后失效</p>
          <button data-button-kind="entry" @click="emit('signIn', 'ADMIN', false)">以管理员预览审批</button>
        </template>
        <template v-else-if="w.devices.paired()">
          <p>此浏览器已授权。</p>
          <button data-button-kind="action" @click="emit('station', w.devices.paired()!.id)">查看签到任务</button>
        </template>
        <template v-else>
          <p>{{ pair ? "配对码已过期，请重新申请。" : "仅在指定的现场电脑上申请，设备授权与个人账号相互独立。" }}</p>
          <button data-button-kind="action" @click="apply">{{ pair ? "重新申请" : "申请配对码" }}</button>
        </template>
        <button class="link" @click="emit('change', 'login')">返回登录</button>
      </section>
      <section class="web-card stack single message" v-else>
        <span class="state-icon" aria-hidden="true">
          <LockKeyhole v-if="screen === 'denied' || screen === 'expired'" />
          <MonitorPause v-else-if="['occupied', 'suspended', 'outdated', 'unassigned'].includes(screen)" />
          <CircleAlert v-else />
        </span>
        <h2>{{ states[screen]?.[0] || "页面不存在" }}</h2>
        <p>{{ states[screen]?.[1] || "请检查页面地址。" }}</p>
        <button v-if="screen === 'occupied'" data-button-kind="action" @click="takeover = true">接管签到台</button>
        <button
          v-else-if="['outdated', 'suspended', 'unassigned'].includes(screen)"
          data-button-kind="action"
          @click="emit('change', screen === 'outdated' ? 'pair' : 'login')"
        >
          {{ screen === "outdated" ? "重新申请" : "返回登录" }}
        </button>
        <button v-else-if="screen === 'expired'" data-button-kind="action" @click="emit('change', 'login')">
          重新登录
        </button>
        <button v-else data-button-kind="action" @click="emit('back')">
          <RefreshCw />
          {{ screen === "denied" ? "返回工作区" : "重试" }}
        </button>
      </section>
      <p role="alert" v-if="error && screen !== 'login'">{{ error }}</p>
      <footer v-if="screen === 'login'" class="device-actions">
        <button v-if="w.devices.paired()" type="button" data-button-kind="entry" @click="emit('station', w.devices.paired()!.id)">
          <MonitorCheck aria-hidden="true" />进入签到台
        </button>
        <button type="button" data-button-kind="entry" @click="emit('change', 'pair')">
          <ShieldCheck aria-hidden="true" />设备授权
        </button>
      </footer>
      <Layer v-if="forgot" title="忘记密码" @close="forgot = false">
        <p>请线下联系管理员核实身份并重置密码。使用重置后的密码登录时，请先设置个人新密码。账号由协会统一建档。</p>
        <footer><button data-button-kind="action" @click="forgot = false">知道了</button></footer>
      </Layer>
      <Confirm
        v-if="takeover"
        title="接管当前设备？"
        danger
        @close="takeover = false"
        @confirm="emit('station', 'desk')"
      >
        <p>本次只模拟标签页接管，原页面不会再受理登记。</p>
      </Confirm>
    </div>
  </main>
</template>
<style scoped src="./gate.css"></style>
