<script setup lang="ts">
import { computed } from 'vue'
import { CheckCheck, GitPullRequest, TriangleAlert, SquareCheckBig } from '@lucide/vue'
import { type Development, type Tab, statuses } from '../development'
const props = defineProps<{ dev: Development; left: number; total: number }>()
defineEmits<{ view: [key: Tab]; tasks: [] }>()
function unavailable(key: Tab) {
  const d = props.dev
  if (d.busy[key] || d.loading) return '正在更新'
  if (d.errors[key] || d.failure) return '读取失败，点击查看'
  if (!d.project) return '请先添加项目'
  if (d.reason(key)) return key === 'builds' ? '未关联 Jenkins' : '未关联 GitLab'
  return ''
}
const builds = computed(() => unavailable('builds'))
const merges = computed(() => unavailable('merges'))
</script>
<template>
  <section class="metrics" aria-label="工作概览">
    <button class="metric" @click="$emit('tasks')">
      <span class="tile"><SquareCheckBig /></span>
      <span
        >待办事项<b>{{ left }}</b></span
      >
      <small>已完成 {{ total - left }} / {{ total }}</small>
      <span v-if="total" class="ring" :style="{ '--part': ((total - left) * 100) / total + '%' }"></span>
    </button>
    <button
      class="metric"
      style="--tone: #079e80"
      title="成功次数除以成功、失败及不稳定的构建总数"
      @click="$emit('view', 'builds')"
    >
      <span class="tile"><CheckCheck /></span>
      <span
        >构建成功率<b>{{ builds || dev.rate === null ? '—' : dev.rate + '%' }}</b></span
      >
      <small>{{
        builds || (dev.finished.length ? '近 ' + dev.finished.length + ' 次有效构建' : '暂无已完成构建')
      }}</small>
      <span class="ticks" v-if="!builds" aria-hidden="true">
        <i
          v-for="b in dev.streams.builds.slice(0, 12).reverse()"
          :key="b.number"
          :title="'#' + b.number + ' ' + statuses[b.result]"
          :class="b.result"
        ></i>
      </span>
    </button>
    <button class="metric" style="--tone: #8853de" @click="$emit('view', 'merges')">
      <span class="tile"><GitPullRequest /></span>
      <span
        >待合并 MR<b>{{
          merges ? '—' : dev.streams.merges.length === 15 ? '15+' : dev.streams.merges.length
        }}</b></span
      >
      <small>{{ merges || '当前项目 · GitLab' }}</small>
    </button>
    <button class="metric" style="--tone: #e77135" @click="$emit('view', 'builds')">
      <span class="tile"><TriangleAlert /></span>
      <span
        >异常构建<b>{{ builds ? '—' : dev.alerts.length }}</b></span
      >
      <small>{{
        builds ||
        (dev.alerts.length
          ? '最近一次 #' + dev.alerts[0].number
          : dev.streams.builds.length
            ? '近期无异常'
            : '暂无构建')
      }}</small>
    </button>
  </section>
</template>
<style scoped>
.metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--gap);
  margin-bottom: var(--gap);
}
.metric {
  --tone: #496bfa;
  position: relative;
  padding: 15px 19px;
  gap: 3px 13px;
  border-radius: 13px;
  display: grid;
  grid-template-columns: auto 1fr;
  align-items: start;
  text-align: left;
  font-size: 13px;
  color: var(--text);
  box-shadow: var(--shade);
  container-type: inline-size;
}
.metric b {
  display: block;
  font-size: 27px;
  line-height: 1.25;
  letter-spacing: -0.7px;
  margin-top: 4px;
  color: var(--fg);
  font-variant-numeric: tabular-nums;
}
.metric small {
  grid-column: 2;
  white-space: nowrap;
}
.metric .tile {
  margin-top: 2px;
  width: 38px;
  height: 38px;
}
.ring {
  position: absolute;
  right: 20px;
  top: 28%;
  border-radius: 50%;
  width: 44px;
  height: 44px;
  background: conic-gradient(var(--tone) var(--part), var(--tint) 0);
  mask: radial-gradient(circle, transparent 50%, #000 53%);
}
.ticks {
  position: absolute;
  right: 18px;
  top: 36%;
  height: 24px;
  display: flex;
  gap: 3px;
}
.ticks i {
  flex: none;
  width: 4px;
  border-radius: 4px;
  background: var(--status, var(--muted));
}
@container (max-width:231px) {
  .ticks {
    display: none;
  }
}
@container (max-width:189px) {
  .ring {
    display: none;
  }
  .metric .tile {
    width: 30px;
    height: 30px;
  }
  .metric small {
    grid-column: 1/-1;
  }
}
@media (max-width: 1120px) {
  .metric {
    padding: 12px;
    column-gap: 9px;
  }
}
@media (max-width: 795px) {
  .metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .metric {
    padding: 10px 12px;
  }
  .metric b {
    font-size: 22px;
  }
}
@media (max-width: 365px) {
  .metric {
    padding: 9px;
    gap: 4px;
  }
  .metric .tile {
    width: 24px;
    height: 24px;
  }
  .metric .tile svg {
    width: 16px;
  }
  .metric small {
    font-size: 11px;
  }
}
</style>
