<script setup lang="ts">
import { onMounted, onUnmounted, ref } from "vue";
import { RefreshCw, X } from "@lucide/vue";

const shown = ref(false);
let running = false, dismissed = "";
let interval: number;
const loaded = document.querySelector<HTMLMetaElement>('meta[name="ca-release"]')?.content;
let latest = "";
async function check() {
  if (!loaded || running || document.hidden) return;
  running = true;
  try {
    const res = await fetch("/web-version.json", { credentials: "omit", cache: "no-store", redirect: "error", signal: AbortSignal.timeout(6000) });
    if (!res.ok) return;
    const { id } = await res.json();
    if (typeof id !== "string") return;
    latest = id;
    shown.value = id !== loaded && id !== dismissed;
  } catch {
    // 网络暂时不可用时保留当前页面和表单。
  } finally {
    running = false;
  }
}
function refresh() { location.reload(); }
function later() { dismissed = latest; shown.value = false; }
onMounted(() => {
  interval = window.setInterval(check, 60000);
  document.addEventListener("visibilitychange", check);
  window.addEventListener("ca-frontend-updated", check);
});
onUnmounted(() => {
  clearInterval(interval);
  document.removeEventListener("visibilitychange", check);
  window.removeEventListener("ca-frontend-updated", check);
});
</script>
<template>
  <aside v-if="shown" role="status" class="update-notice">
    <span>页面已更新，保存修改后可刷新</span>
    <button type="button" @click="refresh"><RefreshCw />刷新</button>
    <button type="button" aria-label="稍后刷新" @click="later"><X /></button>
  </aside>
</template>
<style scoped>
.update-notice {
  position: fixed; z-index: 80; right: 16px; bottom: calc(20px + env(safe-area-inset-bottom));
  display: flex; align-items: center; gap: 8px; padding: 6px 10px 6px 16px;
  max-width: calc(100vw - 32px); box-sizing: border-box; border-radius: 18px;
  background: var(--theme-surface, white); color: var(--theme-ink);
  box-shadow: 0 6px 28px #16263b29; font: 14px/1.5 var(--theme-body-font, sans-serif);
}
button { background: transparent; color: var(--theme-accent); border: 0; cursor: pointer; font: inherit;
  display: flex; align-items: center; gap: 5px; min-height: 42px; flex: none; }
svg { width: 16px; height: 16px; }
@media (max-width: 860px) { .update-notice { bottom: calc(96px + env(safe-area-inset-bottom)); } }
</style>
