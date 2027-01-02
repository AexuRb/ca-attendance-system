<script setup lang="ts">
import { computed, nextTick, onUnmounted, provide, ref, watch } from "vue";
import {
  ArrowLeft, Check, ChevronDown, ChevronRight, LogOut, Menu, MonitorCheck, Palette, PanelLeftClose,
  PanelLeftOpen, UserRound, X,
} from "@lucide/vue";
import { roleLabel } from "../app/adminNavigation";
import { appearanceOptions } from "../appearance/appearanceOptions";
import { resolveAppearance } from "../appearance/appearanceRegistry";
import type { AppearanceId } from "../appearance/appearanceTypes";
import type { Role } from "../shared/types";
import {
  accountLinks, isPersonal, navigationForModules, personalSections, personalTabs,
  type Destination,
} from "./navigation";
import type { Brand } from "./settings/settings";
import { actionTarget } from "./ui/actionTarget";
import { usePreference } from "./preferences";

const props = defineProps<{
  modules: readonly string[];
  personalModules?: readonly string[];
  current?: Destination;
  title: string;
  name: string;
  brand?: Brand;
  canUseStation?: boolean;
  role: Role;
  theme: AppearanceId;
}>();
const emit = defineEmits<{
  navigate: [target: Destination];
  theme: [id: AppearanceId];
  logout: [];
  station: [];
  returnAdmin: [];
}>();

const personal = computed(() => props.role === "MEMBER" || isPersonal(props.current));
const canReturn = computed(() => personal.value && props.role !== "MEMBER" && props.modules.length > 0);
const available = (item: { key: string }) => !props.personalModules || props.personalModules.includes(item.key);
const groups = computed(() => personal.value
  ? personalSections.map(group => ({ ...group, items: group.items.filter(available) })).filter(group => group.items.length)
  : navigationForModules(props.modules));
const tabs = computed(() => personalTabs.filter(available));
const folded = usePreference("folded");
const isFolded = (key: string) => folded.value.split(",").includes(key);
function toggleGroup(key: string) {
  const keys = new Set(folded.value.split(",").filter(Boolean));
  if (!keys.delete(key)) keys.add(key);
  folded.value = [...keys].join(",");
}

const media = matchMedia("(max-width: 860px)");
const wideMedia = matchMedia("(min-width: 1200px)");
const mobile = ref(media.matches);
const wide = ref(wideMedia.matches);
const commands = ref<HTMLElement>();
const scrolled = ref(false);
provide(actionTarget, computed(() => wide.value ? commands.value : undefined));
const bottomNav = computed(() => mobile.value && personal.value);
const activeKey = computed(() =>
  bottomNav.value && accountLinks.some(link => link.key === props.current) ? "ACCOUNT" : props.current,
);
const compact = usePreference("compact");
// Expanding the sidebar in a narrow personal window should not change the admin layout.
const adminNarrow = usePreference("admin.narrowCompact", "1");
const narrowCompact = usePreference("personal.narrowCompact", "1");
function sidebarPreference() {
  return wide.value ? compact : personal.value ? narrowCompact : adminNarrow;
}
const rail = computed(() => !mobile.value && sidebarPreference().value === "1");
const drawer = ref<HTMLDialogElement>();
const content = ref<HTMLElement>();
const picker = ref<HTMLElement>();
const nav = ref<HTMLElement>();
const tip = ref<{ text: string; x: number; y: number }>();
function resize() {
  drawer.value?.close?.();
  picker.value?.hidePopover();
  tip.value = undefined;
  mobile.value = media.matches;
}
function updateWidth() {
  wide.value = wideMedia.matches;
}
media.addEventListener("change", resize);
wideMedia.addEventListener("change", updateWidth);
onUnmounted(() => {
  media.removeEventListener("change", resize);
  wideMedia.removeEventListener("change", updateWidth);
});

function toggleSidebar() {
  tip.value = undefined;
  if (mobile.value) drawer.value?.close();
  else sidebarPreference().value = rail.value ? "0" : "1";
}
function showTip(event: Event, text: string) {
  if (!rail.value) return;
  const box = (event.currentTarget as HTMLElement).getBoundingClientRect();
  tip.value = { text, x: box.right + 22, y: box.top + box.height / 2 };
}
function chooseTheme(id: AppearanceId) {
  emit("theme", id);
  picker.value?.hidePopover();
}
function returnAdmin() {
  if (!canReturn.value) return;
  tip.value = undefined;
  emit("returnAdmin");
}
function navigate(target: Destination) {
  tip.value = undefined;
  drawer.value?.close?.();
  emit("navigate", target);
}
watch(() => props.current, async () => {
  const group = groups.value.find(g => g.items.some(item => item.key === activeKey.value));
  if (group && !mobile.value && !rail.value && isFolded(group.key)) toggleGroup(group.key);
  await nextTick();
  content.value?.scrollTo(0, 0);
  if (mobile.value) content.value?.focus({ preventScroll: true });
  else if (nav.value) {
    if (!nav.value.querySelector('[aria-current]')) nav.value.scrollTop = 0;
    revealSelected();
  }
},{immediate:true});
function revealSelected() {
  nav.value?.querySelector('[aria-current="page"]')?.scrollIntoView({ block: "nearest" });
}
watch(rail, () => {
  tip.value = undefined;
  revealSelected();
}, { flush: "post" });
</script>

