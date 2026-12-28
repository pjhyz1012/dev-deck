<script setup lang="ts">
import { logos } from '../catalog'
import type { Shortcut } from '../model'
defineProps<{ app: Shortcut }>()
</script>
<template>
  <span class="logo" v-if="logos.has(app.icon)">
    <svg viewBox="0 0 24 24" :fill="'#' + logos.get(app.icon)!.hex" aria-hidden="true">
      <path :d="logos.get(app.icon)!.path" />
    </svg>
  </span>
  <span v-else class="logo initials">{{ Array.from(app.name)[0]?.toUpperCase() }}</span>
</template>
