<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from "vue";
import { Building2, Check, Info, Palette, RotateCcw, Save, Settings2, ShieldCheck, Upload } from "@lucide/vue";
import { appearanceOptions } from "../../appearance/appearanceOptions";
import { resolveAppearance } from "../../appearance/appearanceRegistry";
import type { AppearanceId } from "../../appearance/appearanceTypes";
import type { Role } from "../../shared/types";
import { limits, SettingsError, type Brand, type Settings, type SettingsSource, type Writable } from "./settings";
import SchoolCalendar from "./SchoolCalendar.vue";
import SettingsDialog from "./SettingsDialog.vue";
import AboutSystem from "./AboutSystem.vue";
import CreditsPanel from "./CreditsPanel.vue";

const props = defineProps<{ verify?:(label:string,run:()=>void)=>void; role: Role; source: SettingsSource; openAbout?: boolean }>();
const emit = defineEmits<{ brand: [brand: Brand]; appearance: [id: AppearanceId]; signedOut: [] }>();
const admin = computed(() => props.role === "ADMIN");
const sections = [
  { key: "brand", label: "基本设置", icon: Settings2 },
  { key: "appearance", label: "外观设置", icon: Palette },
  { key: "security", label: "安全设置", icon: ShieldCheck },
  { key: "about", label: "关于系统", icon: Info },
] as const;
type Tab = typeof sections[number]["key"];
const tabs = computed(() => sections.filter(section => admin.value || section.key !== "security"));
const tab = ref<Tab>(props.openAbout ? "about" : "brand");
const root = ref<HTMLElement>();
const calendarEditor = ref<InstanceType<typeof SchoolCalendar>>();
const editingCredits = ref(false);
let aboutScroll = 0;
const saved = shallowRef<Partial<Settings>>({});
const draft = ref<Partial<Settings>>({});
const busy = ref(false), loading = ref(true);
const problem = ref(""), loadError = ref(""), notice = ref("");
const dialog = ref<"discard" | "appearance" | "security" | "verify">();
const password = ref(""), dialogError = ref("");
const logoInput = ref<HTMLInputElement>();
const changed = computed(() => {
  const key = editingCredits.value ? "credits" : tab.value;
  return admin.value && JSON.stringify(draft.value[key]) !== JSON.stringify(saved.value[key]);
});
const themeName = computed(() => appearanceOptions.find(x => x.id === saved.value.appearance?.appearance)?.label);
let pendingLeave: (() => void) | undefined;
let noticeTimer: ReturnType<typeof setTimeout>;
function message(e: unknown) {
  return e instanceof SettingsError ? e.message : "暂时无法完成操作，请稍后重试。";
}
function notify(text: string) {
  clearTimeout(noticeTimer);
  notice.value = text;
  noticeTimer = setTimeout(() => notice.value = "", 3000);
}
function guard(action: () => void) {
  if (busy.value) return;
  if (!changed.value && !calendarEditor.value?.dirty) return action();
  pendingLeave = action;
  dialog.value = "discard";
}
defineExpose({ guard, editingCredits });
async function showEditor(edit: boolean) {
  if (!admin.value || !saved.value.credits) return;
  const main = root.value?.closest("main");
  if (edit) aboutScroll = main?.scrollTop ?? 0;
  else draft.value.credits = structuredClone(saved.value.credits);
  problem.value = "";
  editingCredits.value = edit;
  await nextTick();
  main?.scrollTo(0, edit ? 0 : aboutScroll);
  root.value?.querySelector<HTMLElement>(edit ? ".credits-editor header button" : ".thanks h2 button")?.focus({ preventScroll: true });
}
async function saveCredits() {
  if (!admin.value || !editingCredits.value || !draft.value.credits || !changed.value || busy.value) return;
  problem.value = "";
  try {
    await save("credits", draft.value.credits);
    await showEditor(false);
  } catch (error) {
    problem.value = message(error);
  }
}
function beforeUnload(event: BeforeUnloadEvent) {
  if (changed.value || calendarEditor.value?.dirty) event.preventDefault();
}
onMounted(() => {
  window.addEventListener("beforeunload", beforeUnload);
  void load();
});
onBeforeUnmount(() => {
  clearTimeout(noticeTimer);
  window.removeEventListener("beforeunload", beforeUnload);
});
async function load() {
  const current = tab.value;
  loading.value = true;
  problem.value = loadError.value = notice.value = "";
  saved.value = {};
  draft.value = {};
  try {
    const source = props.source;
    let data: Partial<Settings>;
    if (current === "brand") {
      const [brand, calendar] = await Promise.all([source.get("brand"), source.get("calendar")]);
      data = { brand, calendar };
    } else if (current === "about") {
      const [about, credits, brand] = await Promise.all([source.get("about"), source.get("credits"), source.get("brand")]);
      data = { about, credits, brand };
    } else if (current === "security" && admin.value) data = { security: await source.get("security") };
    else data = { appearance: await source.get("appearance") };
    saved.value = data;
    draft.value = structuredClone(data);
  } catch (e) { loadError.value = message(e); }
  finally { loading.value = false; }
}
function select(key: Tab, event: MouseEvent) {
  if (key === tab.value || loading.value) return;
  const button = event.currentTarget as HTMLElement;
  guard(() => {
    button.scrollIntoView({ block: "nearest", inline: "nearest" });
    tab.value = key;
    void load();
  });
}
function cancelDialog() {
  pendingLeave = undefined;
  dialog.value = undefined;
  password.value = dialogError.value = "";
}
async function save<K extends Writable>(key: K, data: Settings[K]) {
  if (busy.value) throw new SettingsError("正在保存，请稍候。");
  busy.value = true;
  try {
    const result = await props.source.save(key, JSON.parse(JSON.stringify(data)));
    saved.value = { ...saved.value, [key]: result };
    draft.value[key] = structuredClone(result);
    notify(props.source.preview ? "已在当前预览中保存" : "设置已保存");
  } finally { busy.value = false; }
}
async function readLogo() {
  const input = logoInput.value;
  const file = input?.files?.[0];
  if (!input || !file || !draft.value.brand) return;
  input.value = "";
  problem.value = "";
  busy.value = true;
  try {
    if (file.type !== "image/png" || file.size > 512 * 1024) throw new Error();
    const reader = new FileReader();
    const url = await new Promise<string>((resolve, reject) => {
      reader.onload = () => resolve(String(reader.result));
      reader.onerror = reject;
      reader.readAsDataURL(file);
    });
    const image = new Image();
    image.src = url;
    await image.decode();
    if (image.naturalWidth > 1024 || image.naturalHeight > 1024 || !url.includes("base64,iVBORw0KGgo")) throw new Error();
    draft.value.brand.value.logoPng = url.split(",")[1]!;
  } catch { problem.value = "请选择宽高均不超过 1024 像素、大小不超过 512 KB 的 PNG 图片。"; }
  finally { busy.value = false; }
}
async function saveBrand() {
  const brand = draft.value.brand;
  if (!brand || !admin.value || !changed.value || busy.value) return;
  problem.value = "";
  if (!brand.value.associationName.trim() || !brand.value.systemName.trim()) {
    problem.value = "系统名称和协会名称不能为空。";
    return;
  }
  try {
    await save("brand", brand);
    emit("brand", saved.value.brand!.value);
  } catch (e) { problem.value = message(e); }
}
function confirm(){
  if(dialog.value==="security"&&props.verify)return props.verify("修改安全设置",apply);
  return apply();
}
async function apply(){
  dialogError.value = "";
  if (dialog.value === "discard") {
    const action = pendingLeave;
    cancelDialog();
    action?.();
    return;
  }
  if (busy.value || !admin.value) return;
  try {
    if (dialog.value === "verify") {
      busy.value = true;
      try { await props.source.verify(password.value); }
      finally { password.value = ""; busy.value = false; }
      dialog.value = "security";
      return;
    }
    if (dialog.value === "security" && draft.value.security) {
      await save("security", draft.value.security);
      if (!props.source.preview) emit("signedOut");
    } else if (dialog.value === "appearance" && draft.value.appearance) {
      await save("appearance", draft.value.appearance);
      emit("appearance", saved.value.appearance!.appearance);
    }
    cancelDialog();
  } catch (e) {
    if (e instanceof SettingsError && e.status === 428 && !props.source.preview) dialog.value = "verify";
    else dialogError.value = message(e);
  }
}
</script>

