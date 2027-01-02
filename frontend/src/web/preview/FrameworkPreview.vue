<script setup lang="ts">
import { watch, onErrorCaptured, onBeforeUnmount, computed, provide, ref, watchEffect } from "vue";
import { ArrowLeft, Check, ChevronDown, ChevronRight, LogOut, UsersRound } from "@lucide/vue";
import HomePage from "../business/HomePage.vue";
import MePage from "../business/MePage.vue";
import AccessPage from "./AccessPage.vue";
import { stamp } from "../ui/work";
import { applyAppearanceAttributes, resolveAppearance } from "../../appearance/appearanceRegistry";
import { roleLabel } from "../../app/adminNavigation";
import type { Role } from "../../shared/types";
import WebWorkspaceShell from "../WebWorkspaceShell.vue";
import { accountLinks, isPersonal, navigationForModules, personalLinks, type Destination, type WebModule } from "../navigation";

import SystemSettings from "../settings/SystemSettings.vue";
import type { Brand } from "../settings/settings";
import { previewSettings } from "./settingsPreview";
import DeviceManagement from "../devices/DeviceManagement.vue";
import { previewDevices } from "./devicesPreview";
import KioskManagement from "../kiosks/KioskManagement.vue";
import { previewKiosks } from "./kiosksPreview";
import StationPage from "../kiosks/StationPage.vue";
import { stationPreview } from "./stationPreview";
import Confirm from "../ui/Confirm.vue";
import { archives } from "./operations";
import { createWorkspace, workspaceKey } from "./workspace";
import TrainingPage from "../business/TrainingPage.vue";
import SchedulePage from "../business/SchedulePage.vue";
import DutyPage from "../business/DutyPage.vue";
import NoticesPage from "../business/NoticesPage.vue";
import RepairPage from "../business/RepairPage.vue";
import StatisticsPage from "../business/StatisticsPage.vue";
import DataPage from "../business/DataPage.vue";
import MaintenancePage from "../business/MaintenancePage.vue";
import LogPage from "../business/LogPage.vue";
import BackupPage from "../business/BackupPage.vue";
import PeoplePage from "../business/PeoplePage.vue";
import "../ui/surfaces.css";
import "../ui/work.css";

// Preview roles never use real sessions or accounts.
const staff: WebModule[] = ["OVERVIEW", "REVIEWS", "ATTENDANCE", "STATISTICS", "SCHEDULES", "REPAIRS"];
const leaders: WebModule[] = [
  ...staff,
  "ANNOUNCEMENTS",
  "KIOSKS",
  "MEMBERS",
  "TRAINING",
  "SETTINGS",
  "DEVICES",
  "DATA",
  "BACKUP",
];
const modules: Record<Role, WebModule[]> = {
  ADMIN: [...leaders, "LOGS", "MAINTENANCE"],
  PRESIDENT: leaders,
  MINISTER: [...staff, "SKILLS"],
  MEMBER: [],
};
const query = new URLSearchParams(location.search);
const view = query.get("view");
const memberPreview = view === "member";
// Old bookmarks lead to the section that now contains the information.
const requested = view === "my_skills" ? "PROFILE" : view === "credits" ? "ABOUT" : view?.toUpperCase();
const previewRole = query.get("role")?.toUpperCase();
const startingRole: Role = memberPreview
  ? "MEMBER"
  : previewRole === "MINISTER" || previewRole === "PRESIDENT" || previewRole === "MEMBER"
    ? previewRole
    : "ADMIN";
const role = ref<Role>(startingRole);
const initial = modules[startingRole].find((key) => key === (view === "station" ? "KIOSKS" : requested));
const selected = ref<Destination | undefined>(
  personalLinks.find((link) => link.key === requested)?.key ??
    (startingRole === "MEMBER" ? "PROFILE" : (initial ?? "OVERVIEW")),
);
const lastAdmin = ref<WebModule | undefined>(initial);
const screens = [
  "login",
  "pair",
  "first",
  "expired",
  "denied",
  "unavailable",
  "failure",
  "occupied",
  "suspended",
  "outdated",
  "unassigned",
];
const screen = ref(
  view && screens.includes(view)
    ? view
    : view && !memberPreview && !initial && view !== "station" && !personalLinks.some((l) => l.key === requested)
      ? "denied"
      : "",
);
const reason = ref("");
const settings = ref<InstanceType<typeof SystemSettings>>();

