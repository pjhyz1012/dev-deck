<script setup lang="ts">
import {
  Activity,
  ArrowUpRight,
  RefreshCw,
  GitCommitHorizontal,
  GitPullRequest,
  ChevronRight,
  Terminal,
  TriangleAlert,
  Layers3,
} from '@lucide/vue'
import { checkUrl } from '../model'
import {
  duration,
  labels,
  shortDate,
  statuses,
  type Development,
  type Build,
  type Tab,
} from '../development'
defineProps<{ dev: Development }>()
defineEmits<{ view: [tab: Tab]; log: [build: Build] }>()
</script>
<template>
  <article class="panel feed">
    <header>
      <h2><Activity />研发动态</h2>
      <div class="row">
        <button class="icon" aria-label="刷新研发动态" title="刷新研发动态" @click="dev.refreshAll()">
          <RefreshCw />
        </button>
        <button class="plain more" @click="$emit('view', dev.tab)">全部<ChevronRight /></button>
      </div>
    </header>
    <div v-if="dev.loading" class="empty">正在加载项目…</div>
    <div v-else-if="dev.failure" role="alert" class="empty red">{{ dev.failure }}</div>
    <div v-else-if="!dev.project" class="onboard">
      <Layers3 /><b>在首页跟踪项目进展</b>
      <p>关联 GitLab 或 Jenkins 后，即可查看提交、合并请求与构建记录。</p>
      <button class="plain" @click="$emit('view', 'builds')">前往开发中心<ChevronRight /></button>
    </div>
    <template v-else>
      <div class="switches">
        <button
          v-for="(name, key) in labels"
          :key="key"
          :class="{ selected: key === dev.tab }"
          @click="dev.tab = key"
        >
          {{ name }}
        </button>
      </div>
      <p v-if="dev.reason(dev.tab)" class="empty">{{ dev.reason(dev.tab) }}</p>
      <p v-else-if="dev.busy[dev.tab]" class="empty">正在获取{{ labels[dev.tab] }}…</p>
      <p v-else-if="!dev.streams[dev.tab].length" class="empty">当前项目暂无记录</p>
      <div v-else-if="dev.tab === 'builds'" class="lines">
        <button
          v-for="b in dev.streams.builds.slice(0, 4)"
          :key="b.number"
          class="feed-line"
          :aria-label="'查看构建 #' + b.number + ' 日志'"
          @click="$emit('log', b)"
        >
          <strong>#{{ b.number }}</strong
          ><span class="result" :class="b.result">{{ statuses[b.result] || b.result }}</span>
          <span class="job">{{ dev.project.jobPath }}</span>
          <small>{{ b.result === 'RUNNING' ? '—' : duration(b.duration) }}</small><small>{{
            shortDate(b.timestamp)
          }}</small
          ><Terminal />
        </button>
      </div>
      <div v-else class="lines">
        <a
          v-for="c in dev.streams[dev.tab].slice(0, 4)"
          :key="c.number"
          class="feed-change"
          :href="checkUrl(c.url) ? c.url : undefined"
          target="_blank"
          rel="noopener noreferrer"
        >
          <GitCommitHorizontal v-if="dev.tab === 'commits'" /><GitPullRequest v-else /><code>{{
            c.number
          }}</code
          ><b>{{ c.title }}</b
          ><small>{{ c.author }}</small
          ><small>{{ shortDate(c.date) }}</small
          ><ArrowUpRight v-if="checkUrl(c.url)" />
        </a>
      </div>
      <button
        v-if="dev.alerts.length && !dev.reason('builds') && dev.tab === 'builds'"
        class="notice"
        @click="$emit('view', 'builds')"
      >
        <TriangleAlert />最近 {{ dev.streams.builds.length }} 次构建有
        {{ dev.alerts.length }} 次失败或不稳定<i />查看记录<ChevronRight />
      </button>
    </template>
  </article>
</template>
<style scoped>
.feed {
  gap: 8px;
}
.feed header .icon svg {
  width: 15px;
}
.onboard {
  margin: auto;
  display: grid;
  justify-items: center;
  text-align: center;
  gap: 9px;
  padding: 16px;
}
.onboard > svg {
  color: var(--blue);
  width: 32px;
  height: 32px;
}
.onboard button {
  color: var(--blue);
}
.feed-line,
.feed-change {
  display: grid;
  align-items: center;
  text-decoration: none;
  gap: 13px;
  text-align: left;
  padding: 0 4px;
  background: none;
  color: var(--text);
  border: 0;
  min-height: 42px;
  font-size: 13px;
  width: 100%;
  grid-template-columns: 52px 74px minmax(0, 1fr) 90px 95px 20px;
}
.feed-change {
  grid-template-columns: 18px auto minmax(0, 1fr) minmax(0, 90px) 90px 18px;
}
.feed-line strong,
.feed-change b {
  color: var(--fg);
  font-weight: 600;
}
.feed-line svg,
.feed-change svg {
  color: var(--muted);
  width: 16px;
}
.feed-change code {
  color: var(--blue);
}
.feed-change:hover {
  background: var(--soft);
}
.lines > * + * {
  border-top: 1px solid var(--line);
  border-radius: 0;
}
.lines :is(.job, b, small) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.notice {
  background: color-mix(in srgb, #eb8a16 9%, var(--paper));
  color: light-dark(#a2590a, #ffbe72);
  border: none;
  font-size: 12px;
  min-height: 34px;
  margin-top: auto;
}
.notice svg {
  width: 15px;
}
@container (max-width:540px) {
  .feed-line {
    grid-template-columns: 46px 70px 1fr 20px;
    gap: 5px;
  }
  .job,
  .feed-line small:first-of-type,
  .feed-change small {
    display: none;
  }
  .feed-change {
    grid-template-columns: 16px auto 1fr 16px;
  }
  .notice {
    padding: 7px;
    gap: 4px;
    flex-wrap: wrap;
  }
}
</style>
