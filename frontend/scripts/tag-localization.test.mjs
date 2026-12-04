import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { PGlite } from '@electric-sql/pglite'

test('AI tag merge preserves photo links, manual assignments, confidence and exclusions', async () => {
  const resource = path => readFileSync(new URL('../../backend/src/main/' + path, import.meta.url), 'utf8')
  const schema = resource('resources/schema.sql')
  const repository = resource('java/com/aiphoto/repository/TagRepository.java')
  const queries = Object.fromEntries([...repository.matchAll(/@Query\(value = """([\s\S]*?)""", nativeQuery = true\)\s+(?:void|List<Long>) (\w+)/g)]
    .map(([, sql, name]) => [name, sql]))
  const db = new PGlite()
  try {
    await db.exec('CREATE TABLE photos (id bigint primary key, deleted_at timestamp)')
    for (const table of ['tags', 'tag_aliases', 'photo_tags', 'photo_tag_exclusions']) {
      await db.exec(schema.match(new RegExp('CREATE TABLE IF NOT EXISTS ' + table + ' \\([\\s\\S]*?\\n\\);'))[0])
    }
    await db.exec(`
      INSERT INTO photos (id) SELECT generate_series(1,7);
      INSERT INTO tags (id, name, type) VALUES (10,'bed','AI'), (20,'床','MANUAL');
      INSERT INTO photo_tags VALUES
        (1,10,.90,'AI'), (1,20,.60,'AI'),
        (2,10,.80,'AI'), (2,20,1,'MANUAL'),
        (3,10,1,'MANUAL'), (3,20,.95,'AI'),
        (4,10,.80,'AI'), (5,20,.70,'AI'), (6,10,.75,'AI'), (7,20,1,'MANUAL');
      INSERT INTO photo_tag_exclusions VALUES (4,20),(5,10),(7,10);
    `)
    const run = (client, name, args) => client.query(queries[name].replaceAll(':sourceId', '$1').replaceAll(':targetId', args.length === 1 ? '$1' : '$2'), args)
    await db.transaction(async tx => {
      await run(tx, 'lockLocalizationPhotos', [10, 20])
      await run(tx, 'copyExclusions', [10, 20])
      await run(tx, 'mergeLocalizedLinks', [10, 20])
      await run(tx, 'removeExcludedAiLinks', [20])
      await tx.exec('DELETE FROM tags WHERE id=10')
    })
    assert.deepEqual((await db.query('SELECT photo_id,confidence,source FROM photo_tags ORDER BY photo_id')).rows, [
      { photo_id: 1, confidence: .90, source: 'AI' },
      { photo_id: 2, confidence: 1, source: 'MANUAL' },
      { photo_id: 3, confidence: 1, source: 'MANUAL' },
      { photo_id: 6, confidence: .75, source: 'AI' },
      { photo_id: 7, confidence: 1, source: 'MANUAL' },
    ])
    assert.deepEqual((await db.query('SELECT photo_id,tag_id FROM photo_tag_exclusions ORDER BY photo_id')).rows,
      [{photo_id:4,tag_id:20},{photo_id:5,tag_id:20},{photo_id:7,tag_id:20}])
    const photosRepository = resource('java/com/aiphoto/repository/PhotoRepository.java')
    const keywordSql = photosRepository.match(/@Query\(value = """(\s*SELECT p\.\* FROM photos p WHERE p\.deleted_at IS NULL AND \(\s*to_tsvector[\s\S]*?)""", nativeQuery = true\)/)[1]
      .replaceAll(':query', '$1').replaceAll(':localizedTag', '$2')
    await db.exec(`ALTER TABLE photos ADD COLUMN note text, ADD COLUMN ai_caption text, ADD COLUMN ocr_text text,
      ADD COLUMN ai_caption_zh text, ADD COLUMN detailed_caption text, ADD COLUMN detailed_caption_gemma text,
      ADD COLUMN base_caption_zh text, ADD COLUMN base_caption text`)
    await db.exec("INSERT INTO tag_aliases VALUES ('bunk bed', 20); INSERT INTO tags(id,name) VALUES (30,'Window seat'),(31,'人像')")
    const tagMatch = repository.match(/String TAG_MATCH = """([\s\S]*?)""";/)[1]
      .replaceAll(':search', '$1').replaceAll(':aliases', '$2')
    const aliasRows = await db.query('SELECT t.name ' + tagMatch + ' LIMIT 10', ['BUNK', ''])
    assert.deepEqual(aliasRows.rows.map(row => row.name), ['床'])
    const englishNames = repository.match(/String ENGLISH_NAMES = """([\s\S]*?)""";/)[1]
    const englishRows = await db.query('SELECT name ' + englishNames + ' ORDER BY lower(name) LIMIT 1')
    assert.deepEqual(englishRows.rows.map(row => row.name), ['Window seat'])
    for (const [query, translated] of [['BED', '床'], ['床', null], ['BUNK BED', null]]) {
      const { rows } = await db.query(keywordSql, [query, translated])
      assert.deepEqual(rows.map(row => row.id).sort(), [1, 2, 3, 6, 7])
    }
  } finally {
    await db.close()
  }
})
