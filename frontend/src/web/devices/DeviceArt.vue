<script setup lang="ts">
import { useId } from "vue";
defineProps<{ laptop: boolean }>();
const id = useId();
</script>
<template>
  <svg viewBox="0 0 192 132" aria-hidden="true" class="device-art">
    <defs>
      <linearGradient :id="id + '-screen'" x2="0" y2="1">
        <stop stop-color="currentColor" stop-opacity=".85" />
        <stop offset="1" stop-color="currentColor" stop-opacity=".12" />
      </linearGradient>
      <linearGradient :id="id + '-edge'" x2=".1" y2="1">
        <stop stop-color="#fff" />
        <stop offset="1" stop-color="#dce4ee" />
      </linearGradient>
      <clipPath :id="id + '-display'"><rect x="32" y="22" width="128" height="73" rx="5" /></clipPath>
    </defs>
    <ellipse cx="96" cy="117" rx="85" ry="6" fill="currentColor" opacity=".1"/>
    <g stroke="currentColor" stroke-width="1.8" stroke-linecap="round" opacity=".4">
      <path d="M11 48h9m-4.5-4.5v9m156-28h7m-3.5-3.5v7M7 88h5m-2.5-2.5v5"/>
    </g>
    <g :transform="laptop ? 'translate(0 6)' : 'translate(0 -4)'">
      <path v-if="!laptop" d="M83 100h26l4 17H79z" fill="#c3d1df" />
      <rect x="26" y="16" width="140" :height="laptop ? 85 : 91" rx="10" fill="currentColor" opacity=".3"/>
      <rect x="26" y="14" width="140" :height="laptop ? 86 : 91" rx="10" :fill="'url(#' + id + '-edge)'" stroke="white" />
      <g :clip-path="'url(#' + id + '-display)'">
        <rect x="32" y="22" width="128" height="73" fill="white"/>
        <rect x="32" y="22" width="128" height="73" :fill="'url(#' + id + '-screen)'"/>
        <g :transform="laptop ? 'translate(192 0) scale(-1 1)' : undefined">
          <path d="M18 96C80 118 79 7 167 33V99H18Z" fill="currentColor" opacity=".85"/>
          <path d="M17 65C49 3 107 36 121 99H17Z" fill="#fff" opacity=".34"/>
          <path d="M80 100C100 62 125 54 161 64V100Z" fill="#fff" opacity=".36"/>
          <path d="M27 85C67 113 99 19 169 31" fill="none" stroke="#fff" opacity=".5"/>
        </g>
      </g>
      <circle v-if="!laptop" cx="96" cy="100" r="1.8" fill="#a3b5c9"/>
      <rect v-if="!laptop" x="67" y="116" width="58" height="5" rx="2.5" fill="#d5dfed" stroke="white"/>
      <g v-else>
        <path d="M26 99H166L182 107Q182 112 174 112H18Q10 112 10 107Z" fill="#bdcbde"/>
        <path d="M26 99H166L182 107H10Z" fill="#fdfefe"/>
        <path d="M79 101H113L117 105H75Z" fill="#dae3ee"/>
      </g>
    </g>
  </svg>
</template>