<template>
  <div ref="root" class="web-settings">
    <nav v-if="!editingCredits" class="web-card settings-tabs" aria-label="设置分类">
      <div :style="{ '--count': tabs.length, '--index': tabs.findIndex(section => section.key === tab) }">
        <button v-for="section in tabs" :key="section.key" :aria-pressed="tab === section.key"
          :disabled="loading || busy" @click="select(section.key, $event)">
          <component :is="section.icon" />{{ section.label }}
        </button>
      </div>
    </nav>
    <p v-if="notice" role="status" class="notice"><Check />{{ notice }}</p>
    <section v-if="loadError" class="web-card">
      <p role="alert">{{ loadError }}</p><button data-button-kind="entry" @click="load">重试</button>
    </section>
    <section v-else-if="loading" class="web-card" role="status">正在读取设置…</section>
    <template v-else-if="draft.brand && draft.calendar">
      <form class="web-card" @submit.prevent="saveBrand">
        <header>
          <h2><Building2 />系统信息</h2>
          <button v-if="admin" data-button-kind="action" :disabled="!changed || busy"><Save />保存修改</button>
        </header>
        <div class="brand-layout">
          <div class="logo-area">
            <img :src="draft.brand.value.logoPng ? 'data:image/png;base64,' + draft.brand.value.logoPng : '/brand/ca-logo-transparent.svg'" alt="协会会徽" />
            <div v-if="admin">
              <input ref="logoInput" hidden type="file" accept="image/png" aria-label="上传会徽" @change="readLogo" />
              <button type="button" data-button-kind="entry" :disabled="busy" @click="logoInput?.click()"><Upload />更换会徽</button>
              <button v-if="draft.brand.value.logoPng" type="button" class="subtle" :disabled="busy" @click="draft.brand.value.logoPng = null">恢复默认会徽</button>
              <p v-else>PNG · 最大 512 KB</p>
            </div>
          </div>
          <fieldset class="fields" :disabled="busy">
            <label>系统名称<input v-model.trim="draft.brand.value.systemName" :readonly="!admin" required maxlength="80" /></label>
            <label>协会名称<input v-model.trim="draft.brand.value.associationName" :readonly="!admin" required maxlength="80" /></label>
          </fieldset>
        </div>
        <p v-if="problem" role="alert">{{ problem }}</p>
      </form>
      <SchoolCalendar ref="calendarEditor" :model="draft.calendar" :save="value => save('calendar', value)" :busy="busy" />
    </template>
    <section v-else-if="draft.appearance" class="web-card">
      <header>
        <h2><Palette />全局默认主题</h2>
        <button v-if="admin" data-button-kind="action" :disabled="!changed || busy" @click="dialog = 'appearance'">应用配色</button>
      </header>
      <p>当前使用「{{ themeName }}」。登录页、签到台和选择跟随系统的账号使用此配色。</p>
      <div class="palette-list">
        <button v-for="option in appearanceOptions" :key="option.id"
          :aria-pressed="draft.appearance.appearance === option.id" :disabled="busy"
          :data-palette-preview="resolveAppearance(option.id).palette" @click="draft.appearance.appearance = option.id">
          <span class="palette-tile" aria-hidden="true"><i></i><i></i><i></i></span>
          <span><strong>{{ option.label }}</strong><small>{{ option.detail }}</small></span>
          <Check v-if="draft.appearance.appearance === option.id" />
        </button>
      </div>
      <div class="sample-window" :data-palette-preview="resolveAppearance(draft.appearance.appearance).palette">
        <strong>配色预览</strong>
        <div><span>基本设置</span><span>外观设置</span><span>关于系统</span></div>
      </div>
      <button v-if="admin" class="subtle" :disabled="busy || draft.appearance.appearance === 'CLASSIC'"
        @click="draft.appearance.appearance = 'CLASSIC'"><RotateCcw />恢复默认雾蓝</button>
      <p v-else>仅供预览，全局配色由管理员设置。</p>
    </section>
    <form v-else-if="draft.security && admin" class="web-card" @submit.prevent="dialog = 'security'">
      <header>
        <h2><ShieldCheck />账号与登录安全</h2>
        <button data-button-kind="action" :disabled="!changed || busy"><Save />保存修改</button>
      </header>
      <p>初始密码由姓名拼音首字母和学号后六位组成，首次登录必须修改密码。</p>
      <fieldset class="fields security-fields" :disabled="busy">
        <label v-for="[key, label, min, max, unit] in limits" :key="key">
          {{ label }}
          <span><input v-model.number="draft.security.value[key]" type="number" :aria-label="label" required :min="min" :max="max" />
          <small>{{ min }} – {{ max }} {{ unit }}</small></span>
        </label>
      </fieldset>
      <p class="caution">保存安全设置后，包括当前管理员在内的所有用户都需要重新登录。</p>
    </form>
    <AboutSystem v-else-if="draft.about && draft.credits && draft.brand" :about="draft.about"
      :brand="draft.brand.value" :editing="editingCredits">
      <CreditsPanel v-model="draft.credits" :key="Number(editingCredits)" :developer="draft.about.developer" :admin="admin" :editing="editingCredits"
        :busy="busy" :changed="changed" :error="problem" @edit="showEditor(true)"
        @back="guard(() => showEditor(false))" @save="saveCredits" />
    </AboutSystem>
    <p v-if="source.preview && (tab !== 'about' || editingCredits)" class="preview-tip">本地预览 · 修改仅在当前页面有效，刷新后恢复默认。</p>
    <SettingsDialog v-if="dialog" :title="dialog === 'discard' ? '放弃未保存的修改？' : dialog === 'verify' ? '验证管理员身份' : dialog === 'security' ? '确认修改安全设置？' : '确认应用配色？'"
      :busy="busy" @cancel="cancelDialog">
      <form @submit.prevent="confirm">
        <label v-if="dialog === 'verify'">当前密码<input v-model="password" type="password" required autocomplete="current-password" /></label>
        <p v-else-if="dialog === 'security'">保存后所有登录会话都会失效，所有用户都需要重新登录。{{ source.preview ? '本地预览不会影响真实账号。' : '' }}</p>
        <p v-else-if="dialog === 'appearance'">将全局默认配色改为「{{ appearanceOptions.find(item => item.id === draft.appearance?.appearance)?.label }}」？已单独设置的个人配色保持不变。</p>
        <p v-else>离开后将丢失当前板块中尚未保存的内容。</p>
        <p v-if="dialogError" role="alert">{{ dialogError }}</p>
        <footer>
          <button type="button" data-button-kind="entry" :disabled="busy" @click="cancelDialog">取消</button>
          <button data-button-kind="action" :disabled="busy" :class="{ destructive: dialog === 'discard' }">{{ dialog === 'discard' ? '放弃修改' : dialog === 'verify' ? '验证' : '确认保存' }}</button>
        </footer>
      </form>
    </SettingsDialog>
  </div>
</template>
<style src="./settings.css"></style>
