<script setup lang="ts">
import { computed } from 'vue'
import { FileSearch, ChartNoAxesCombined, GitBranch, ChevronDown } from '@lucide/vue'
import {
  logStatus,
  perfStatus,
  releaseStatus,
  releaseHint,
  relative,
  indicators,
  metricValue,
  delta,
  signal,
  type TraceContext,
} from '../traceContext'
const props = defineProps<{ context: TraceContext; start: number }>()
defineEmits<{ jump: [node: number] }>()
const logs = computed(() => props.context.logs),
  p = computed(() => props.context.performance),
  release = computed(() => props.context.release)
const stamp = (at: number) => new Date(at).toLocaleString('zh-CN', { hour12: false })
const minute = (at: number) =>
  new Date(at).toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  })
function windowLabel(end: number) {
  const first = minute(end - 900000),
    last = minute(end - 60000)
  return first + ' 至 ' + (first.slice(0, -5) === last.slice(0, -5) ? last.slice(-5) : last)
}
</script>
<template>
  <div class="supplementary">
    <details :open="!!logs.events.length">
      <summary>
        <FileSearch /><b>应用日志</b
        ><span>{{ logs.events.length ? logs.events.length + ' 条线索' : logStatus[logs.status] }}</span
        ><ChevronDown />
      </summary>
      <div class="body">
        <small v-if="logs.queried"
          >已读取 {{ logs.queried }} /
          {{ logs.services }} 个服务。按链路、服务、实例及时间匹配，节点仅表示时间邻近。</small
        >
        <small v-if="!logs.queried || logs.status !== 'OK'">{{ logStatus[logs.status] }}</small>
        <button v-for="(e, i) in logs.events" :key="i" class="event-link" @click="$emit('jump', e.node)">
          <b>#{{ e.node }}</b
          ><span>{{ signal(e) }}</span
          ><small>{{ relative(e.offset) }}</small>
        </button>
      </div>
    </details>
    <details :open="!!p.metrics.length">
      <summary>
        <ChartNoAxesCombined /><b>接口基线</b
        ><span :class="{ red: p.status === 'ELEVATED' }">{{ perfStatus[p.status] }}</span
        ><ChevronDown />
      </summary>
      <div class="body">
        <div v-if="p.node" class="row wrap">
          <button class="plain" @click="$emit('jump', p.node)">入口 #{{ p.node }}</button>
          <small>对比 {{ (p.end - p.baselineEnd) / 86400000 }} 天前同期 · 每段 15 分钟</small>
        </div>
        <small v-if="p.end"
          >本次 {{ windowLabel(p.end) }}<br />基线 {{ windowLabel(p.baselineEnd) }}</small
        >
        <div class="values" v-if="p.metrics.length">
          <div class="cells">
            <small>指标</small><small>本次</small><small>基线</small><small>变化</small>
          </div>
          <div v-for="m in p.metrics" :key="m.key" class="cells">
            <div>
              {{ indicators[m.key] }}<small>{{ m.pairs }} 分钟</small>
            </div>
            <b>{{ metricValue(m, m.current) }}</b><span>{{ metricValue(m, m.baseline) }}</span
            ><b :class="{ red: m.elevated }">{{ delta(m) }}</b>
          </div>
        </div>
        <small v-if="p.partial">存在缺失或无效的分钟数据。</small>
        <small v-if="p.metrics.length"
          >只比较双方都有有效采样的分钟。错误率按请求量加权，P95、P99 取各分钟分位数的最高值。</small
        >
        <small v-else>{{ perfStatus[p.status] }}</small>
      </div>
    </details>
    <details :open="!!release.at">
      <summary>
        <GitBranch /><b>发布追溯</b><span>{{ releaseStatus[release.status] }}</span
        ><ChevronDown />
      </summary>
      <div class="body">
        <template v-if="release.at">
          <strong v-if="release.to"
            >计划 {{ release.from }} → {{ release.to }}
            <span v-if="release.build"> · 构建 #{{ release.build }}</span></strong
          >
          <span v-if="releaseHint(context)">{{ releaseHint(context) }}</span>
          <small>{{ stamp(release.at) }} · {{ relative(release.at - start) }}</small>
          <small
            >来自发布管理中同项目、同环境的记录。请核对实例实际版本，时间接近不能证明发布导致了异常。</small
          >
        </template>
        <small v-else>使用在线查询，并确保发布管理中已登记该项目在相同环境的发布或回滚时间。</small>
      </div>
    </details>
  </div>
</template>
<style scoped>
.supplementary {
  border: 1px solid var(--line);
  border-radius: 12px;
  overflow: hidden;
  container-type: inline-size;
}
details + details {
  border-top: 1px solid var(--line);
}
summary {
  display: grid;
  align-items: center;
  grid-template-columns: auto auto 1fr auto;
  gap: 9px;
  cursor: pointer;
  padding: 13px;
  background: var(--soft);
  list-style: none;
}
summary::-webkit-details-marker {
  display: none;
}
summary svg {
  color: var(--blue);
}
summary svg:last-child {
  width: 15px;
  color: var(--muted);
}
details[open] summary svg:last-child {
  transform: rotate(180deg);
}
summary span {
  text-align: right;
  font-size: 13px;
  color: var(--muted);
}
.body {
  display: grid;
  gap: 9px;
  padding: 12px 14px;
  grid-template-columns: minmax(0, 1fr);
}
.event-link {
  padding: 9px 10px;
  justify-content: start;
  flex-wrap: wrap;
  text-align: left;
  white-space: normal;
}
.event-link span {
  flex: 1;
  min-width: 120px;
  overflow-wrap: anywhere;
}
.event-link b {
  color: var(--blue);
}
.cells {
  display: grid;
  gap: 8px;
  grid-template-columns: 1.2fr 1fr 1fr 1.2fr;
  align-items: center;
  padding: 9px 0;
  font-size: 13px;
  text-align: right;
}
.cells + .cells {
  border-top: 1px solid var(--line);
}
.cells > *:first-child {
  text-align: left;
}
.cells div small {
  display: block;
}
.red {
  color: var(--red);
}
@container (max-width:420px) {
  summary span {
    grid-row: 2;
    grid-column: 1/-1;
    text-align: left;
  }
  summary svg:last-child {
    grid-column: 4;
    grid-row: 1;
  }
  .cells {
    grid-template-columns: 1.04fr 1fr 1fr 1.6fr;
    gap: 4px;
    font-size: 12px;
  }
  .cells small {
    font-size: 11px;
  }
  .body {
    padding: 10px;
  }
}
</style>
