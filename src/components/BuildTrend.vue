<script setup lang="ts">
import { computed } from 'vue'
import { ChartNoAxesCombined } from '@lucide/vue'
import { trend } from '../insights'
import { duration, statuses, type Build } from '../development'
const props = defineProps<{ builds: Build[] }>()
defineEmits<{ open: [build: Build] }>()
const stats = computed(() => trend(props.builds))
</script>
<template>
  <div class="trend" v-if="stats.rows.length">
    <div class="row wrap">
      <b><ChartNoAxesCombined />耗时趋势</b
      ><small
        >有效构建 {{ stats.rows.length }} 次 · 平均
        {{ stats.average ? duration(stats.average) : '—' }}</small
      ><i />
      <span
        >失败 <b>{{ stats.failed }}</b></span
      ><span
        >不稳定 <b>{{ stats.unstable }}</b></span
      ><span
        >连续异常 <b>{{ stats.streak }}</b></span
      >
    </div>
    <div class="chart">
      <button
        v-for="b in stats.rows.slice().reverse()"
        :key="b.number"
        :class="b.result"
        :aria-label="'趋势查看构建 #' + b.number"
        :title="
          '#' +
          b.number +
          ' · ' +
          statuses[b.result] +
          ' · ' +
          (b.duration ? duration(b.duration) : '耗时未知')
        "
        @click="$emit('open', b)"
      >
        <span :style="{ height: Math.max(5, (b.duration / stats.max) * 100) + '%' }"></span>
      </button>
    </div>
    <div class="row">
      <small>#{{ stats.rows.at(-1)?.number }}</small
      ><i /><small>点击柱形查看日志</small><i /><small>#{{ stats.rows[0].number }}</small>
    </div>
  </div>
</template>
<style scoped>
.trend {
  display: grid;
  gap: 5px;
  margin: 0 0 16px;
  padding: 14px 16px 8px;
  border: 1px solid var(--line);
  border-radius: 12px;
  font-size: 13px;
}
.trend b {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.trend svg {
  color: var(--blue);
}
.chart {
  height: 82px;
  display: flex;
  justify-content: space-around;
  gap: 4px;
  align-items: flex-end;
  border-bottom: 1px solid var(--line);
  background: linear-gradient(to bottom, transparent 49%, var(--line) 50%, transparent 51%);
}
.chart button {
  flex: 1;
  height: 100%;
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
  align-items: flex-end;
}
.chart span {
  width: 100%;
  max-width: 38px;
  background: var(--status, var(--muted));
  border-radius: 4px 4px 0 0;
  opacity: 0.82;
}
.chart button:hover span {
  opacity: 1;
}
</style>
