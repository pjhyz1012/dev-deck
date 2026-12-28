<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { X } from '@lucide/vue'
defineProps<{ title: string }>()
defineEmits<{ close: [] }>()
const el = ref<HTMLDialogElement>()
onMounted(() => el.value?.showModal())
</script>
<template>
  <dialog ref="el" :aria-label="title" @cancel.prevent="$emit('close')" @click.self="$emit('close')">
    <div class="modal">
      <header>
        <h2>{{ title }}</h2>
        <button class="icon" aria-label="关闭" @click="$emit('close')"><X /></button>
      </header>
      <slot />
    </div>
  </dialog>
</template>
