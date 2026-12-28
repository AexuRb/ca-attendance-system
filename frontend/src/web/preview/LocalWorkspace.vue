<script setup lang="ts">
import { watch, computed, onUnmounted, provide, ref, watchEffect } from "vue";
import { MonitorCheck, RefreshCw } from "@lucide/vue";
import { applyAppearanceAttributes, resolveAppearance } from "../../appearance/appearanceRegistry";
import type { Role } from "../../shared/types";
import type { Client } from "../api/client";
import WebWorkspaceShell from "../WebWorkspaceShell.vue";
import { isPersonal, navigationForModules, personalLinks, type Destination } from "../navigation";
import { createWorkspace, workspaceKey, type DatabaseWorkspace } from "./workspace";
import { previewDevices } from "./devicesPreview";
import { previewKiosks } from "./kiosksPreview";
import HomePage from "../business/HomePage.vue";
import PeoplePage from "../business/PeoplePage.vue";
import SchedulePage from "../business/SchedulePage.vue";
import TrainingPage from "../business/TrainingPage.vue";
import RepairPage from "../business/RepairPage.vue";
import DutyPage from "../business/DutyPage.vue";
import StatisticsPage from "../business/StatisticsPage.vue";
import LogPage from "../business/LogPage.vue";
import DataPage from "../business/DataPage.vue";
import MePage from "../business/MePage.vue";

