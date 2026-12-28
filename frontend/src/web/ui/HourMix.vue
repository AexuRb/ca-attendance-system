<script setup lang="ts">
defineProps<{ duty: number; training: number }>();
</script>
<template>
  <div v-if="duty + training > 0" class="hour-mix">
    <div aria-hidden="true" class="track">
      <span :style="{ flexGrow: duty }"></span>
      <span :style="{ flexGrow: training }"></span>
    </div>
    <div class="legend">
      <span>值班 {{ Math.round(duty / (duty + training) * 100) }}%</span>
      <span>培训 {{ 100 - Math.round(duty / (duty + training) * 100) }}%</span>
    </div>
  </div>
</template>
<style scoped>
.track, .legend { display: flex; }
.track { border-radius: 12px; overflow: hidden; height: 8px; }
.legend { margin-top: 8px; gap: 20px; color: var(--theme-muted); font-size: 13px; }
.legend span { display: inline-flex; gap: 6px; align-items: center; }
.legend span::before { content: ""; width: 9px; height: 9px; border-radius: 50%; }
.track span:first-child, .legend span:first-child::before { background: var(--theme-accent); }
.track span:last-child, .legend span:last-child::before { background: color-mix(in srgb, var(--theme-accent) 38%, white); }
</style>
