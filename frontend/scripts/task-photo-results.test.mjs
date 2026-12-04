import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { PGlite } from '@electric-sql/pglite'

test('task photo results preserve stages and errors across paging, filtering and legacy tasks', async () => {
  const db = new PGlite()
  try {
    const schema = readFileSync(new URL('../../backend/src/main/resources/schema.sql', import.meta.url), 'utf8')
    const repository = readFileSync(new URL('../../backend/src/main/java/com/aiphoto/repository/AiTaskRepository.java', import.meta.url), 'utf8')
    const cte = repository.match(/String PHOTO_RESULTS = """([\s\S]*?)""";/)[1]
    const listing = repository.match(/PHOTO_RESULTS \+ """([\s\S]*?)""" \+ PHOTO_RESULT_FILTER/)[1]
    const filter = repository.match(/String PHOTO_RESULT_FILTER = """([\s\S]*?)""";/)[1]
    const count = repository.match(/countQuery = PHOTO_RESULTS \+ "([^"]+)"/)[1]
    const save = repository.match(/@Query\(value = """([\s\S]*?)""", nativeQuery = true\)/)[1]
    const bind = (sql, keys) => sql.replace(/:(\w+)/g, (_, name) => '$' + (keys.indexOf(name) + 1))
    const savedResult = bind(save, ['taskId', 'photoId', 'status', 'stages', 'errors'])
    const resultPage = async (id, status, size = 6, offset = 0) => {
      const { rows } = await db.query(bind(cte + listing + filter + " ORDER BY photo_id", ['taskId', 'status']) + ' LIMIT $3 OFFSET $4', [id, status, size, offset])
      return rows
    }

    await db.exec('CREATE TABLE photos (id bigint PRIMARY KEY, original_filename text, deleted_at timestamp)')
    await db.exec(schema.match(/CREATE TABLE IF NOT EXISTS ai_tasks \([\s\S]*?\n\);/)[0])
    const resultTable = schema.match(/CREATE TABLE IF NOT EXISTS ai_task_photo_results \([\s\S]*?\n\);/)[0]
    await db.exec(resultTable)
    await db.exec(resultTable)
    await db.exec("INSERT INTO photos VALUES (8,'one.jpg',NULL), (9,'two.jpg',NULL), (10,'deleted.jpg',now())")
    await db.query('INSERT INTO ai_tasks (id,type,status,photo_ids_json,result_json) VALUES (1,$1,$2,$3,$4)',
      ['INDEX', 'RUNNING', '[10,8,9]', JSON.stringify({ photoId: 9, stages: { ocr: 'running' } })])
    await db.query(savedResult, [1, 8, 'RUNNING', null, null])
    await db.query(savedResult, [1, 8, 'FAILED', '{"ocr":"failed"}', '{"ocr":"model error"}'])
    await db.query(savedResult, [1, 9, 'RUNNING', null, null])

    const [failed, running] = await resultPage(1, 'all', 2)
    assert.deepEqual(failed, { photoId: 8, filename: 'one.jpg', status: 'FAILED', stagesJson: '{"ocr":"failed"}', errorsJson: '{"ocr":"model error"}' })
    assert.equal(running.status, 'RUNNING')
    assert.deepEqual(JSON.parse(running.stagesJson), { ocr: 'running' })
    assert.deepEqual((await resultPage(1, 'PENDING')).map(row => [row.photoId, row.filename]), [[10, null]])
    assert.deepEqual((await resultPage(1, 'all', 2, 2)).map(row => row.photoId), [10])
    const counts = await db.query(bind(cte + count + filter, ['taskId', 'status']), [1, 'FAILED'])
    assert.equal(Number(counts.rows[0].count), 1)
    await db.exec("UPDATE ai_tasks SET status = 'STOPPED' WHERE id = 1")
    assert.deepEqual((await resultPage(1, 'STOPPED')).map(row => row.photoId), [9])

    await db.query('INSERT INTO ai_tasks (id,type,status,photo_ids_json,result_json) VALUES (2,$1,$2,$3,$4)',
      ['INDEX', 'FAILED', '[]', JSON.stringify({ failures: [{ photoId: 8, stages: { ocr: 'legacy error' } }] })])
    const [legacy] = await resultPage(2, 'FAILED')
    assert.deepEqual(JSON.parse(legacy.errorsJson), { ocr: 'legacy error' })
    const photosRepository = readFileSync(new URL('../../backend/src/main/java/com/aiphoto/repository/PhotoRepository.java', import.meta.url), 'utf8')
    const pending = photosRepository.match(/String PENDING_INDEX_PHOTOS = """([\s\S]*?)""";/)[1]
    const snapshot = photosRepository.match(/@Query\(value = "(INSERT INTO ai_task_photo_results[^"]+)"\s*\+ "([^"]+)" \+ PENDING_INDEX_PHOTOS\s*\+ "([^"]+)"/).slice(1)
    await db.exec(`ALTER TABLE photos
      ADD COLUMN embedding text, ADD COLUMN large_embedding text,
      ADD COLUMN faces_indexed boolean DEFAULT false, ADD COLUMN tags_indexed boolean DEFAULT false,
      ADD COLUMN caption_indexed boolean DEFAULT false, ADD COLUMN ocr_indexed boolean DEFAULT false,
      ADD COLUMN base_caption text, ADD COLUMN base_caption_zh text, ADD COLUMN ai_caption text,
      ADD COLUMN ai_caption_zh text, ADD COLUMN detailed_caption text,
      ADD COLUMN detailed_caption_abliterated text, ADD COLUMN detailed_caption_gemma text;
      INSERT INTO ai_tasks (id,type,status,photo_ids_json) VALUES (3,'INDEX','PENDING','[]');
      INSERT INTO photos (id,original_filename,deleted_at,ocr_indexed)
        SELECT i, 'photo-' || i, NULL, i = 11 FROM generate_series(11, 8452) AS i;`)
    const snapshotParams = ['taskId', 'afterId', 'maxId', 'clip', 'clipLarge', 'faces', 'tags',
      'caption', 'ocr', 'baseCaption', 'detailed', 'community', 'gemma', 'translation']
    const taskPhotos = bind(snapshot[0] + snapshot[1] + pending + snapshot[2], snapshotParams)
    await db.query(taskPhotos, [3, 0, 8452, false, false, false, false, false, true, false, false, false, false, false])
    const initialCount = await db.query(bind(cte + count + filter, ['taskId', 'status']), [3, 'PENDING'])
    assert.equal(Number(initialCount.rows[0].count), 8443)
    await db.query(savedResult, [3, 8, 'COMPLETED', '{}', '{}'])
    await db.query(savedResult, [3, 9, 'RUNNING', null, null])
    await db.query(savedResult, [3, 12, 'FAILED', '{}', '{}'])
    await db.exec("UPDATE photos SET ocr_indexed = TRUE WHERE id = 8452")
    assert.deepEqual((await resultPage(3, 'processed')).map(row => row.photoId), [8, 12])
    assert.deepEqual((await resultPage(3, 'RUNNING')).map(row => row.photoId), [9])
    assert.deepEqual((await resultPage(3, 'PENDING', 48, 8399)).map(row => row.photoId).slice(-2), [8451, 8452])
    const reset = repository.match(/@Query\(value = """(\s*UPDATE ai_task_photo_results SET status = 'PENDING'[\s\S]*?)""", nativeQuery = true\)/)[1]
    await db.query(bind(reset, ['taskId']), [3])
    assert.deepEqual((await resultPage(3, 'RUNNING')).map(row => row.photoId), [])
    assert.equal((await resultPage(3, 'PENDING'))[0].photoId, 9)
    assert.deepEqual((await resultPage(3, 'processed')).map(row => row.photoId), [8, 12])
    await db.exec("DELETE FROM ai_tasks WHERE id IN (1, 3)")
    assert.equal(Number((await db.query('SELECT COUNT(*) FROM ai_task_photo_results')).rows[0].count), 0)
  } finally {
    await db.close()
  }
})