import SystemSettings from "../settings/SystemSettings.vue";
import { webSettings } from "../settings/settings";
import MaintenancePage from "../business/MaintenancePage.vue";
import DeviceManagement from "../devices/DeviceManagement.vue";
import KioskManagement from "../kiosks/KioskManagement.vue";
import NoticesPage from "../business/NoticesPage.vue";
import ServerBackups from "../business/ServerBackups.vue";
import { affairsApi } from "../api/affairs";
import { accountApi } from "../api/access";
import { message } from "../ui/work";
const { role, database, client, version, minimum, canUseStation } = defineProps<{
  role: Role;
  database: DatabaseWorkspace;
  client: Client;
  version?: string;
  minimum?: number;
  canUseStation?: boolean;
}>();
const settings = version ? webSettings(role, version) : undefined;
const supported = new Set([
  "MAINTENANCE",
  "DEVICES",
  "KIOSKS",
  "OVERVIEW",
  "REVIEWS",
  "ANNOUNCEMENTS",
  "ATTENDANCE",
  "STATISTICS",
  "SCHEDULES",
  "REPAIRS",
  "TRAINING",
  "MEMBERS",
  "SKILLS",
  "LOGS",
  "DATA",
  "BACKUP",
  "SETTINGS",
]);
const emit = defineEmits<{ logout: []; station: []; expired: [message: string] }>();
const personal = ["PROFILE", "MY_DUTY", "MY_TRAINING", "MY_DETAILS", "ACCOUNT"];
if (version) personal.push("NOTICES", "PREFERENCES", "SECURITY", "ABOUT");
const modules = database.modules.filter((m) => supported.has(m));
const links = [
  ...navigationForModules(modules).flatMap((g) => g.items),
  ...personalLinks.filter((item) => personal.includes(item.key)),
];
const requested = new URLSearchParams(location.search).get("view")?.toUpperCase();
const selected = ref<Destination>(
  links.find((item) => item.key === requested)?.key ?? (modules.includes("OVERVIEW") ? "OVERVIEW" : "PROFILE"),
);
const title = computed(() => links.find((item) => item.key === selected.value)?.label ?? "工作区");
const lastAdmin = ref<Destination>(isPersonal(selected.value) ? "OVERVIEW" : selected.value);
const palette = ref("CLASSIC");
const theme = computed(() => resolveAppearance(palette.value));
watchEffect(() => {
  applyAppearanceAttributes(theme.value);
  document.title = title.value + " · 计算机协会值班管理系统";
  history.replaceState(null, "", "/?view=" + selected.value.toLowerCase());
});
const currentPage = ref<{ guard: (next: () => void) => void }>();
function guard(next: () => void) {
  if (currentPage.value?.guard) currentPage.value.guard(next);
  else next();
}
function navigate(target: Destination) {
  if (selected.value === target) return;
  if (!links.some((item) => item.key === target)) return;
  guard(() => {
    if (!isPersonal(target)) lastAdmin.value = target;
    selected.value = target;
  });
}
function refresh() {
  guard(() => location.reload());
}
const devices = previewDevices(() => role, true, version && modules.includes("DEVICES") ? client : undefined);
const w = createWorkspace(() => role, devices, navigate, database, version ? client : undefined);
devices.hooks.write = w.write;
provide(workspaceKey, w);
const kiosks = previewKiosks(() => role, devices, w);
kiosks.state.weekdays = database.weekdays ?? [];
kiosks.state.periods = database.periods ?? [];
if (database.policy) kiosks.state.policy = database.policy;
let reloading = false;
async function loadDevices() {
  if (reloading || !devices.remote || !["TRAINING", "KIOSKS", "DEVICES", "MAINTENANCE"].includes(selected.value))
    return;
  reloading = true;
  try {
    await devices.reload();
  } catch (e) {
    w.notify(message(e));
  } finally {
    reloading = false;
  }
}
watch(selected, loadDevices, { immediate: true });
const heartbeat = window.setInterval(() => {
  if (!document.hidden) void loadDevices();
}, 20000);
onUnmounted(() => clearInterval(heartbeat));
const noticesApi = version ? affairsApi(client) : undefined;
let noticeRequest = 0;
async function loadNotices() {
  const request = ++noticeRequest;
  const manage = selected.value === "ANNOUNCEMENTS";
  if (!noticesApi || (!manage && !["OVERVIEW", "PROFILE", "NOTICES"].includes(selected.value))) return;
  const initial = w.data.notices.slice();
  const items: typeof w.data.notices = [];
  for (let page = 1; ; page++) {
    const rows = manage
      ? (await noticesApi.manage(page)).map(({ notice, state, revision, publicVisible }) => ({
          ...notice,
          state,
          revision,
          publicVisible,
        }))
      : (await noticesApi.feed(page)).map((n) => ({
          ...n,
          revision: 0,
          state: "PUBLISHED" as const,
          publicVisible: false,
        }));
    if (request !== noticeRequest) return;
    items.push(...rows);
    if (rows.length < 20) break;
  }
  // 管理员可能在列表返回前完成发布，不能用先前的响应覆盖新内容。
  if (initial.length !== w.data.notices.length || initial.some((n, i) => n !== w.data.notices[i])) return;
  w.data.notices.splice(0, w.data.notices.length, ...items);
}
if (version) {
  if (minimum) w.data.rules.passwordLength = minimum;
  watch(
    () => w.data.prefs[w.who().id]?.motion,
    (m) => {
      document.documentElement.dataset.previewMotion = m || "";
    },
  );
  function refreshNotices() {
    void loadNotices().catch((e) => w.notify(message(e)));
  }
  watch(selected, (view, previous) => {
    if (view === "ANNOUNCEMENTS" || previous === "ANNOUNCEMENTS") w.data.notices.splice(0);
    refreshNotices();
  }, { immediate: true, flush: "sync" });
  function refreshFeed() {
    if (!document.hidden && selected.value !== "ANNOUNCEMENTS") refreshNotices();
  }
  const timer = window.setInterval(refreshFeed, 60000);
  document.addEventListener("visibilitychange", refreshFeed);
  onUnmounted(() => {
    ++noticeRequest;
    clearInterval(timer);
    document.removeEventListener("visibilitychange", refreshFeed);
  });
  void accountApi(client)
    .prefs()
    .then((p) => {
      palette.value = p.effectiveTheme;
      w.data.prefs[w.who().id] = {
        theme: p.theme ?? "",
        motion: p.animations == null ? "" : p.animations ? "on" : "off",
      };
    })
    .catch((e) => w.notify(message(e)));
}
watch(
  () => w.data.signOut,
  (msg) => {
    if (version && msg) emit("expired", msg);
  },
);
const clock = window.setInterval(() => (w.data.now = Date.now()), 1000);
onUnmounted(() => clearInterval(clock));
</script>
<template>
  <WebWorkspaceShell
    :modules="modules"
    :personal-modules="personal"
    :current="selected"
    :title="title"
    :name="w.who().name"
    :role="role"
    :theme="theme.id"
    @theme="palette = $event"
    @navigate="navigate"
    :can-use-station="canUseStation"
    @station="guard(() => emit('station'))"
    @return-admin="navigate(lastAdmin)"
    @logout="guard(() => emit('logout'))"
  >
    <template #actions
      ><button
        class="view"
        data-button-kind="entry"
        title="重新读取数据库"
        :aria-label="version ? '刷新数据' : '刷新本机只读数据'"
        @click="refresh"
      >
        <RefreshCw />{{ version ? "刷新" : "只读" }}
      </button></template
    >
    <template #default>
      <div v-if="w.data.notice" role="status" class="work-toast">{{ w.data.notice }}</div>
      <HomePage
        v-if="selected === 'OVERVIEW' || selected === 'PROFILE'"
        :key="selected"
        :mine="selected === 'PROFILE'"
        :rules="kiosks.state"
      />
      <MaintenancePage v-else-if="version && selected === 'MAINTENANCE'" ref="currentPage" />
      <DeviceManagement v-else-if="version && selected === 'DEVICES'" :source="devices" :role="role" />
      <KioskManagement
        v-else-if="version && selected === 'KIOSKS'"
        ref="currentPage"
        :source="kiosks"
        :role="role"
        @devices="navigate('DEVICES')"
      />
      <PeoplePage v-else-if="selected === 'MEMBERS' || selected === 'SKILLS'" />
      <TrainingPage ref="currentPage" v-else-if="selected === 'TRAINING'" />
      <SchedulePage v-else-if="selected === 'SCHEDULES'" :source="kiosks" />
      <DutyPage
        v-else-if="['REVIEWS', 'ATTENDANCE', 'MY_DUTY'].includes(selected)"
        :key="selected"
        :source="kiosks"
        :mine="selected === 'MY_DUTY'"
        :queue="selected === 'REVIEWS'"
      />
      <StatisticsPage v-else-if="selected === 'STATISTICS'" :source="kiosks" />
      <RepairPage v-else-if="selected === 'REPAIRS'" />
      <LogPage v-else-if="selected === 'LOGS'" />
      <DataPage
        ref="currentPage"
        v-else-if="selected === 'DATA'"
        :client="client"
        :read-only="!version"
        @imported="w.refresh"
      />
      <ServerBackups
        v-else-if="version && selected === 'BACKUP'"
        :client="client"
        @restored="$emit('expired', '恢复已完成，请重新登录并重新授权签到设备。')"
      />
      <NoticesPage
        v-else-if="selected === 'NOTICES' || selected === 'ANNOUNCEMENTS'"
        :key="selected"
        :manage="selected === 'ANNOUNCEMENTS'"
        :api="noticesApi"
      />
      <SystemSettings
        ref="currentPage"
        v-else-if="settings && selected === 'SETTINGS'"
        :role="role"
        :source="settings"
        @signed-out="$emit('expired', '请重新登录。')"
        @appearance="palette = $event"
      />
      <MePage
        ref="currentPage"
        v-else-if="['MY_DETAILS', 'MY_TRAINING', 'PREFERENCES', 'SECURITY', 'ABOUT'].includes(selected)"
        :key="selected"
        :section="selected"
        @palette="palette = $event"
      />
      <section v-else-if="selected === 'ACCOUNT'" class="work web-card account-links">
        <button @click="navigate('MY_DETAILS')">个人资料</button>
        <button v-if="version" @click="navigate('SECURITY')">账号安全</button>
        <button v-if="version" @click="navigate('PREFERENCES')">个性化设置</button>
        <button v-if="version" @click="navigate('NOTICES')">协会公告</button>
        <button v-if="version" @click="navigate('ABOUT')">关于系统</button>
        <button v-if="modules.length" @click="navigate(lastAdmin)">返回管理后台</button>
        <button v-if="canUseStation" class="mobile-station" data-button-kind="entry" @click="guard(() => emit('station'))">
          <MonitorCheck aria-hidden="true" />返回签到台
        </button>
        <button class="danger" @click="$emit('logout')">退出登录</button>
      </section>
    </template>
  </WebWorkspaceShell>
</template>
<style scoped src="./preview.css"></style>
