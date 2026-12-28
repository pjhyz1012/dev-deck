import assert from 'node:assert/strict'
import test from 'node:test'
import { dashboard, presets, template } from '../src/layout.ts'
import { initial, restore, availableQuick } from '../src/model.ts'
import { modes } from '../src/transforms.ts'

const roundTrip = (w) => restore(JSON.stringify(w), Object.keys(modes))
test('legacy layouts keep activity after two visible cards', () => {
  const w = initial()
  w.hidden = ['apps', 'tools']
  assert.deepEqual(
    dashboard(roundTrip(w), true).map((c) => c.key),
    ['tasks', 'note', 'activity', 'history'],
  )
  assert.deepEqual(
    dashboard(w, false).map((c) => c.key),
    ['tasks', 'note', 'history'],
  )
  assert.equal(availableQuick('projects', false), false)
  assert.equal(availableQuick('knowledge', false), true)
})
test('templates round-trip with no gap before full-width rows', () => {
  for (const p of presets) {
    const w = roundTrip({ ...initial(), ...template(p), quick: p.quick })
    assert.deepEqual(
      dashboard(w, true).map((c) => c.key),
      p.order,
    )
    for (const server of [false, true]) {
      for (let mask = 0; mask < 1 << p.order.length; mask++) {
        w.wide = p.order.filter((k, i) => mask & (1 << i))
        let open = false
        for (const c of dashboard(w, server)) {
          if (c.full) assert.equal(open, false)
          else open = !open
        }
        assert.equal(open, false)
      }
    }
  }
})
test('import rejects invalid widget IDs, duplicated shortcuts and out of range positions', () => {
  for (const prefs of [
    { wide: ['abc'] },
    { quick: ['tasks', 'tasks'] },
    { quick: ['__proto__'] },
    { quick: ['add', 'search', 'tasks', 'note', 'debug', 'logs', 'inbox'] },
    { activityAt: 6 },
    { activityAt: -1 },
    { activityAt: 0.2 },
  ]) {
    assert.throws(() => roundTrip({ ...initial(), ...prefs }))
  }
})