const devices = previewDevices(() => role.value);
const workspace = createWorkspace(() => role.value, devices, navigate);
provide(workspaceKey, workspace);
const clock = window.setInterval(() => (workspace.data.now = Date.now()), 1000);
onBeforeUnmount(() => clearInterval(clock));
devices.hooks.write = workspace.write;
devices.hooks.audit = (action, name) => workspace.audit("设备管理", action, name);
const source = previewSettings(
  () => role.value,
  (terms) => (workspace.data.terms = terms),
  (key, state) => {
    workspace.audit("系统设置", "更新设置", key);
    if (key === "security") {
      workspace.data.rules = { ...state.security.value };
      workspace.data.online = [];
      workspace.data.signOut = "安全设置已更新，请重新登录";
    }
  },
  workspace.write,
);
const kiosks = previewKiosks(() => role.value, devices, workspace);
const backups = archives(kiosks);
workspace.protect.beforeDelete = () => backups.create("删除前快照");
const station = stationPreview(kiosks);
const deviceId = ref(view === "station" ? (query.get("device") ?? "desk") : undefined);
const fromPublic = ref(view === "station");
const business = ref<{ guard?: (action: () => void) => void }>();
const stationPage = ref<InstanceType<typeof KioskManagement>>();
function guard(action: () => void) {
  const page = settings.value ?? stationPage.value ?? business.value;
  if (page?.guard) page.guard(action);
  else action();
}
const brand = ref<Brand>();
const globalTheme = ref("CLASSIC");

const title = computed(() => {
  if (screen.value) return "账号与设备";
  if (deviceId.value !== undefined) return "现场签到台";
  if (selected.value === "SETTINGS" && settings.value?.editingCredits) return "编辑鸣谢";
  const links = isPersonal(selected.value)
    ? personalLinks
    : navigationForModules(modules[role.value]).flatMap((group) => group.items);
  return links.find((link) => link.key === selected.value)?.label ?? "工作区";
});
function navigate(target: Destination) {
  if (!isPersonal(target) && !modules[role.value].includes(target)) {
    screen.value = "denied";
    return;
  }
  if (target === selected.value) return;
  const go = () => {
    if (!isPersonal(target)) lastAdmin.value = target;
    selected.value = target;
  };
  guard(go);
}
const d = workspace.data;
if (screen.value === "first") workspace.who().mustChangePassword = true;
onErrorCaptured(() => {
  if (screen.value === "failure") return;
  workspace.answer(false);
  exitDialog.value = false;
  deviceId.value = undefined;
  screen.value = "failure";
  return false;
});
const front = computed(() => deviceId.value !== undefined || !!screen.value);
const prefs = computed(() => d.prefs[workspace.who().id]);
const theme = computed(() =>
  resolveAppearance(front.value ? globalTheme.value : prefs.value?.theme || globalTheme.value),
);
const exitDialog = ref(false);
function palette(theme: string) {
  if (d.policy.enabled) return workspace.notify(d.policy.message);
  d.prefs[workspace.who().id] = { theme, motion: prefs.value?.motion || "" };
}
watchEffect(() => {
  document.documentElement.dataset.previewMotion = front.value ? "" : prefs.value?.motion || "";
});
function home() {
  screen.value = "";
  selected.value = role.value === "MEMBER" ? "PROFILE" : "OVERVIEW";
}
function showScreen(value: string) {
  reason.value = "";
  deviceId.value = undefined;
  screen.value = value;
}
function stationView(id: string) {
  screen.value = "";
  fromPublic.value = true;
  deviceId.value = id;
}
function signIn(next: Role, first = false) {
  const approve = screen.value === "pair";
  d.notice = "";
  role.value = next;
  const person = workspace.who();
  d.verifiedUntil = 0;
  if (person.locked || person.status !== "ACTIVE" || person.role !== next) {
    screen.value = "login";
    reason.value = "此预览账号已停用、锁定或角色已改变。请切换身份，或刷新重置。";
    return;
  }
  if (first) person.mustChangePassword = true;
  reason.value = "";
  if (person.mustChangePassword) {
    screen.value = "first";
    return;
  }
  const now = Date.now();
  const other = d.online
    .filter((s) => s.userId === person.id && !s.local && s.expires > now)
    .sort((a, b) => b.started - a.started);
  d.online = [
    ...d.online.filter((s) => s.userId !== person.id),
    ...other.slice(0, d.rules.maxSessions - 1),
    {
      userId: person.id,
      id: crypto.randomUUID(),
      agent: "当前浏览器",
      started: now,
      expires: now + d.rules.sessionHours * 3600000,
      local: true,
    },
  ];
  d.history.unshift({ userId: person.id, agent: "当前浏览器", action: "登录", time: stamp() });
  workspace.audit("账号安全", "登录", "本地预览");
  home();
  if (approve && modules[next].includes("DEVICES")) selected.value = "DEVICES";
  lastAdmin.value = next === "MEMBER" ? undefined : (selected.value as WebModule);
}
function logout(text: string) {
  const me = workspace.who();
  d.online = d.online.filter((s) => !(s.local && s.userId === me.id));
  workspace.audit("账号安全", "退出", text);
  d.history.unshift({ userId: me.id, agent: "当前浏览器", action: "退出", time: stamp() });
  d.verifiedUntil = 0;
  d.notice = "";
  workspace.answer(false);
  exitDialog.value = false;
  screen.value = "login";
  reason.value = text;
  deviceId.value = undefined;
}
watch(
  () => d.signOut,
  (value) => {
    if (!value) return;
    if (value.includes("快照")) source.restoreTerms(d.terms);
    logout(value);
    d.signOut = "";
  },
);
watch(
  () => d.now,
  (now) => {
    if (!front.value && d.online.some((s) => s.userId === workspace.who().id && s.local && s.expires <= now)) {
      logout("");
      screen.value = "expired";
    }
  },
);
if (!front.value) signInInitial();
function signInInitial() {
  d.history.push({ userId: workspace.who().id, agent: "当前浏览器", action: "登录", time: stamp() });
  workspace.audit("账号安全", "登录", "本地预览");
}
watchEffect(() => applyAppearanceAttributes(theme.value));
watchEffect(() => {
  document.title = title.value + " · " + (brand.value?.systemName ?? "计算机协会值班管理系统");
});
function changeView(event: Event) {
  const select = event.target as HTMLSelectElement;
  const next = select.value as Role;
  select.value = role.value;
  const change = () => {
    workspace.data.notice = "";
    workspace.data.verifiedUntil = 0;
    const current = selected.value;
    signIn(next);
    if (screen.value) return;
    lastAdmin.value = current && !isPersonal(current) && modules[next].includes(current) ? current : undefined;
    selected.value = next === "MEMBER" ? "PROFILE" : (lastAdmin.value ?? "OVERVIEW");
  };
  guard(change);
}
</script>

