<script setup lang="ts">
import { computed, ref } from "vue";
import { ChevronRight, CircleCheck, LaptopMinimalCheck, MonitorSmartphone, UserRound } from "@lucide/vue";
import type { Brand, Settings } from "./settings";
import SettingsDialog from "./SettingsDialog.vue";
import { releaseHistory } from "./releaseHistory";
import githubMark from "./mark-github.svg";

const props = defineProps<{ about: Settings["about"]; brand: Brand; editing: boolean }>();
const historyOpen = ref(false);
const highlights = computed(() => {
  if (props.about.version !== "4.0.0") {
    return props.about.changes.map(title => ({ title, detail: "", icon: CircleCheck, color: "blue" }));
  }
  return [
    { title: "全新的网页版", detail: "用电脑或手机浏览器直接登录。", icon: MonitorSmartphone, color: "blue" },
    { title: "值班与培训签到", detail: "授权电脑可切换签到模式，选择培训场次。", icon: LaptopMinimalCheck, color: "green" },
    { title: "个人中心", detail: "查看协会公告、值班时长和培训记录。", icon: UserRound, color: "orange" },
  ];
});
const year = new Intl.DateTimeFormat("zh-CN", { timeZone: "Asia/Shanghai", year: "numeric" })
  .formatToParts(new Date()).find(part => part.type === "year")?.value;
</script>

<template>
  <slot v-if="editing" />
  <div v-else class="web-card about-page">
    <section class="about-banner">
      <img :src="brand.logoPng ? 'data:image/png;base64,' + brand.logoPng : '/brand/ca-logo-transparent.svg'"
        width="84" height="84" alt="协会会徽" />
      <h2>{{ brand.systemName }}</h2>
      <span class="release-version">版本 {{ about.version }}</span>
    </section>
    <section class="release-notes">
      <header>
        <h2>此版本的新内容</h2>
        <button type="button" aria-haspopup="dialog" @click="historyOpen = true">
          历史版本<ChevronRight aria-hidden="true" />
        </button>
      </header>
      <ul>
        <li v-for="item in highlights" :key="item.title">
          <span class="feature-icon" :class="item.color"><component :is="item.icon" aria-hidden="true" /></span>
          <div>
            <strong>{{ item.title }}</strong>
            <p v-if="item.detail">{{ item.detail }}</p>
          </div>
        </li>
      </ul>
    </section>
    <SettingsDialog v-if="historyOpen" class="version-history" title="历史版本" @cancel="historyOpen = false">
      <ol tabindex="0" aria-label="版本更新记录">
        <li v-for="[version, date, summary] in releaseHistory" :key="version">
          <strong>{{ version }}</strong>
          <time :datetime="date">{{ date }}</time>
          <p>{{ summary }}</p>
        </li>
      </ol>
    </SettingsDialog>

    <slot />

    <footer class="about-footer">
      <a class="repo-link" href="https://github.com/AexuRb/ca-attendance-system" target="_blank" rel="noopener noreferrer">
        <img :src="githubMark" alt="" width="18" height="18" />GitHub
      </a>
      <small>© {{ year }} {{ brand.associationName }}</small>
    </footer>
  </div>
</template>

<style src="./about.css"></style>
