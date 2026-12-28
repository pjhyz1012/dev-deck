<script setup lang="ts">
import Modal from './Modal.vue'
import type { Workspace } from '../model'
defineProps<{ current: Workspace; next: Workspace; busy: boolean; error: string; source: string }>()
defineEmits<{ close: []; confirm: [] }>()
const fields = {
  apps: '应用',
  tasks: '待办',
  knowledge: '知识库资料',
  releases: '发布计划',
  incidents: '排查记录',
  requests: '请求收藏',
  scripts: '运维脚本',
  note: '随手记字数',
}
</script>
<template>
  <Modal title="确认恢复工作台" @close="!busy && $emit('close')">
    <p>来源 · {{ source }}<br />本次会替换下列数据、最近使用和个人偏好。请仅使用可信备份。</p>
    <table>
      <thead>
        <tr>
          <th>数据</th>
          <th>当前</th>
          <th>恢复后</th>
        </tr>
      </thead>
      <tbody>
        <tr>
          <td>显示名称</td>
          <td>{{ current.name }}</td>
          <td>{{ next.name }}</td>
        </tr>
        <tr v-for="(name, key) in fields" :key="key">
          <td>{{ name }}</td>
          <td>{{ current[key]?.length || 0 }}</td>
          <td>{{ next[key]?.length || 0 }}</td>
        </tr>
      </tbody>
    </table>
    <p>替换前会自动保留当前工作台，仅保留最近一次。可从个人设置恢复。</p>
    <p v-if="error" role="alert" class="red">{{ error }}</p>
    <footer>
      <button :disabled="busy" @click="$emit('close')">取消</button
      ><button class="danger" :disabled="busy" @click="$emit('confirm')">
        {{ busy ? '正在恢复…' : '确认替换' }}
      </button>
    </footer>
  </Modal>
</template>
<style scoped>
table {
  border-collapse: collapse;
  table-layout: fixed;
  width: 100%;
}
th,
td {
  text-align: right;
  padding: 7px;
  overflow-wrap: anywhere;
  border-bottom: 1px solid var(--line);
}
th:first-child,
td:first-child {
  text-align: left;
}
th {
  background: var(--soft);
  font-size: 13px;
}
td:last-child {
  color: var(--blue);
}
p {
  overflow-wrap: anywhere;
}
</style>
