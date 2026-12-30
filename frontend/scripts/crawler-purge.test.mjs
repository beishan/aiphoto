import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import ts from 'typescript'

const source = readFileSync(new URL('../src/utils/crawlPurge.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 },
})
const { planTaskPurge, purgeTasks, selectTaskPage } = await import(`data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`)

test('all selected matching jobs including running and queued jobs are eligible', () => {
  const page = ['RUNNING', 'QUEUED', 'COMPLETED', 'FAILED', 'PAUSED']
    .map((status, id) => ({ id, status }))
  assert.deepEqual(planTaskPurge(page, [0, 1, 2, 2, 4, 10]), [0, 1, 2, 4])
  assert.deepEqual(planTaskPurge(page, [0, 1]), [0, 1])
  const selected = selectTaskPage([0, 1], page.slice(2), true)
  assert.deepEqual(selected, [0, 1, 2, 3, 4])
  assert.deepEqual(selectTaskPage(selected, page.slice(0, 2), false), [2, 3, 4])
  assert.deepEqual(planTaskPurge(page, []), [])
})

test('file failures and rejected requests do not stop subsequent jobs or count as deleted', async () => {
  const events = []
  const deleted = await purgeTasks([10, 11, 12], async id => {
    events.push(id)
    if (id === 10) throw new Error('job started')
    return { data: id === 11 ? { success: 0, fileFail: 2 } : { success: 1, fileFail: 0 } }
  }, count => events.push(count))
  assert.deepEqual(events, [10, 1, 11, 2, 12, 3])
  assert.deepEqual([...deleted], [12])
})
