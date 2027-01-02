<script setup lang="ts">
import { ref, shallowRef, onMounted, onUnmounted } from "vue";
import { ArrowRight, ChevronDown, Info, MonitorCheck, ShieldCheck, UserRound } from "@lucide/vue";
import { applyAppearanceAttributes, resolveAppearance } from "../../appearance/appearanceRegistry";
import type { Role } from "../../shared/types";
import { ApiError, sessionClient, type Client, type Options } from "../api/client";
import StationPage from "../kiosks/StationPage.vue";
import DevicePairing from "../devices/DevicePairing.vue";
import { useDeviceAccess } from "../kiosks/deviceAccess";
import type { Credential } from "../kiosks/connection";
import UpdateNotice from "../ui/UpdateNotice.vue";
import LocalWorkspace from "./LocalWorkspace.vue";
import type { DatabaseWorkspace } from "./workspace";
import "../ui/surfaces.css";
import "../ui/work.css";

import { accountApi, publicApi, type Identity as WebIdentity } from "../api/access";
const { live = false } = defineProps<{ live?: boolean }>();
const station = shallowRef<Credential>();
const access = useDeviceAccess(() => live && !station.value);
const { known } = access;
const pairing = ref(false), showHint = ref(false), booting = ref(live);
function enterStation(key: Credential) {
  clear();
  pairing.value = false;
  access.ticket.value = undefined;
  access.pause();
  station.value = key;
  history.replaceState(null, "", "/");
}
function leaveStation() {
  station.value = undefined;
  void access.refresh();
}
async function openStation() {
  if (busy.value || !known.value) return;
  busy.value = true;
  try {
    const key = await access.refresh();
    if (key) enterStation(key);
    else error.value = "未能确认设备授权，请检查设备状态。";
  } finally {
    busy.value = false;
  }
}
async function boot() {
  if (live) {
    const key = await access.refresh();
    booting.value = false;
    if (key && !new URLSearchParams(location.search).has("view")) return enterStation(key);
  }
  await connect();
}
const replacement = ref(""),
  repeated = ref(""),
  message = ref("");
interface Identity {
  mustChangePassword?: boolean;
  minimumPasswordLength?: number;
  id: number;
  role: Role;
  sessionVersion: string;
  expiresAt: number;
}
const account = ref(""),
  password = ref(""),
  error = ref(""),
  busy = ref(false);