<template>
  <AccessPage
    v-if="screen"
    :screen="screen"
    :brand="brand"
    :reason="reason"
    @sign-in="signIn"
    @station="stationView"
    @change="showScreen"
    @back="home"
  />
  <StationPage
    v-else-if="deviceId !== undefined"
    :source="station"
    :device-id="deviceId"
    :brand="brand"
    @login="showScreen('login')"
    @back="fromPublic ? showScreen('login') : (deviceId = undefined)"
    :public-entry="fromPublic"
  />
  <WebWorkspaceShell
    v-else
    :brand="brand"
    :modules="modules[role]"
    :current="selected"
    :title="title"
    :name="workspace.who().name"
    :role="role"
    :theme="theme.id"
    @theme="palette"
    @navigate="navigate"
    @return-admin="navigate(lastAdmin || 'OVERVIEW')"
    @logout="guard(() => (exitDialog = true))"
  >
    <template #actions>
      <label class="view" data-button-kind="entry">
        <UsersRound />
        {{ roleLabel(role) }}视角
        <ChevronDown />
        <select :value="role" aria-label="预览角色" @change="changeView">
          <option v-for="(_, key) in modules" :key="key" :value="key">{{ roleLabel(key) }}视角</option>
        </select>
      </label>
    </template>
    <template #default>
      <div v-if="workspace.data.notice" role="status" class="work-toast">
        <Check />
        {{ workspace.data.notice }}
      </div>
      <p v-if="workspace.data.policy.enabled" class="work note" role="status">
        {{ workspace.data.policy.message }} · 当前仅可读取业务数据
      </p>
      <SystemSettings
        v-if="selected === 'SETTINGS' && modules[role].includes('SETTINGS')"
        :key="role"
        ref="settings"
        :verify="workspace.verify"
        :open-about="query.get('tab') === 'about'"
        :role="role"
        :source="source"
        @brand="brand = $event"
        @appearance="globalTheme = $event"
      />
      <DeviceManagement
        v-else-if="selected === 'DEVICES' && modules[role].includes('DEVICES')"
        :key="role"
        :role="role"
        :source="devices"
      />
      <KioskManagement
        v-else-if="selected === 'KIOSKS' && modules[role].includes('KIOSKS')"
        ref="stationPage"
        :key="role"
        :role="role"
        :source="kiosks"
        @devices="navigate('DEVICES')"
        @preview="
          fromPublic = false;
          deviceId = $event;
        "
      />
      <PeoplePage
        v-else-if="(selected === 'MEMBERS' || selected === 'SKILLS') && modules[role].includes(selected)"
        :key="role + selected"
      />
      <TrainingPage
        v-else-if="selected === 'TRAINING' && modules[role].includes(selected)"
        ref="business"
        :key="role"
      />
      <SchedulePage
        v-else-if="selected === 'SCHEDULES' && modules[role].includes(selected)"
        :key="role + selected"
        :source="kiosks"
      />
      <DutyPage
        v-else-if="(selected === 'ATTENDANCE' || selected === 'REVIEWS') && modules[role].includes(selected)"
        :key="role + selected"
        :source="kiosks"
        :queue="selected === 'REVIEWS'"
      />
      <NoticesPage
        v-else-if="selected === 'ANNOUNCEMENTS' && modules[role].includes(selected)"
        :key="role + selected"
        manage
      />
      <RepairPage v-else-if="selected === 'REPAIRS' && modules[role].includes(selected)" :key="role + selected" />
      <StatisticsPage
        v-else-if="selected === 'STATISTICS' && modules[role].includes(selected)"
        :key="role + selected"
        :source="kiosks"
      />
      <DataPage
        ref="business"
        v-else-if="selected === 'DATA' && modules[role].includes(selected)"
        :key="role + selected"
        :source="kiosks"
      />
      <MaintenancePage
        v-else-if="selected === 'MAINTENANCE' && modules[role].includes(selected)"
        :key="role + selected"
        :backups="backups"
        ref="business"
      />
      <LogPage v-else-if="selected === 'LOGS' && modules[role].includes(selected)" :key="role + selected" />
      <BackupPage
        v-else-if="selected === 'BACKUP' && modules[role].includes(selected)"
        :key="role + selected"
        :backups="backups"
        ref="business"
      />
      <DutyPage v-else-if="selected === 'MY_DUTY'" :key="role" :source="kiosks" mine />
      <NoticesPage v-else-if="selected === 'NOTICES'" />
      <div v-else-if="selected === 'ACCOUNT'" class="work">
        <section class="web-card account-links">
          <button v-for="link in accountLinks" :key="link.key" @click="navigate(link.key)">
            <component :is="link.icon" />{{ link.label }}<ChevronRight />
          </button>
        </section>
        <section class="web-card account-links">
          <button v-if="role !== 'MEMBER' && modules[role].length" @click="navigate(lastAdmin || 'OVERVIEW')">
            <ArrowLeft />返回管理后台
          </button>
          <button class="danger" @click="guard(() => (exitDialog = true))"><LogOut />退出登录</button>
        </section>
      </div>
      <MePage
        v-else-if="selected && isPersonal(selected) && selected !== 'PROFILE'"
        ref="business"
        :key="role + selected"
        :section="selected"
        :settings="source"
      />
      <HomePage
        v-else-if="selected === 'PROFILE' || (selected === 'OVERVIEW' && modules[role].includes(selected))"
        :key="role + selected"
        :mine="selected === 'PROFILE'"
        :rules="kiosks.state"
      />
      <section v-else class="work web-card">
        <h2>无法访问该页面</h2>
        <button data-button-kind="entry" @click="home">返回工作区</button>
      </section>
    </template>
  </WebWorkspaceShell>
  <Confirm
    v-if="workspace.data.verification"
    title="重新验证身份"
    action="模拟验证并继续"
    @close="workspace.answer(false)"
    @confirm="workspace.answer(true)"
  >
    <p>即将{{ workspace.data.verification }}。本机预览仅模拟验证，不接收密码。</p>
  </Confirm>
  <Confirm
    v-if="exitDialog"
    title="退出登录？"
    action="退出"
    @close="exitDialog = false"
    @confirm="logout('已退出当前账号')"
  >
    <p>设备授权将保留。下次使用需要重新登录。</p>
  </Confirm>
</template>

<style scoped src="./preview.css"></style>
