import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { createReadStream, readFileSync } from 'node:fs'
import { createInterface } from 'node:readline'
import { resolve } from 'node:path'
import { PGlite } from '@electric-sql/pglite'
import { PGLiteSocketServer } from '@electric-sql/pglite-socket'

const [dumpFile, migrationFile] = process.argv.slice(2)
const db = await PGlite.create()
let server
let line = 0
try {
  let batch = []
  let size = 0
  for await (const sqlLine of createInterface({ input: createReadStream(dumpFile, {encoding: 'utf8'}), crlfDelay: Infinity })) {
    line++
    batch.push(sqlLine)
    size += sqlLine.length
    if (size >= 1_000_000 && sqlLine.startsWith('INSERT INTO ') && sqlLine.endsWith(';')) {
      try {
        await db.exec(batch.join('\n'))
      } catch (error) {
        throw new Error('Migration import ending at line ' + line + ' failed with SQLSTATE ' + error.code)
      }
      batch = []
      size = 0
    }
  }
  if (batch.length) {
    try {
      await db.exec(batch.join('\n'))
    } catch (error) {
      throw new Error('Migration import ending at line ' + line + ' failed with SQLSTATE ' + error.code)
    }
  }
  const counts = await db.query(`
    SELECT
      (SELECT COUNT(*)::int FROM blueprints) AS blueprints,
      (SELECT COUNT(*)::int FROM audit_logs) AS audit_logs,
      (SELECT COUNT(*)::int FROM conversation_sessions) AS sessions,
      (SELECT COUNT(*)::int FROM conversation_messages) AS messages,
      (SELECT COUNT(*)::int FROM agent_turns) AS turns
  `)
  console.log('Migration import counts', JSON.stringify(counts.rows[0]))
  const before = await db.query('SELECT COUNT(*)::int AS locked FROM blueprints WHERE locked = 1')
  await assert.rejects(db.query('SELECT 1 FROM blueprints WHERE locked = TRUE'), {code: '42883'})
  console.log('Reproduced imported lock column SQLSTATE 42883')
  await db.exec(readFileSync(migrationFile, 'utf8'))
  const after = await db.query('SELECT COUNT(*)::int AS locked FROM blueprints WHERE locked = TRUE')
  assert.deepEqual(after.rows, before.rows)
  console.log('Boolean migration preserved locked blueprint count')

  server = new PGLiteSocketServer({ db, port: 0, host: '127.0.0.1' })
  await server.start()
  const port = server.getServerConn().split(':').at(-1)

  const cp = [process.cwd(), resolve('../classes'), readFileSync('../pgsql-smoke.classpath', 'utf8').trim()].join(';')
  await new Promise((done, failed) => {
    const child = spawn('D:/JDK/jdk-21/bin/java.exe',
      ['-cp', cp, 'PostgreSqlMigrationSmoke', port],
      { stdio: 'inherit' })
    child.on('error', failed)
    child.on('exit', code => code === 0 ? done() : failed(new Error('JDBC mapper smoke exit ' + code)))
  })
} finally {
  if (server) await server.stop()
  await db.close()
}