const returning = ref(false);
const active = shallowRef<Identity>();
const data = shallowRef<DatabaseWorkspace>();
let client: Client;
let timer: number | undefined;
function clear(reason = "") {
  clearTimeout(timer);
  returning.value = false;
  showHint.value = false;
  data.value = undefined;
  active.value = undefined;
  account.value = password.value = replacement.value = repeated.value = message.value = "";
  error.value = reason;
  document.title = "计算机协会值班管理系统";
  applyAppearanceAttributes(resolveAppearance("CLASSIC"));
}
function bind(identity: Identity): Client {
  const send = sessionClient(identity.sessionVersion, () => active.value?.sessionVersion);
  return async <T,>(path: string, options?: Options) => {
    try {
      return await send<T>(path, options);
    } catch (e) {
      if (
        e instanceof ApiError &&
        e.status === 401 &&
        active.value === identity &&
        path !== "auth/verify" &&
        path !== "auth/change-password"
      )
        clear(e.message);
      throw e;
    }
  };
}
async function connect(login = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    let identity: Identity;
    if (live) {
      const result: WebIdentity = login
        ? await publicApi.login(account.value, password.value)
        : await publicApi.session();
      identity = { ...result, expiresAt: Date.parse(result.expiresAt) };
    } else {
      const res = await fetch(login ? "/api/auth/login" : "/api/auth/session", {
        credentials: "same-origin",
        cache: "no-store",
        redirect: "error",
        ...(login
          ? {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ studentNo: account.value, password: password.value }),
            }
          : {}),
      });
      if (!res.ok) throw new ApiError(res.status);
      identity = await res.json();
    }
    if (!Number.isFinite(identity.expiresAt) || identity.expiresAt <= Date.now()) throw new ApiError(401);
    if (
      !login &&
      active.value?.sessionVersion === identity.sessionVersion &&
      (data.value || identity.mustChangePassword)
    )
      return;
    clear();
    active.value = identity;
    client = bind(identity);
    timer = window.setTimeout(() => clear("登录已过期，请重新登录。"), identity.expiresAt - Date.now());
    if (identity.mustChangePassword) return;
    const result = await client<Omit<DatabaseWorkspace, "userId">>(live ? "me/workspace" : "local/workspace");
    if (!result.members.some((person) => person.id === identity.id)) throw new Error();
    data.value = { ...result, userId: identity.id };
  } catch (e) {
    if (!login && e instanceof ApiError && e.status === 401) {
      // 首次查询可能晚于浏览器自动填充或手动输入。
      if (active.value) clear("登录已失效，请重新登录。");
      return;
    }
    if (active.value) clear("无法读取工作区，请检查服务后重新登录。");
    else if (login && e instanceof ApiError && e.status === 401) error.value = "学号或密码不正确，或账号已停用。";
    else if (login && e instanceof ApiError && e.status === 403) error.value = "请使用已完成初次改密的有效账号。";
    else error.value = e instanceof ApiError ? e.message : "无法连接本机数据库，请检查服务后重试。";
  } finally {
    if (login) password.value = "";
    busy.value = false;
  }
}
async function logout(toStation = false) {
  if (busy.value) return;
  busy.value = true;
  returning.value = toStation;
  error.value = "";
  data.value = undefined;
  try {
    await client("auth/logout", { method: "POST", body: {} });
    if (!toStation) return clear();
    const key = await access.refresh();
    if (key) enterStation(key);
    else clear("已退出账号，暂时无法确认设备授权，请检查设备状态。");
  } catch {
    if (toStation && active.value) error.value = "未能确认账号已退出，请检查网络并重试。";
    else clear("无法确认会话已注销，请检查服务后重新登录。");
  } finally {
    busy.value = false;
  }
}
async function changePassword() {
  if (!active.value || busy.value) return;
  if (replacement.value !== repeated.value) {
    error.value = "两次输入的新密码不一致。";
    return;
  }
  if (replacement.value === password.value) {
    error.value = "新密码不能与原密码相同。";
    return;
  }
  busy.value = true;
  try {
    await accountApi(client).change(password.value, replacement.value);
    clear();
    message.value = "密码已修改，请使用新密码登录。";
  } catch (e) {
    error.value = e instanceof ApiError && e.status !== 401 ? e.message : "请核对当前密码，或退出后重新登录。";
  } finally {
    busy.value = false;
  }
}
function check() {
  if (document.hidden || booting.value || busy.value || returning.value || station.value) return;
  void access.refresh();
  if (active.value) void connect();
}
onMounted(() => {
  clear();
  void boot();
  window.addEventListener("focus", check);
  document.addEventListener("visibilitychange", check);
});
onUnmounted(() => {
  clearTimeout(timer);
  window.removeEventListener("focus", check);
  document.removeEventListener("visibilitychange", check);
});
</script>
<template>
  <main v-if="booting" aria-busy="true"></main>
  <StationPage v-else-if="station" :device-id="station.deviceId" :credential="station" @login="leaveStation" />
  <LocalWorkspace
    v-else-if="active && data"
    :minimum="active.minimumPasswordLength"
    :version="live ? active.sessionVersion : undefined"
    @expired="clear($event)"
    :role="active.role"
    :database="data"
    :client="client"
    :can-use-station="!!known"
    @station="logout(true)"
    @logout="logout()"
  />
  <main v-else class="gate work">
    <div class="gate-wrap">
      <header class="gate-title">
        <img width="54" height="54" src="/brand/ca-logo-transparent.svg" alt="协会会徽" />
        <h1>计算机协会值班管理系统</h1>
      </header>
      <section v-if="returning" class="web-card stack gate-form">
        <p v-if="error" role="alert">{{ error }}</p>
        <p v-else role="status">正在退出账号…</p>
        <button v-if="error" data-button-kind="action" :disabled="busy" @click="logout(true)">重试退出</button>
      </section>
      <DevicePairing v-else-if="pairing" :access="access" :entering="busy" @cancel="pairing = false" @station="openStation" />
      <section v-else-if="active?.mustChangePassword" class="web-card stack gate-form">
        <h2>首次登录，请修改密码</h2>
        <form @submit.prevent="changePassword">
          <label
            >当前密码<input type="password" v-model="password" required autocomplete="current-password" maxlength="128"
          /></label>
          <label
            >新密码（至少 {{ active.minimumPasswordLength }} 位）<input
              type="password"
              v-model="replacement"
              required
              autocomplete="new-password"
              :minlength="active.minimumPasswordLength"
              maxlength="128"
          /></label>
          <label
            >确认新密码<input type="password" v-model="repeated" required autocomplete="new-password" maxlength="128"
          /></label>
          <p v-if="error" role="alert">{{ error }}</p>
          <button data-button-kind="action" :disabled="busy">修改密码</button>
          <button type="button" data-button-kind="entry" :disabled="busy" @click="logout()">退出登录</button>
        </form>
      </section>
      <section v-else class="web-card stack gate-form">
        <h2><UserRound aria-hidden="true" />账号登录</h2>
        <p v-if="message" role="status">{{ message }}</p>
        <form @submit.prevent="connect(true)">
          <label
            >学号<input v-model.trim="account" required inputmode="numeric" maxlength="32" autocomplete="username"
          /></label>
          <label
            >密码<input v-model="password" required type="password" maxlength="256" autocomplete="current-password"
          /></label>
          <div v-if="live" class="password-help">
            <button type="button" class="hint-toggle" :aria-expanded="showHint" aria-controls="password-example"
              @click="showHint = !showHint">
              <Info aria-hidden="true" />初始密码说明<ChevronDown aria-hidden="true" />
            </button>
            <div v-show="showHint" id="password-example" class="hint-body">
              <strong>姓名拼音首字母小写 + 学号后六位</strong>
              <p>例如，李华的学号是 <b>1001123456</b>，初始密码为 <b>lh123456</b>。</p>
              <p>首次登录后请修改密码。已改密请使用新密码登录。</p>
            </div>
          </div>
          <p v-if="error" role="alert">{{ error }}</p>
          <button data-button-kind="action" :disabled="busy">{{ busy ? "正在连接…" : "登录" }}<ArrowRight /></button>
        </form>
        <footer v-if="live" class="device-actions">
          <small>忘记密码请联系管理员重置。</small>
          <div class="actions">
            <button v-if="known" type="button" data-button-kind="entry" :disabled="busy" @click="openStation">
              <MonitorCheck aria-hidden="true" />进入签到台
            </button>
            <button type="button" :disabled="busy" data-button-kind="entry" @click="pairing = true">
              <ShieldCheck aria-hidden="true" />设备授权
            </button>
          </div>
        </footer>
        <small v-else>本机数据库 · 只读　请使用原系统已改密的账号。</small>
      </section>
    </div>
  </main>
  <UpdateNotice v-if="live" />
</template>
<style scoped src="./gate.css"></style>