<template>
  <div class="web-shell" :class="{ rail, personal, 'with-tabs': bottomNav }" @focusout="tip = undefined" @keydown.esc="tip = undefined">
    <button class="skip" @click="content?.focus()">跳到主要内容</button>
    <component v-if="!bottomNav" :is="mobile ? 'dialog' : 'aside'" ref="drawer" class="sidebar" :aria-label="personal ? '个人中心导航' : '后台导航'"
      @click.self="mobile && drawer?.close()" @pointerleave="tip = undefined">
      <div class="sidebar-inner">
        <header class="brand">
          <img :src="brand?.logoPng ? 'data:image/png;base64,' + brand.logoPng : '/brand/ca-logo-transparent.svg'" alt="协会会徽" />
          <div v-if="!rail">
            <strong :title="brand?.associationName">{{ brand?.associationName || '计算机协会' }}</strong>
            <small :title="brand?.systemName">{{ personal ? '个人中心' : brand?.systemName || '值班管理系统' }}</small>
          </div>
          <button class="sidebar-toggle" :aria-label="mobile ? '关闭导航' : rail ? '展开侧栏' : '收起侧栏'"
            @click="toggleSidebar" @mouseenter="showTip($event, '展开侧栏')" @mouseleave="tip = undefined"
            @focus="showTip($event, '展开侧栏')">
            <component v-if="!bottomNav" :is="mobile ? X : rail ? PanelLeftOpen : PanelLeftClose" />
          </button>
        </header>
        <nav ref="nav" aria-label="功能菜单" @scroll="tip = undefined">
          <section v-for="group in groups" :key="group.key" :aria-label="group.label">
            <button v-if="!rail" class="group-label" :aria-expanded="!isFolded(group.key)"
              :aria-controls="'links-' + group.key" @click="toggleGroup(group.key)">
              {{ group.label }}<ChevronDown />
            </button>
            <div v-show="rail || !isFolded(group.key)" :id="'links-' + group.key">
              <button v-for="item in group.items" :key="item.key" class="nav-item"
                :aria-label="item.label"
                :aria-current="activeKey === item.key ? 'page' : undefined"
                @click="navigate(item.key)" @mouseenter="showTip($event, item.label)"
                @focus="showTip($event, item.label)" @mouseleave="tip = undefined">
                <component :is="item.icon" /><span v-if="!rail">{{ item.label }}</span>
              </button>
            </div>
          </section>
        </nav>
        <footer>
          <button v-if="canReturn" class="nav-item return-admin" aria-label="返回管理后台" @click="returnAdmin"
            @mouseenter="showTip($event, '返回管理后台')" @focus="showTip($event, '返回管理后台')" @mouseleave="tip = undefined">
            <ArrowLeft /><span v-if="!rail">返回管理后台</span>
          </button>
          <button class="nav-item theme-button" popovertarget="web-themes" aria-label="切换主题"
            @mouseenter="showTip($event, '切换主题')" @focus="showTip($event, '切换主题')"
            @mouseleave="tip = undefined" @click="tip = undefined">
            <Palette /><template v-if="!rail">切换主题<i class="swatch"></i><ChevronRight /></template>
          </button>
          <div id="web-themes" ref="picker" popover class="theme-menu" role="group" aria-label="主题配色">
            <button v-for="option in appearanceOptions" :key="option.id" :aria-pressed="theme === option.id"
              @click="chooseTheme(option.id)">
              <i class="swatch" :data-palette-preview="resolveAppearance(option.id).palette"></i>
              {{ option.label }}<Check v-if="theme === option.id" />
            </button>
          </div>
          <button v-if="canUseStation" class="nav-item return-station" aria-label="返回签到台" title="退出当前账号并返回签到台"
            @mouseenter="showTip($event, '返回签到台')" @focus="showTip($event, '返回签到台')" @mouseleave="tip = undefined"
            @click="drawer?.close?.(); tip = undefined; emit('station')">
            <MonitorCheck aria-hidden="true" /><span v-if="!rail">返回签到台</span>
          </button>
          <div class="account">
            <button class="profile" aria-label="个人中心"
              @mouseenter="showTip($event, '个人中心')" @focus="showTip($event, '个人中心')"
              @mouseleave="tip = undefined" @click="navigate('PROFILE')">
              <span class="avatar"><slot name="avatar"><UserRound /></slot></span>
              <span v-if="!rail" class="identity"><strong :title="name">{{ name }}</strong><small>{{ roleLabel(role) }}</small></span>
            </button>
            <button class="logout" aria-label="退出登录" title="退出登录" @click="drawer?.close?.(); emit('logout')"
              @mouseenter="showTip($event, '退出登录')" @mouseleave="tip = undefined" @focus="showTip($event, '退出登录')">
              <LogOut />
            </button>
          </div>
        </footer>
      </div>
    </component>
    <span v-if="tip && rail" class="rail-tip" aria-hidden="true" :style="{ left: tip.x + 'px', top: tip.y + 'px' }">{{ tip.text }}</span>
    <main ref="content" tabindex="-1" @scroll.passive="scrolled = (content?.scrollTop ?? 0) > 4">
      <header class="page-heading" :class="{ scrolled }">
        <button v-if="mobile && !personal" aria-label="打开导航" @click="drawer?.showModal(); revealSelected()"><Menu /></button>
        <button v-if="bottomNav && activeKey === 'ACCOUNT' && current !== 'ACCOUNT'" aria-label="返回我的" @click="navigate('ACCOUNT')">
          <ArrowLeft />
        </button>
        <h1>{{ title }}</h1>
        <div ref="commands" class="work page-commands"></div>
        <slot name="actions" />
      </header>
      <div :key="current" class="page-body"><slot :groups="groups" :navigate="navigate" /></div>
    </main>
    <nav v-if="bottomNav" class="personal-tabs" aria-label="个人中心导航">
      <button v-for="tab in tabs" :key="tab.key" :aria-current="activeKey === tab.key ? 'page' : undefined"
        @click="navigate(tab.key)">
        <component :is="tab.icon" />{{ tab.label }}
      </button>
    </nav>
  </div>
</template>

<style scoped src="./shell.css"></style>
