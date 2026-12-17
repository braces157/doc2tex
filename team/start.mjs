import { randomBytes } from 'node:crypto'
import { mkdirSync, writeFileSync } from 'node:fs'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

process.chdir(fileURLToPath(new URL('../', import.meta.url)))
const envFile = '.data/team.env'
mkdirSync('.data', { recursive: true })
try {
  const keys = ['TEAM_JWT_SECRET', 'TEAM_DB_PASSWORD', 'TEAM_RABBIT_PASSWORD']
  const settings = keys.map(key => `${key}=${randomBytes(36).toString('hex')}\n`).join('')
  writeFileSync(envFile, settings, { flag: 'wx', mode: 0o600 })
  console.log('Created local credentials. Back up .data/team.env with your team database.')
} catch (error) {
  if (error.code !== 'EEXIST') throw error
}

const args = process.argv.slice(2)
function compose(...options) {
  const result = spawnSync('docker', ['compose', '--env-file', envFile, '-f', 'compose.team.yaml', ...options],
    { stdio: 'inherit', windowsHide: true })
  if (result.error) throw result.error
  if (result.status !== 0) process.exit(result.status ?? 1)
}

if (args.length === 1 && args[0] === '--ai') {
  process.env.TEAM_AI_ENABLED = 'true'
  const model = process.env.TEAM_AI_MODEL || 'qwen2.5:1.5b'
  process.env.TEAM_AI_MODEL = model
  compose('--profile', 'ai', 'up', '-d', '--wait', 'ollama')
  compose('exec', '-T', 'ollama', 'ollama', 'pull', model)
  compose('--profile', 'ai', 'up', '--build', '--wait')
} else if (args.length) {
  compose(...args)
} else {
  compose('up', '--build', '--wait')
}
if (!args.length || args[0] === '--ai') console.log(`Open http://127.0.0.1:${process.env.TEAM_PORT || 8090}`)
