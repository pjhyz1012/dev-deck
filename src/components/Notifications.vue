<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  Bell,
  FileText,
  CheckCheck,
  GitMerge,
  Server,
  Rocket,
  SquareCheckBig,
  Hammer,
  Stethoscope,
  RefreshCw,
  Archive,
  ArchiveRestore,
  Mail,
  MailOpen,
  ChevronRight,
} from '@lucide/vue'
import { categories, type Inbox, type Notice } from '../notifications'
import { serverMode } from '../api'

const props = defineProps<{ box: Inbox; saving: boolean }>()
const emit = defineEmits<{ open: [notice: Notice] }>()
const icons = {
  report: FileText,
  build: Hammer,
  diagnostic: Stethoscope,
  review: GitMerge,
  service: Server,
  release: Rocket,
  task: SquareCheckBig,
}
const kind = ref('')
const mode = ref('收件箱')
const query = ref('')
const items = computed(() =>
  props.box.items.filter(
    (n) =>
      (mode.value === '已归档' ? n.archived : !n.archived && (mode.value !== '未读' || n.unread)) &&
      (!kind.value || kind.value === n.kind) &&
      (n.title + ' ' + n.detail).toLowerCase().includes(query.value.trim().toLowerCase()),
  ),
)
const unread = computed(() => items.value.filter((n) => n.unread))
async function open(n: Notice) {
  if (n.unread) await props.box.mark([n], 'read')
  if (!props.box.error) emit('open', n)
}
</script>
<template>
  <section class="stack notifications">
    <header class="wrap">
      <h2><Bell />消息中心</h2>
      <small>{{ box.count }} 条未读</small><i />
      <button
        v-if="serverMode"
        :disabled="box.writing || box.view.busy || saving"
        @click="box.refresh(true)"
      >
        <RefreshCw />{{ box.view.busy ? '检查中…' : '立即检查' }}
      </button>
      <button :disabled="!unread.length || box.writing" @click="box.mark(unread, 'read')">
        <CheckCheck />当前列表标为已读
      </button>
    </header>
    <div class="panel">
      <div class="row wrap">
        <button
          v-for="m in ['收件箱', '未读', '已归档']"
          :key="m"
          :class="{ selected: m === mode }"
          @click="mode = m"
        >
          {{ m }}
        </button>
        <i />
        <select v-if="serverMode" v-model="kind" aria-label="消息分类">
          <option value="">全部分类</option>
          <option v-for="(name, id) in categories" :key="id" :value="id">{{ name }}</option>
        </select>
        <input type="search" v-model="query" aria-label="搜索消息" placeholder="搜索消息或项目" />
      </div>
      <div class="status" v-if="serverMode">
        <small
          >{{
            box.view.checked
              ? '最近检查 ' + new Date(box.view.checked).toLocaleString('zh-CN')
              : '尚未检查'
          }}
          · {{ box.view.interval ? '间隔 ' + box.view.interval + ' 秒' : '仅手动检查' }} ·
          {{ box.view.channels.join('、') || '群推送未启用' }}</small
        >
        <p v-for="issue in box.view.issues" :key="issue" class="red">{{ issue }}</p>
        <p v-if="box.view.failedHooks.length" class="red">
          上次群推送未成功 · {{ box.view.failedHooks.join('、') }}
        </p>
        <p v-if="box.error" role="alert" class="red">{{ box.error }}</p>
      </div>
      <small v-else>本地版在打开工作台时检查待办。完成或移除截止时间后，对应提醒会消失。</small>
      <article v-for="n in items" :key="n.id" :class="{ fresh: n.unread }">
        <button class="content" :disabled="box.writing" @click="open(n)">
          <span class="glyph"><component :is="icons[n.kind]" /></span>
          <span class="copy">
            <span class="row wrap"
              ><strong>{{ n.title }}</strong
              ><small>{{ categories[n.kind] }}</small
              ><time>{{ new Date(n.at).toLocaleString('zh-CN') }}</time></span
            >
            <span>{{ n.detail }}</span></span
          ><ChevronRight />
        </button>
        <div class="row">
          <button
            v-if="!n.archived"
            class="icon"
            :disabled="box.writing"
            :aria-label="n.unread ? '标为已读' : '标为未读'"
            :title="n.unread ? '标为已读' : '标为未读'"
            @click="box.mark([n], n.unread ? 'read' : 'unread')"
          >
            <MailOpen v-if="n.unread" /><Mail v-else />
          </button>
          <button
            class="icon"
            :disabled="box.writing"
            :aria-label="n.archived ? '移回收件箱' : '归档'"
            :title="n.archived ? '移回收件箱' : '归档'"
            @click="box.mark([n], n.archived ? 'restore' : 'archive')"
          >
            <ArchiveRestore v-if="n.archived" /><Archive v-else />
          </button>
        </div>
      </article>
      <div v-if="!items.length" class="empty">
        <Bell />
        <p>
          {{
            query || kind
              ? '没有匹配的消息'
              : mode === '未读'
                ? '没有未读消息'
                : mode === '已归档'
                  ? '暂无归档消息'
                  : '暂无消息'
          }}
        </p>
      </div>
    </div>
  </section>
</template>
<style scoped>
.panel {
  gap: 12px;
}
article {
  display: flex;
  align-items: center;
  padding: 8px;
  gap: 8px;
  border-radius: 12px;
  border: 1px solid var(--line);
}
.fresh {
  background: var(--ice);
  border-color: var(--sky);
}
.content {
  min-width: 0;
  flex: 1;
  background: transparent;
  border: none;
  text-align: left;
  justify-content: flex-start;
  padding: 8px;
  color: var(--text);
  gap: 14px;
}
.copy {
  display: grid;
  gap: 7px;
  flex: 1;
  min-width: 0;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
strong {
  color: var(--fg);
  font-size: 15px;
}
.fresh strong:before {
  content: '';
  display: inline-block;
  border-radius: 100%;
  background: var(--blue);
  width: 7px;
  height: 7px;
  margin-right: 7px;
  vertical-align: middle;
}
time {
  color: var(--muted);
  font-size: 12px;
}
.glyph {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  flex: none;
  background: var(--tint);
  border-radius: 11px;
  color: var(--blue);
}
.status {
  display: grid;
  gap: 6px;
  overflow-wrap: anywhere;
}
.empty {
  display: grid;
  justify-items: center;
  gap: 14px;
  padding: 55px 0;
}
.empty svg {
  width: 32px;
  height: 32px;
}
@media (max-width: 700px) {
  article {
    align-items: stretch;
    flex-direction: column;
    gap: 0;
  }
  article > div {
    justify-content: flex-end;
  }
  .content {
    padding: 4px;
    gap: 8px;
  }
  .panel > .row button {
    padding: 0 9px;
  }
  .panel input {
    width: 100%;
  }
  .panel > .row i {
    display: none;
  }
}
</style>
