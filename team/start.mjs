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
const build = process.env.TEAM_IMAGE ? '--no-build' : '--build'
function compose(...options) {
  const result = spawnSync('docker', ['compose', '--env-file', envFile, '-f', 'compose.team.yaml', ...options],
    { stdio: 'inherit', windowsHide: true })
  if (result.error) throw result.error
  if (result.status !== 0) process.exit(result.status ?? 1)
}

const tunedTags = new Map([['--tuned', 'v3'], ['--tuned-v2', 'bilingual'], ['--tuned-v3', 'v3']])
const tuned = args.length === 1 ? tunedTags.get(args[0]) : undefined
const ai = tuned || (args.length === 1 && args[0] === '--ai')
if (ai) {
  process.env.TEAM_AI_ENABLED = 'true'
  const model = tuned ? 'qwen3.5:0.8b-q8_0' : process.env.TEAM_AI_MODEL || 'qwen2.5:1.5b'
  process.env.TEAM_AI_MODEL = model
  compose('--profile', 'ai', 'up', '-d', '--wait', 'ollama')
  const embedding = process.env.TEAM_AI_EMBEDDING_MODEL ?? 'qwen3-embedding:0.6b'
  if (embedding) {
    const check = spawnSync('docker', ['compose', '--env-file', envFile, '-f', 'compose.team.yaml',
      '--profile', 'ai', 'exec', '-T', 'ollama', 'ollama', 'show', embedding], { stdio: 'ignore', windowsHide: true })
    if (check.status !== 0) compose('exec', '-T', 'ollama', 'ollama', 'pull', embedding)
  }
  process.env.TEAM_AI_EMBEDDING_MODEL = embedding
  if (tuned) {
    process.env.TEAM_AI_ASSISTANT_MODEL = 'orbit-qa:' + tuned
    const result = spawnSync('uv', ['run', '--script', 'team/ai/install.py', '--tag', tuned], { stdio: 'inherit', windowsHide: true })
    if (result.error) console.error('The tuned assistant requires uv. Use --ai for the standard model.')
    if (result.status !== 0) process.exit(result.status ?? 1)
  } else {
    compose('exec', '-T', 'ollama', 'ollama', 'pull', model)
  }
  compose('--profile', 'ai', 'up', build, '--wait')
} else if (args.length) {
  compose(...args)
} else {
  compose('up', build, '--wait')
}
if (!args.length || ai) console.log(`Open http://127.0.0.1:${process.env.TEAM_PORT || 8090}`)
