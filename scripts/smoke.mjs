// 冒烟测试：构建产物启动 Electron，跑一次真实搜索后自动退出。
// 用法：pnpm smoke   （需已 build）
import { spawn } from 'node:child_process'
import { mkdirSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import electron from 'electron'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const userData = path.join(root, '.smoke-data')
mkdirSync(userData, { recursive: true })

const env = {
  ...process.env,
  LS_SMOKE: '1',
  LS_USER_DATA: userData,
  ELECTRON_ENABLE_LOGGING: '1'
}
// 从 Electron 宿主（如 DSH）里启动时会继承此变量，使 electron.exe 退化为纯 Node
delete env.ELECTRON_RUN_AS_NODE

const child = spawn(electron, [root], { cwd: root, stdio: 'inherit', env })
child.on('exit', (code) => process.exit(code ?? 0))
