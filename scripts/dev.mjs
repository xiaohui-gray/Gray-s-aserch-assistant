// 统一入口：dev / build / preview / dist
// - 清理会让 electron.exe 退化为纯 Node 的环境变量（从 Electron 宿主如 DeepSeek Harness 的终端启动时会继承）
// - dist：先构建，再调 electron-builder；并为它生成 pnpm 垫片（它会在子进程里直接调用 `pnpm list`）
import { spawn } from 'node:child_process'
import { existsSync, mkdirSync, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const require = createRequire(import.meta.url)
const env = { ...process.env }
delete env.ELECTRON_RUN_AS_NODE

const run = (args, extraEnv = {}) =>
  new Promise((resolve) => {
    const child = spawn(process.execPath, args, {
      cwd: root,
      stdio: 'inherit',
      env: { ...env, ...extraEnv }
    })
    child.on('exit', (code) => resolve(code ?? 0))
  })

const viteBin = path.join(root, 'node_modules', 'electron-vite', 'bin', 'electron-vite.js')
const command = process.argv[2]

if (command === 'dist') {
  // pnpm 垫片：electron-builder 探测到 pnpm-lock.yaml 后会执行 `pnpm list --prod --json`
  const binDir = path.join(root, 'scripts', 'bin')
  mkdirSync(binDir, { recursive: true })
  const pnpmCandidates = [
    process.env.npm_execpath,
    process.env.PNPM_JS,
    // DSH 运行时布局：<dependencies>/node/bin/node.exe 与 <dependencies>/pnpm/bin/pnpm.mjs 并列
    path.resolve(path.dirname(process.execPath), '..', '..', 'pnpm', 'bin', 'pnpm.mjs')
  ].filter(Boolean)
  const pnpmJs = pnpmCandidates.find((p) => existsSync(p))
  if (pnpmJs) {
    writeFileSync(path.join(binDir, 'pnpm.cmd'), `@echo off\r\n"${process.execPath}" "${pnpmJs}" %*\r\n`)
    writeFileSync(path.join(binDir, 'pnpm'), `#!/bin/sh\nexec "${process.execPath}" "${pnpmJs}" "$@"\n`, { mode: 0o755 })
  } else {
    console.warn('[dev.mjs] 未找到 pnpm（npm_execpath / PNPM_JS / DSH 运行时），electron-builder 的依赖收集将走目录遍历')
  }
  const builderPkg = require.resolve('electron-builder/package.json')
  const builderCli = path.join(path.dirname(builderPkg), require(builderPkg).bin['electron-builder'])
  // Windows 上变量名可能是 Path / PATH，普通对象里键名大小写敏感，需按名查找
  const pathKey = Object.keys(env).find((k) => k.toUpperCase() === 'PATH') ?? 'PATH'
  env[pathKey] = `${binDir}${path.delimiter}${env[pathKey] ?? ''}`
  const code = await run([viteBin, 'build'])
  if (code !== 0) process.exit(code)
  process.exit(await run([builderCli, '--win', ...process.argv.slice(3)]))
} else {
  const code = await run([viteBin, command ?? 'dev', ...process.argv.slice(3)])
  process.exit(code)
}
