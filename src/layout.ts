import { panels, type Workspace, type Widget, type Quick } from './model.ts'

export type Layout = Pick<Workspace, 'layout' | 'hidden' | 'activityAt' | 'hideActivity' | 'wide'>
export function order(layout: Layout, server: boolean) {
  const list: Widget[] = [...layout.layout]
  if (server) {
    // Older layouts placed activity after the first two visible cards.
    const second = layout.layout.filter((k) => !layout.hidden.includes(k))[1]
    list.splice(layout.activityAt ?? (second ? list.indexOf(second) + 1 : list.length), 0, 'activity')
  }
  return list
}

export function dashboard(layout: Layout, server: boolean) {
  const keys = order(layout, server).filter((k) =>
    k === 'activity' ? !layout.hideActivity : !layout.hidden.includes(k),
  )
  // Fill a solitary column before a full-width card, preserving the reading order.
  let first = true
  return keys.map((key, i) => {
    const full =
      !!layout.wide?.includes(key) ||
      (first && (i === keys.length - 1 || !!layout.wide?.includes(keys[i + 1])))
    first = full || !first
    return { key, full }
  })
}
type Preset = { name: string; order: Widget[]; wide: Widget[]; quick: Quick[] }
export const presets: Preset[] = [
  {
    name: '日常工作',
    order: ['apps', 'tasks', 'activity', 'tools', 'note', 'history'],
    wide: [],
    quick: [],
  },
  {
    name: '开发调试',
    order: ['activity', 'tools', 'apps', 'note', 'tasks'],
    wide: ['activity'],
    quick: ['projects', 'debug', 'logs', 'knowledge', 'search'],
  },
  {
    name: '专注待办',
    order: ['tasks', 'note', 'apps'],
    wide: ['tasks'],
    quick: ['inbox', 'assistant', 'knowledge'],
  },
]
export function template(p: Preset): Layout {
  const list = [
    ...p.order,
    ...(Object.keys(panels) as (keyof typeof panels)[]).filter((k) => !p.order.includes(k)),
  ]
  const layout = list.filter((k) => k !== 'activity')
  return {
    layout,
    hidden: layout.filter((k) => !p.order.includes(k)),
    hideActivity: !list.includes('activity'),
    activityAt: list.includes('activity') ? list.indexOf('activity') : 2,
    wide: [...p.wide],
  }
}
