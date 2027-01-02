<script setup lang="ts">
import { inject } from "vue";
import { actionTarget } from "./actionTarget";

const target = inject(actionTarget, undefined);
</script>
<template>
  <Teleport :to="target || 'body'" :disabled="!target"><slot /></Teleport>
</template>
